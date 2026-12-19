package com.xeno.soundboard

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaPlayer
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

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
        0xFF2A1508.toInt(), 0xFF241109.toInt(), 0xFF2E1808.toInt(),
        0xFF2A1208.toInt(), 0xFF301708.toInt(), 0xFF261008.toInt()
    )
    val accents = intArrayOf(
        0xFFFF7A00.toInt(), 0xFFE53935.toInt(), 0xFFFFB300.toInt(),
        0xFFB71C1C.toInt(), 0xFFFF5722.toInt(), 0xFFFF9800.toInt()
    )

    // No preset sounds at all: library starts empty, user imports custom clips only.
    private fun defaults(): MutableList<Pad> = mutableListOf()

    fun load(ctx: Context): MutableList<Pad> {
        val prefs = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        // v4.7: library is AES-GCM encrypted; locked vault = no access.
        val raw = Vault.decryptString(prefs.getString(KEY, null))
        if (!Vault.unlocked) return mutableListOf()
        if (raw.isNullOrEmpty()) {
            val d = defaults()
            save(ctx, d)
            prefs.edit().putBoolean("seeded_v6", true).apply()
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
        // v4.7 migration: plain clip/thumb paths now point at .xenc files.
        var remapped = false
        for (pad in out) {
            if (pad.path.isNotEmpty() && !pad.path.endsWith(".xenc") &&
                File(pad.path + ".xenc").exists()) { pad.path += ".xenc"; remapped = true }
            if (pad.thumb.isNotEmpty() && !pad.thumb.endsWith(".xenc") &&
                File(pad.thumb + ".xenc").exists()) { pad.thumb += ".xenc"; remapped = true }
        }
        if (remapped) save(ctx, out)
        if (!prefs.getBoolean("seeded_v6", false)) {
            // User wants NO preset sounds: purge every bundled/raw/tone/tts pad
            // from older versions, keep only his own imported/recorded files.
            out.removeAll { it.kind != "file" }
            for (pad in out) {
                if (pad.category.isBlank()) pad.category = "My Clips"
            }
            prefs.edit().putBoolean("seeded_v6", true).apply()
            save(ctx, out)
        }
        // Recovery: any audio file already copied into sounds/ but missing
        // from pads_json (save lost / older bug) is re-added so imported
        // clips always show on Home + floating panel after restart.
        try {
            val known = out.map { it.path }.toHashSet()
            val orphans = soundsDir(ctx).listFiles()?.filter {
                it.isFile && it.length() > 0 && it.absolutePath !in known &&
                    (it.extension.lowercase() in listOf("mp3","wav","ogg","m4a","aac","flac") ||
                     it.name.endsWith(".xenc"))
            } ?: emptyList()
            if (orphans.isNotEmpty()) {
                for (f in orphans.sortedBy { it.lastModified() }) {
                    out.add(Pad(f.lastModified(), f.nameWithoutExtension
                        .removeSuffix(".xenc").substringBeforeLast('.')
                        .replace(Regex("^(pad|pack|voice)_\\d+_?\\d*"), "My Sound")
                        .ifBlank { "My Sound" },
                        "file", f.absolutePath, color = out.size % colors.size,
                        category = "My Clips"))
                }
                save(ctx, out)
            }
        } catch (_: Exception) {}
        // Dedupe (v3.4): same file path, or same name+size imported twice,
        // shows once in Home + floating grid.
        val seen = HashSet<String>()
        val before = out.size
        out.removeAll { pad ->
            val f = if (pad.path.isNotEmpty()) File(pad.path) else null
            val key = when {
                pad.path.isNotEmpty() && f != null && f.exists() ->
                    pad.name.trim().lowercase() + "|" + f.length()
                pad.path.isNotEmpty() -> "path|" + pad.path
                else -> "id|" + pad.id
            }
            !seen.add(key)
        }
        if (out.size != before) save(ctx, out)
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
        // commit (not apply): imported clips must survive an immediate
        // restart / process kill right after import.
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putString(KEY, Vault.encryptString(arr.toString())).commit()
    }

    fun customCategories(ctx: Context): MutableList<String> {
        val raw = Vault.decryptString(ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .getString("custom_cats", "")) ?: ""
        return if (raw.isBlank()) mutableListOf()
        else raw.split("\n").filter { it.isNotBlank() }.toMutableList()
    }

    fun addCustomCategory(ctx: Context, name: String) {
        val cats = customCategories(ctx)
        if (name.isNotBlank() && name !in cats && name !in Categories.builtIn) {
            cats.add(name)
            ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                .putString("custom_cats", Vault.encryptString(cats.joinToString("\n"))).apply()
        }
    }

    fun allCategories(ctx: Context): List<String> =
        Categories.builtIn + customCategories(ctx)

    fun volume(ctx: Context): Float =
        stringPref(ctx, "volume", "0.9").toFloatOrNull() ?: 0.9f

    fun setVolume(ctx: Context, v: Float) = setStringPref(ctx, "volume", v.toString())

    fun soundsDir(ctx: Context): File {
        val d = File(ctx.filesDir, "sounds")
        if (!d.exists()) d.mkdirs()
        return d
    }

    // v4.7: every setting value is AES-GCM encrypted at rest.
    fun boolPref(ctx: Context, key: String, default: Boolean): Boolean =
        stringPref(ctx, key, default.toString()).toBooleanStrictOrNull() ?: default
    fun setBoolPref(ctx: Context, key: String, v: Boolean) =
        setStringPref(ctx, key, v.toString())
    fun stringPref(ctx: Context, key: String, default: String): String {
        val prefs = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val stored = try { prefs.getString(key, null) } catch (_: Exception) { null }
        if (stored != null) return Vault.decryptString(stored) ?: default
        // Legacy plain typed values from before v4.7.
        return try {
            when (val v = prefs.all[key]) {
                is Boolean, is Int, is Float, is Long -> v.toString()
                else -> default
            }
        } catch (_: Exception) { default }
    }
    fun setStringPref(ctx: Context, key: String, v: String) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putString(key, Vault.encryptString(v)).apply()
    }
    fun intPref(ctx: Context, key: String, default: Int): Int =
        stringPref(ctx, key, default.toString()).toIntOrNull() ?: default
    fun setIntPref(ctx: Context, key: String, v: Int) =
        setStringPref(ctx, key, v.toString())
    fun resetSettings(ctx: Context) {
        val e = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
        for (k in listOf("boost","stop_on_exit","fade_out","zip_auto_extract",
            "panel_overlay_pref","panel_opacity","panel_compact","root_mode",
            "auto_hide_typing","pin_panel","volume")) e.remove(k)
        e.apply()
    }

    fun thumbsDir(ctx: Context): File {
        val d = File(ctx.filesDir, "thumbs")
        if (!d.exists()) d.mkdirs()
        return d
    }
}

/**
 * Playback: MediaPlayer for user-imported/recorded file clips only.
 * One clip at a time; tapping the playing pad stops it. Status callback
 * lets the UI show a playing indicator.
 */
object SoundEngine {
    private var player: MediaPlayer? = null
    private var tempClip: File? = null
    var currentPadId: Long = -1L
    @Volatile private var reviveFailedAt = 0L
        private set
    var onStatusChanged: (() -> Unit)? = null
    var lastRoutedDevice: String = "unknown"
        private set

    private fun notifyStatus() {
        try { onStatusChanged?.invoke() } catch (_: Exception) {}
    }

    fun isPlaying(padId: Long): Boolean = currentPadId == padId

    fun stop() {
        VirtualMicEngine.stopClip()
        MicMixer.stop()
        try { tempClip?.delete() } catch (_: Exception) {}
        tempClip = null
        try { player?.stop() } catch (_: Exception) {}
        try { player?.release() } catch (_: Exception) {}
        player = null
        if (currentPadId != -1L) {
            currentPadId = -1L
            notifyStatus()
        }
    }

    fun play(ctx: Context, pad: Pad, volume: Float) {
        if (currentPadId == pad.id) { stop(); return }
        stop()
        // Only user-imported/recorded files exist now; nothing bundled to play.
        if (pad.kind != "file" || pad.path.isEmpty() || !File(pad.path).exists()) return
        // v4.7: clip is encrypted at rest; decrypt to cache only to play.
        val playFile = Vault.playableFile(ctx, pad.path) ?: return
        if (playFile.absolutePath != pad.path) tempClip = playFile
        val playPath = playFile.absolutePath
        currentPadId = pad.id
        // v3.6 open-source injector: clip PCM mixes with real voice into
        // the virtual mic feed instead of speaker/remote_submix playback.
        TerminalLog.add("clip tap: " + pad.name + " inject=" + RootManager.injectEnabled(ctx) +
            " engineRunning=" + VirtualMicEngine.running)
        if (RootManager.injectEnabled(ctx) && !VirtualMicEngine.running &&
            System.currentTimeMillis() - reviveFailedAt > 30000) {
            // v4.5: READY earlier but engine died - revive BEFORE clip,
            // never silently fall back to speaker.
            lastRoutedDevice = "virtual mic injector (reviving)"
            notifyStatus()
            Thread {
                if (VirtualMicEngine.ensureRunning(ctx)) {
                    VirtualMicEngine.dumpAudioDiag("clip tap after revive")
                    VirtualMicEngine.onClipFinished = {
                        try { tempClip?.delete() } catch (_: Exception) {}; tempClip = null
                        if (currentPadId == pad.id) { currentPadId = -1L; notifyStatus() }
                    }
                    VirtualMicEngine.playClip(playPath, volume)
                } else {
                    reviveFailedAt = System.currentTimeMillis()
                    TerminalLog.add("clip WARNING: revive failed, fallback speaker route")
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        currentPadId = -1L; play(ctx, pad, volume)
                    }
                }
            }.apply { isDaemon = true; start() }
            return
        }
        if (RootManager.injectEnabled(ctx) && VirtualMicEngine.running) {
            VirtualMicEngine.dumpAudioDiag("clip tap")
            lastRoutedDevice = "virtual mic injector (voice + clip mix)"
            VirtualMicEngine.onClipFinished = {
                try { tempClip?.delete() } catch (_: Exception) {}; tempClip = null
                if (currentPadId == pad.id) { currentPadId = -1L; notifyStatus() }
            }
            VirtualMicEngine.playClip(playPath, volume)
            notifyStatus()
            return
        }
        try {
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            // Virtual mic route: play into remote_submix output so the HAL
            // loops it to the remote_submix input the policy now selects.
            if (RootManager.injectEnabled(ctx)) {
                TerminalLog.add("clip WARNING: injector not running, fallback remote_submix/speaker route")
                MicMixer.start(ctx) // user voice mixes with the clip
                try {
                    val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                    val sub = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                        .firstOrNull { it.type == AudioDeviceInfo.TYPE_REMOTE_SUBMIX }
                    if (sub != null) mp.setPreferredDevice(sub)
                } catch (_: Exception) {}
            }
            mp.setDataSource(playPath)
            mp.setVolume(volume, volume)
            mp.setOnCompletionListener { stop() }
            mp.setOnErrorListener { _, _, _ -> stop(); true }
            mp.prepare()
            mp.start()
            lastRoutedDevice = try {
                val d = mp.routedDevice
                if (d == null) "unknown" else when (d.type) {
                    AudioDeviceInfo.TYPE_REMOTE_SUBMIX -> "remote_submix (virtual mic path)"
                    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "speaker"
                    AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "wired headset"
                    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "bluetooth"
                    else -> "type_${d.type} (${d.productName})"
                }
            } catch (_: Exception) { "unknown" }
            player = mp
        } catch (_: Exception) {
            stop()
        }
        notifyStatus()
    }

}

/**
 * Mic mix: while inject route is ON, capture the real microphone and play
 * it into the remote_submix output, so the user's own voice goes together
 * with the clip. Best-effort; stops cleanly, never fakes success.
 */
object MicMixer {
    @Volatile private var running = false
    private var thread: Thread? = null
    var active: Boolean = false
        private set

    fun start(ctx: Context) {
        if (running) return
        if (ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED) return
        running = true
        thread = Thread {
            var rec: android.media.AudioRecord? = null
            var track: android.media.AudioTrack? = null
            try {
                val rate = 16000
                val minIn = android.media.AudioRecord.getMinBufferSize(rate,
                    android.media.AudioFormat.CHANNEL_IN_MONO,
                    android.media.AudioFormat.ENCODING_PCM_16BIT)
                val minOut = android.media.AudioTrack.getMinBufferSize(rate,
                    android.media.AudioFormat.CHANNEL_OUT_MONO,
                    android.media.AudioFormat.ENCODING_PCM_16BIT)
                if (minIn <= 0 || minOut <= 0) return@Thread
                rec = android.media.AudioRecord(
                    android.media.MediaRecorder.AudioSource.MIC, rate,
                    android.media.AudioFormat.CHANNEL_IN_MONO,
                    android.media.AudioFormat.ENCODING_PCM_16BIT, minIn * 2)
                track = android.media.AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(android.media.AudioFormat.Builder()
                        .setSampleRate(rate)
                        .setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT).build())
                    .setBufferSizeInBytes(minOut * 2)
                    .setTransferMode(android.media.AudioTrack.MODE_STREAM).build()
                try {
                    val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                    val sub = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                        .firstOrNull { it.type == AudioDeviceInfo.TYPE_REMOTE_SUBMIX }
                    if (sub != null) track.setPreferredDevice(sub)
                } catch (_: Exception) {}
                try {
                    val am2 = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                    val realMic = am2.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_USB_HEADSET
                    } ?: am2.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC
                    }
                    if (realMic != null) rec.setPreferredDevice(realMic)
                } catch (_: Exception) {}
                if (rec.state != android.media.AudioRecord.STATE_INITIALIZED) return@Thread
                rec.startRecording(); track.play(); active = true
                val buf = ByteArray(minIn)
                while (running) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n > 0) track.write(buf, 0, n)
                }
            } catch (_: Exception) {
            } finally {
                active = false
                try { rec?.stop() } catch (_: Exception) {}
                try { rec?.release() } catch (_: Exception) {}
                try { track?.stop() } catch (_: Exception) {}
                try { track?.release() } catch (_: Exception) {}
            }
        }.apply { isDaemon = true; start() }
    }

    fun stop() { running = false; thread = null }
}
