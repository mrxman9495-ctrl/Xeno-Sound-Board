package com.xeno.soundboard

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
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

    private fun defaults(): MutableList<Pad> = (mutableListOf(
        Pad(101, "কিরে!", "raw", "voice_ki_re", color = 0, category = "Bangla Funny Clips"),
        Pad(102, "ধরা পড়লা!", "raw", "voice_dhora", color = 1, category = "Bangla Funny Clips"),
        Pad(103, "বাঁচাও!", "raw", "voice_bachao", color = 2, category = "Bangla Funny Clips"),
        Pad(104, "জোস!", "raw", "voice_joss", color = 3, category = "Bangla Funny Clips"),
        Pad(105, "রাগ কইরো না", "raw", "voice_rag", color = 4, category = "Bangla Funny Clips"),
        Pad(106, "খেলা শেষ!", "raw", "voice_gg", color = 5, category = "Bangla Funny Clips"),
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
        // ---- Original Bangla TTS library (lines written for XENO, spoken by
        // the phone's own Bangla TTS engine; no copyrighted recordings) ----
        // Dipjol-style: original lines in that larger-than-life style, not copied dialogues
        Pad(1001, "রাগ উঠলে চিনি না", "tts", "আমি কিন্তু রাগ উঠলে মানুষ চিনি না!", freq = 70, color = 0, category = "Dipjol-Style Viral Meme"),
        Pad(1002, "আমার কথাই শেষ কথা", "tts", "এই এলাকায় আমার কথাই শেষ কথা!", freq = 75, color = 1, category = "Dipjol-Style Viral Meme"),
        Pad(1003, "আমারে চিনোস?", "tts", "ভাই, আমারে চিনোস? আমি কে, জানোস?", freq = 80, color = 2, category = "Dipjol-Style Viral Meme"),
        Pad(1004, "একবার ধরলে ছাড়ি না", "tts", "একবার ধরলে কিন্তু ছাড়ি না!", freq = 70, color = 3, category = "Dipjol-Style Viral Meme"),
        Pad(1005, "মাথা গরম করিস না", "tts", "মাথা গরম করিস না, ঠান্ডা পানি খা!", freq = 85, color = 4, category = "Dipjol-Style Viral Meme"),
        // Bangla movie funny dialogues: original lines
        Pad(1101, "নায়ক আসছে", "tts", "নায়ক আসছে, সবাই সরে দাঁড়াও!", freq = 90, color = 5, category = "Bangla Movie Funny Dialogues"),
        Pad(1102, "ভিলেনের মন ভালো", "tts", "তুমি ভিলেন, কিন্তু তোমার মনটা ভালো!", freq = 95, color = 0, category = "Bangla Movie Funny Dialogues"),
        Pad(1103, "শেষ দৃশ্যে জিতবো", "tts", "শেষ দৃশ্যে আমিই জিতবো, দেখে নিও!", freq = 90, color = 1, category = "Bangla Movie Funny Dialogues"),
        Pad(1104, "ক্যামেরা রেডি? অ্যাকশন", "tts", "ক্যামেরা রেডি তো? অ্যাকশন!", freq = 110, color = 2, category = "Bangla Movie Funny Dialogues"),
        // Comedy
        Pad(1201, "পেটে ক্ষুধা মনে প্রেম", "tts", "পেটে ক্ষুধা, মনে প্রেম!", freq = 115, color = 3, category = "Comedy"),
        Pad(1202, "টাকা নাই ভাব আছে", "tts", "টাকা নাই, কিন্তু ভাব আছে পুরোপুরি!", freq = 110, color = 4, category = "Comedy"),
        Pad(1203, "ঘুম আসে না", "tts", "ঘুম আসে না, আবার ফোনও ছাড়তে পারি না!", freq = 105, color = 5, category = "Comedy"),
        Pad(1204, "পরীক্ষা কালকে", "tts", "পরীক্ষা কালকে, আর আজকে পুরা আড্ডা!", freq = 120, color = 0, category = "Comedy"),
        // Facebook Memes
        Pad(1301, "ভাইরাল হতে চাই", "tts", "ভাইরাল হতে চাই, কিন্তু ঘুমও চাই!", freq = 115, color = 1, category = "Facebook Memes"),
        Pad(1302, "লাইক কমেন্ট শেয়ার", "tts", "লাইক দাও, কমেন্ট করো, শেয়ার করো!", freq = 120, color = 2, category = "Facebook Memes"),
        Pad(1303, "হাসি আটকাতে পারলাম না", "tts", "এটা দেখে হাসি আটকাতে পারলাম না!", freq = 125, color = 3, category = "Facebook Memes"),
        Pad(1304, "মিম বানাই মন ভালো", "tts", "মিম বানাই, মন ভালো রাখি!", freq = 110, color = 4, category = "Facebook Memes"),
        // Natok Dialogues: original dramatic lines
        Pad(1401, "ভুল বুঝলে কেন", "tts", "তুমি আমাকে ভুল বুঝলে কেন?", freq = 100, color = 5, category = "Natok Dialogues"),
        Pad(1402, "মা আমি ফিরে এসেছি", "tts", "মা, আমি ফিরে এসেছি!", freq = 95, color = 0, category = "Natok Dialogues"),
        Pad(1403, "আমার জায়গা নাই", "tts", "এই বাড়িতে আমার আর কোনো জায়গা নাই!", freq = 90, color = 1, category = "Natok Dialogues"),
        Pad(1404, "ভালোবাসা মানে বিশ্বাস", "tts", "ভালোবাসা মানে বিশ্বাস, বুঝলা?", freq = 100, color = 2, category = "Natok Dialogues"),
        // Troll TTS
        Pad(1501, "ধরা খাইলা তো", "tts", "ধরা খাইলা তো! কেমন লাগলো?", freq = 120, color = 3, category = "Troll Sounds"),
        Pad(1502, "পারবা না", "tts", "আরেকবার চেষ্টা করো, তাও পারবা না!", freq = 115, color = 4, category = "Troll Sounds"),
        Pad(1503, "হেডশট কেমন লাগলো", "tts", "হেডশট! কেমন লাগলো ভাই?", freq = 125, color = 5, category = "Troll Sounds"),
        // Reactions
        Pad(1601, "ওরে বাবা", "tts", "ওরে বাবা! এটা কি হইলো?", freq = 130, color = 0, category = "Reactions"),
        Pad(1602, "কি বললা তুমি", "tts", "কি বললা তুমি? আবার বলো তো!", freq = 120, color = 1, category = "Reactions"),
        Pad(1603, "অবিশ্বাস্য", "tts", "অবিশ্বাস্য! নিজের চোখে বিশ্বাস হইতেছে না!", freq = 115, color = 2, category = "Reactions"),
        Pad(1604, "হায় হায়", "tts", "হায় হায়! এটা কি করে ফেললা?", freq = 125, color = 3, category = "Reactions"),
        // Laughing TTS
        Pad(1701, "হা হা হা", "tts", "হা হা হা হা হা!", freq = 130, color = 4, category = "Laughing"),
        Pad(1702, "হি হি হি", "tts", "হি হি হি হি!", freq = 145, color = 5, category = "Laughing"),
        Pad(1703, "হাসতে হাসতে শেষ", "tts", "হাসতে হাসতে আমি শেষ!", freq = 120, color = 0, category = "Laughing"),
        // Catchphrases
        Pad(1801, "জোস হইছে ভাই", "tts", "জোস হইছে ভাই, একদম জোস!", freq = 120, color = 1, category = "Catchphrases"),
        Pad(1802, "একদম ফাটাফাটি", "tts", "একদম ফাটাফাটি হইছে!", freq = 125, color = 2, category = "Catchphrases"),
        Pad(1803, "চলো চলো দেরি", "tts", "চলো চলো, দেরি হয়ে যাচ্ছে!", freq = 115, color = 3, category = "Catchphrases"),
        Pad(1804, "আরে বাহ", "tts", "আরে বাহ! সেই রকম তো!", freq = 120, color = 4, category = "Catchphrases"),
        // Gaming Reactions TTS
        Pad(1901, "বুয়াহ আমরা জিতছি", "tts", "বুয়াহ! আমরা জিতছি!", freq = 125, color = 5, category = "Gaming Reactions"),
        Pad(1902, "কভার দাও", "tts", "কভার দাও, কভার দাও, তাড়াতাড়ি!", freq = 120, color = 0, category = "Gaming Reactions"),
        Pad(1903, "শত্রু আসতেছে", "tts", "শত্রু আসতেছে, সবাই সাবধান!", freq = 110, color = 1, category = "Gaming Reactions"),
        Pad(1904, "লুট করো তারপর ফাইট", "tts", "আগে লুট করো, তারপর ফাইট!", freq = 115, color = 2, category = "Gaming Reactions")
    ) + extraTtsPads()).toMutableList()

    fun load(ctx: Context): MutableList<Pad> {
        val prefs = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY, null)
        if (raw.isNullOrEmpty()) {
            val d = defaults()
            save(ctx, d)
            prefs.edit().putBoolean("seeded_v4", true).apply()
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
        if (!prefs.getBoolean("seeded_v4", false)) {
            val ids = out.map { it.id }.toSet()
            for (d in defaults()) if (d.id !in ids) out.add(d)
            for (p in out) {
                if (p.category.isBlank()) p.category = "My Clips"
                val cleaned = p.name.replace(Regex("^[^\\p{L}\\p{N}]+"), "").trim()
                if (cleaned.isNotBlank()) p.name = cleaned
            }
            prefs.edit().putBoolean("seeded_v4", true).apply()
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
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pendingTts: (() -> Unit)? = null
    var ttsBanglaAvailable: Boolean? = null
        private set
    var currentPadId: Long = -1L
        private set
    var onStatusChanged: (() -> Unit)? = null

    private fun notifyStatus() {
        try { onStatusChanged?.invoke() } catch (_: Exception) {}
    }

    fun isPlaying(padId: Long): Boolean = currentPadId == padId

    fun stop() {
        try { tts?.stop() } catch (_: Exception) {}
        pendingTts = null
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
                pad.kind == "tts" && pad.path.isNotEmpty() -> speak(ctx, pad, volume)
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


    /**
     * Original Bangla lines spoken by the phone's own TTS engine
     * (Google TTS Bangla voice on most phones). Works offline once the
     * Bangla voice data is installed. Pitch comes from pad.freq (percent).
     */
    private fun speak(ctx: Context, pad: Pad, volume: Float) {
        val doSpeak: () -> Unit = {
            val engine = tts
            if (engine == null || !ttsReady) {
                playTone(660, volume)
            } else {
                engine.setPitch((pad.freq.coerceIn(50, 180)) / 100f)
                engine.setSpeechRate((pad.rate.coerceIn(70, 140)) / 100f)
                val params = Bundle().apply {
                    putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, volume)
                }
                engine.speak(pad.path, TextToSpeech.QUEUE_FLUSH, params, "xeno_${pad.id}")
            }
        }
        if (tts != null && ttsReady) {
            doSpeak()
            return
        }
        pendingTts = doSpeak
        if (tts == null) {
            tts = TextToSpeech(ctx.applicationContext) { status ->
                ttsReady = status == TextToSpeech.SUCCESS
                if (ttsReady) {
                    val engine = tts!!
                    var result = engine.setLanguage(Locale("bn", "BD"))
                    if (result == TextToSpeech.LANG_MISSING_DATA ||
                        result == TextToSpeech.LANG_NOT_SUPPORTED
                    ) {
                        result = engine.setLanguage(Locale("bn", "IN"))
                    }
                    if (result == TextToSpeech.LANG_MISSING_DATA ||
                        result == TextToSpeech.LANG_NOT_SUPPORTED
                    ) {
                        result = engine.setLanguage(Locale("bn"))
                    }
                    ttsBanglaAvailable =
                        result != TextToSpeech.LANG_MISSING_DATA &&
                            result != TextToSpeech.LANG_NOT_SUPPORTED
                    engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {}
                        override fun onDone(utteranceId: String?) { stop() }
                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) { stop() }
                        override fun onError(utteranceId: String?, errorCode: Int) { stop() }
                    })
                }
                val pending = pendingTts
                pendingTts = null
                pending?.invoke()
                notifyStatus()
            }
        }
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
