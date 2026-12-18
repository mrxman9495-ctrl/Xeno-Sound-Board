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
    var kind: String,
    var path: String = "",
    var freq: Int = 440,
    var color: Int = 0,
    var category: String = "My Clips",
    var favorite: Boolean = false,
    var thumb: String = "",
    var rate: Int = 102
)

object Categories {
    const val ALL = "All"
    const val FAVORITES = "Favorites"
    val builtIn = listOf(
        "Bangla Funny Clips", "Dipjol-Style Viral Meme", "Bangla Movie Funny Dialogues",
        "Comedy", "Facebook Memes", "Natok Dialogues", "Troll Sounds", "Reactions",
        "Laughing", "Catchphrases", "Gaming Reactions", "Hindi Meme Sounds",
        "Funny Laughs", "Viral Memes", "Booyah Sounds", "Cartoon Sounds",
        "Funny Death Sounds", "My Clips"
    )
}

object PadStore {
    private const val PREF = "xeno_sound_board"
    private const val KEY = "pads_json"

    val colors = intArrayOf(
        0xFF0B1E33.toInt(), 0xFF10182B.toInt(), 0xFF0A2436.toInt(),
        0xFF161A2E.toInt(), 0xFF0D2030.toInt(), 0xFF121226.toInt()
    )
    val accents = intArrayOf(
        0xFF00C8FF.toInt(), 0xFF2E7DFF.toInt(), 0xFF00E5C7.toInt(),
        0xFF7C5CFF.toInt(), 0xFF00A8FF.toInt(), 0xFF38BDF8.toInt()
    )

    private fun defaults(): MutableList<Pad> = mutableListOf(





        Pad(201, "Dhol Beat", "raw", "sfx_hindi_dhol", color = 0, category = "Hindi Meme Sounds"),
        Pad(202, "Tabla Roll", "raw", "sfx_hindi_tabla", color = 1, category = "Hindi Meme Sounds"),
        Pad(301, "Big Laugh", "raw", "sfx_laugh_big", color = 2, category = "Funny Laughs"),
        Pad(302, "Giggle", "raw", "sfx_laugh_giggle", color = 3, category = "Funny Laughs"),
        Pad(303, "Evil Laugh", "raw", "sfx_laugh_evil", color = 4, category = "Funny Laughs"),
        Pad(401, "Troll Horn", "raw", "sfx_troll_horn", color = 5, category = "Troll Sounds"),
        Pad(402, "Drum Roll", "raw", "sfx_troll_drum", color = 0, category = "Troll Sounds"),
        Pad(403, "Whistle", "raw", "sfx_troll_whistle", color = 1, category = "Troll Sounds"),
        Pad(404, "Horn Tone", "tone", freq = 392, color = 2, category = "Troll Sounds"),
        Pad(405, "Siren", "tone", freq = 880, color = 3, category = "Troll Sounds"),
        Pad(501, "Viral Ding", "raw", "sfx_viral_ding", color = 4, category = "Viral Memes"),
        Pad(502, "Record Scratch", "raw", "sfx_viral_scratch", color = 5, category = "Viral Memes"),
        Pad(601, "Wow!", "raw", "sfx_reaction_wow", color = 0, category = "Gaming Reactions"),
        Pad(602, "Shock!", "raw", "sfx_reaction_shock", color = 1, category = "Gaming Reactions"),
        Pad(603, "Clap Clap", "raw", "sfx_reaction_clap", color = 2, category = "Gaming Reactions"),
        Pad(604, "Bell", "tone", freq = 1047, color = 3, category = "Gaming Reactions"),
        Pad(701, "Booyah Fanfare", "raw", "sfx_booyah_fanfare", color = 4, category = "Booyah Sounds"),
        Pad(702, "Victory Chime", "raw", "sfx_booyah_chime", color = 5, category = "Booyah Sounds"),
        Pad(801, "Boing", "raw", "sfx_cartoon_boing", color = 0, category = "Cartoon Sounds"),
        Pad(802, "Slide Down", "raw", "sfx_cartoon_slide", color = 1, category = "Cartoon Sounds"),
        Pad(803, "Pop Pop", "raw", "sfx_cartoon_pop", color = 2, category = "Cartoon Sounds"),
        Pad(804, "Cartoon Run", "raw", "sfx_cartoon_run", color = 3, category = "Cartoon Sounds"),
        Pad(901, "Fall Down", "raw", "sfx_death_fall", color = 4, category = "Funny Death Sounds"),
        Pad(902, "Game Over", "raw", "sfx_death_gameover", color = 5, category = "Funny Death Sounds"),



    )

    fun load(ctx: Context): MutableList<Pad> {
        val prefs = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY, null)
        if (raw.isNullOrEmpty()) {
            val d = defaults()
            save(ctx, d)
            prefs.edit().putBoolean("seeded_v5", true).apply()
            return d
        }
        val out = mutableListOf<Pad>()
        try {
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
                        o.optInt("color", 0),
                        o.optString("category", "My Clips"),
                        o.optBoolean("favorite", false),
                        o.optString("thumb", ""),
                        o.optInt("rate", 102)
                    )
                )
            }
        } catch (_: Exception) {
            val d = defaults(); save(ctx, d); return d
        }
        if (!prefs.getBoolean("seeded_v5", false)) {
            // User does not want preset TTS/voice lines: purge them on upgrade,
            // keep only synthesized tones/laughs and the user's own imports.
            out.removeAll { it.kind == "tts" || it.path.startsWith("voice_") }
            val ids = out.map { it.id }.toSet()
            for (d in defaults()) if (d.id !in ids) out.add(d)
            for (p in out) {
                if (p.category.isBlank()) p.category = "My Clips"
                val cleaned = p.name.replace(Regex("^[^\\p{L}\\p{N}]+"), "").trim()
                if (cleaned.isNotBlank()) p.name = cleaned
            }
            prefs.edit().putBoolean("seeded_v5", true).apply()
            save(ctx, out)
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
                    .put("category", p.category).put("favorite", p.favorite)
                    .put("thumb", p.thumb).put("rate", p.rate)
            )
        }
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putString(KEY, arr.toString()).apply()
    }

    fun customCategories(ctx: Context): MutableList<String> {
        val raw = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .getString("custom_cats", "") ?: ""
        return if (raw.isBlank()) mutableListOf()
        else raw.split("\n").filter { it.isNotBlank() }.toMutableList()
    }

    fun addCustomCategory(ctx: Context, name: String) {
        val cats = customCategories(ctx)
        if (name.isNotBlank() && name !in cats && name !in Categories.builtIn) {
            cats.add(name)
            ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                .putString("custom_cats", cats.joinToString("\n")).apply()
        }
    }

    fun allCategories(ctx: Context): List<String> =
        Categories.builtIn + customCategories(ctx)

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

    fun thumbsDir(ctx: Context): File {
        val d = File(ctx.filesDir, "thumbs")
        if (!d.exists()) d.mkdirs()
        return d
    }
}

/**
 * Playback: MediaPlayer for raw/file clips, AudioTrack synth for tones.
 * One clip at a time; tapping the playing pad stops it. Status callback
 * lets the UI show a playing indicator.
 */
object SoundEngine {
    private var player: MediaPlayer? = null
    private var track: AudioTrack? = null
    var currentPadId: Long = -1L
        private set
    var onStatusChanged: (() -> Unit)? = null

    private fun notifyStatus() {
        try { onStatusChanged?.invoke() } catch (_: Exception) {}
    }

    fun isPlaying(padId: Long): Boolean = currentPadId == padId

    fun stop() {
        try { player?.stop() } catch (_: Exception) {}
        try { player?.release() } catch (_: Exception) {}
        player = null
        try { track?.stop() } catch (_: Exception) {}
        try { track?.release() } catch (_: Exception) {}
        track = null
        if (currentPadId != -1L) {
            currentPadId = -1L
            notifyStatus()
        }
    }

    fun play(ctx: Context, pad: Pad, volume: Float) {
        if (currentPadId == pad.id) { stop(); return }
        stop()
        currentPadId = pad.id
        try {
            when {
                pad.kind == "raw" && pad.path.isNotEmpty() -> {
                    val resId = ctx.resources.getIdentifier(pad.path, "raw", ctx.packageName)
                    val mp = if (resId != 0) MediaPlayer.create(ctx, resId) else null
                    if (mp == null) {
                        playTone(pad.freq, volume)
                    } else {
                        mp.setVolume(volume, volume)
                        mp.setOnCompletionListener { stop() }
                        mp.setOnErrorListener { _, _, _ -> stop(); true }
                        mp.start()
                        player = mp
                    }
                }
                pad.kind == "file" && pad.path.isNotEmpty() && File(pad.path).exists() -> {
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
                    mp.setOnErrorListener { _, _, _ -> stop(); true }
                    mp.prepare()
                    mp.start()
                    player = mp
                }
                else -> playTone(pad.freq, volume)
            }
        } catch (_: Exception) {
            try { playTone(pad.freq, volume) } catch (_: Exception) { stop() }
        }
        notifyStatus()
    }


    private fun playTone(freq: Int, volume: Float) {
        val sampleRate = 44100
        val count = (sampleRate * 0.9).toInt()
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
        Thread {
            try { Thread.sleep(950) } catch (_: Exception) {}
            if (track === at) stop()
        }.start()
    }
}
