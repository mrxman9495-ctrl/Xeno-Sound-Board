package com.xeno.soundboard

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

data class Pad(
    var id: Long,
    var name: String,
    var kind: String, // "tone" or "file"
    var path: String = "",
    var freq: Int = 440,
    var color: Int = 0
)

object PadStore {
    private const val PREF = "xeno_sound_board"
    private const val KEY = "pads_json"

    val colors = intArrayOf(
        0xFF12233F.toInt(), 0xFF2A1A3E.toInt(), 0xFF0E2E2A.toInt(),
        0xFF33240E.toInt(), 0xFF33151F.toInt(), 0xFF142B16.toInt()
    )

    fun load(ctx: Context): MutableList<Pad> {
        val raw = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY, null)
        if (raw.isNullOrEmpty()) {
            val defaults = mutableListOf(
                // Original Bangla funny voice lines (TTS-made for XENO, no copyrighted clips)
                Pad(101, "😂 কিরে!", "raw", path = "voice_ki_re", color = 3),
                Pad(102, "😂 ধরা পড়লা!", "raw", path = "voice_dhora", color = 4),
                Pad(103, "😱 বাঁচাও!", "raw", path = "voice_bachao", color = 1),
                Pad(104, "🔥 জোস!", "raw", path = "voice_joss", color = 0),
                Pad(105, "🥹 রাগ কইরো না", "raw", path = "voice_rag", color = 2),
                Pad(106, "🏆 খেলা শেষ!", "raw", path = "voice_gg", color = 5),
                Pad(1, "হর্ন Horn", "tone", freq = 392, color = 0),
                Pad(2, "বাঁশি Whistle", "tone", freq = 1568, color = 1),
                Pad(3, "ঢোল Drum", "tone", freq = 98, color = 2),
                Pad(4, "ঘণ্টা Bell", "tone", freq = 1047, color = 3),
                Pad(5, "সাইরেন Siren", "tone", freq = 880, color = 4),
                Pad(6, "হাসি Laugh", "tone", freq = 660, color = 5)
            )
            save(ctx, defaults)
            return defaults
        }
        val out = mutableListOf<Pad>()
        val arr = JSONArray(raw)
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out.add(
                Pad(
                    o.optLong("id", i.toLong()),
                    o.optString("name", "Pad"),
                    o.optString("kind", "tone"),
                    o.optString("path", ""),
                    o.optInt("freq", 440),
                    o.optInt("color", 0)
                )
            )
        }
        return out
    }

    fun save(ctx: Context, pads: List<Pad>) {
        val arr = JSONArray()
        for (p in pads) {
            arr.put(
                JSONObject()
                    .put("id", p.id).put("name", p.name).put("kind", p.kind)
                    .put("path", p.path).put("freq", p.freq).put("color", p.color)
            )
        }
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putString(KEY, arr.toString()).apply()
    }

    fun volume(ctx: Context): Float =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getFloat("volume", 0.9f)

    fun setVolume(ctx: Context, v: Float) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putFloat("volume", v).apply()
    }

    fun soundsDir(ctx: Context): File {
        val d = File(ctx.filesDir, "sounds")
        if (!d.exists()) d.mkdirs()
        return d
    }
}

object SoundEngine {
    private var player: MediaPlayer? = null
    private var track: AudioTrack? = null

    fun stop() {
        try { player?.stop() } catch (_: Exception) {}
        try { player?.release() } catch (_: Exception) {}
        player = null
        try { track?.stop() } catch (_: Exception) {}
        try { track?.release() } catch (_: Exception) {}
        track = null
    }

    fun play(ctx: Context, pad: Pad, volume: Float) {
        stop()
        if (pad.kind == "raw" && pad.path.isNotEmpty()) {
            val resId = ctx.resources.getIdentifier(pad.path, "raw", ctx.packageName)
            if (resId != 0) {
                val mp = MediaPlayer.create(ctx, resId)
                mp.setVolume(volume, volume)
                mp.setOnCompletionListener { stop() }
                mp.start()
                player = mp
                return
            }
            playTone(pad.freq, volume)
        } else if (pad.kind == "file" && pad.path.isNotEmpty() && File(pad.path).exists()) {
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            mp.setDataSource(pad.path)
            mp.setVolume(volume, volume)
            mp.setOnCompletionListener { stop() }
            mp.prepare()
            mp.start()
            player = mp
        } else {
            playTone(pad.freq, volume)
        }
    }

    private fun playTone(freq: Int, volume: Float) {
        val sampleRate = 44100
        val seconds = 0.9
        val count = (sampleRate * seconds).toInt()
        val buffer = ShortArray(count)
        for (i in 0 until count) {
            val t = i.toDouble() / sampleRate
            val env = 1.0 - (i.toDouble() / count)
            val wobble = if (freq == 880) 1.0 + 0.35 * sin(2 * PI * 4 * t) else 1.0
            val v = sin(2 * PI * freq * wobble * t) * env * volume
            buffer[i] = (v * Short.MAX_VALUE * 0.8).toInt().toShort()
        }
        val at = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(buffer.size * 2)
            .build()
        at.write(buffer, 0, buffer.size)
        at.play()
        track = at
    }
}
