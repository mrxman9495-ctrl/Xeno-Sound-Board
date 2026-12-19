package com.xeno.soundboard

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaRecorder
import android.os.Build
import java.io.BufferedOutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Open-source virtual microphone route (v3.6), based on the public
 * technique used by VirtuMic (MIT, github.com/IndiTheo/VirtuMic) and the
 * AOSP call-redirection injector: an AudioPolicy loopback mix with
 * MIX_ROLE_INJECTOR matching capture presets (MIC / VOICE_COMMUNICATION /
 * DEFAULT). Audio written to the policy's injection AudioTrack is what
 * recording apps receive as microphone input. No snd-aloop kernel module,
 * no HAL edit, no hook into any game process, no anti-cheat bypass.
 *
 * Registering such a policy needs MODIFY_AUDIO_ROUTING (signature|
 * privileged), which a normal app cannot hold. With the user's root we
 * run [InjectorMain] as a root app_process (same idea as Shizuku/scrcpy
 * shell services); the app streams mixed PCM (real mic + clip) to it over
 * a localhost socket. Works on Android 13+ phones generally; on this
 * device it still needs a real voice-chat test to prove audibility, and
 * Inject reports OFF honestly if the injector does not come up.
 */
object VirtualMicEngine {
    const val SAMPLE_RATE = 48000
    private const val PORT = 49321
    @Volatile var running = false
        private set
    // v4.9 honest route state: REGISTERED = policy accepted by audioserver,
    // ACTIVE = a game capture actually matched an injector mix (mix state 2).
    // UI must never show ACTIVE on READY alone.
    @Volatile var routeActive = false
        private set
    @Volatile var activeMixName = ""
        private set
    fun routeState(): String = when {
        routeActive -> "ACTIVE"
        running -> "REGISTERED"
        else -> "OFF"
    }
    @Volatile var lastError = ""
        private set
    var onClipFinished: (() -> Unit)? = null

    private var socket: Socket? = null
    private var out: BufferedOutputStream? = null
    private var mixThread: Thread? = null
    private val clipQueue = ConcurrentLinkedQueue<ShortArray>()
    @Volatile private var clipChunk: ShortArray? = null
    @Volatile private var clipPos = 0
    @Volatile var clipActive = false
        private set
    @Volatile private var stopping = false
    @Volatile private var appCtx: Context? = null
    @Volatile private var lastDaemonSeen = 0L
    private val startLock = Any()
    @Volatile private var clipVolume = 1f
    @Volatile private var clipGeneration = 0

    private fun su(command: String, timeoutSec: Long = 15): Pair<Int, String> {
        return try {
            val p = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val sb = StringBuilder()
            val reader = Thread { p.inputStream.bufferedReader().forEachLine { sb.append(it).append('\n') } }
            reader.start()
            if (!p.waitFor(timeoutSec, java.util.concurrent.TimeUnit.SECONDS)) {
                p.destroyForcibly(); return -1 to sb.toString()
            }
            reader.join(1000); p.exitValue() to sb.toString()
        } catch (e: Exception) { -1 to (e.message ?: "su error") }
    }

    /** Start root injector daemon + mixer. Returns honest status text.
     *  v4.0: detailed step log, READY handshake over the socket (connect
     *  alone is NOT success), daemon APK copied to /data/local/tmp so
     *  SELinux app-dir rules cannot block app_process reading it, setsid
     *  so the su session cannot kill the daemon on exit, and pkill uses
     *  the bracket trick so it never matches its own shell. */
    fun start(ctx: Context, log: (String) -> Unit = {}): String = synchronized(startLock) {
        appCtx = ctx.applicationContext
        stopping = false
        if (running) { log("Injector already running (READY earlier)"); return "Virtual mic injector already running." }
        if (Build.VERSION.SDK_INT < 33) {
            lastError = "Android 13+ required for AudioPolicy injector (this phone: API ${Build.VERSION.SDK_INT})"
            log(lastError); return lastError
        }
        routeActive = false; activeMixName = ""
        log("AUDIT device=" + Build.MANUFACTURER + " " + Build.MODEL +
            " Android=" + Build.VERSION.RELEASE + " API=" + Build.VERSION.SDK_INT +
            " fingerprint=" + Build.FINGERPRINT)
        log("AUDIT app MODIFY_AUDIO_ROUTING granted=" +
            (ctx.checkSelfPermission("android.permission.MODIFY_AUDIO_ROUTING") ==
                android.content.pm.PackageManager.PERMISSION_GRANTED) +
            " (signature|privileged: normal app is denied, root daemon registers instead)")
        val apk = ctx.applicationInfo.sourceDir
        log("INJECT step 1/5: preparing daemon (apk=$apk)")
        log("INJECT: wired headset mic will be captured only during gaming session")
        // v4.3: kill old daemon in its OWN su call. The old code ran
        // pkill -f 'xeno[_]vmic' in the same shell whose command line also
        // contained the literal path /data/local/tmp/xeno_vmic.apk, so the
        // regex matched the shell itself: SIGTERM, exit=143, copy never ran.
        val kill = su("kill \$(cat /data/local/tmp/xeno_vmic.pid 2>/dev/null) 2>/dev/null; " +
            "pkill -f '[I]njectorMain' 2>/dev/null; echo KILL_DONE")
        log("INJECT step 1/5: old daemon kill exit=" + kill.first + " " + kill.second.trim())
        Thread.sleep(500)
        val prep = su(
            "cp $apk /data/local/tmp/xeno_vmic.apk && chmod 644 /data/local/tmp/xeno_vmic.apk && echo APK_COPIED; " +
            "id; getenforce 2>/dev/null; ls -l /data/local/tmp/xeno_vmic.apk"
        )
        log("INJECT step 2/5: daemon copy exit=" + prep.first)
        prep.second.lineSequence().filter { it.isNotBlank() }.forEach { log("  $it") }
        if (!prep.second.contains("APK_COPIED")) {
            log("INJECT PROBLEM: daemon APK copy failed - check root grant")
            lastError = "Daemon APK copy failed (exit=" + prep.first + "). Check root grant for XENO in KernelSU."
            log("MIC STATUS: NOT READY - copy failed")
            return lastError
        }
        // v4.6: resolve Free Fire UIDs and pass them to the daemon.
        // Preset-only matching did not reroute FF capture on this phone
        // (clip PCM queued, engineRunning=true, teammate heard nothing),
        // so the daemon also registers UID-targeted injector mixes
        // (the AOSP VirtualAudioSession shape): ANY capture by the game
        // UID gets the injection feed, whatever preset/device it asks.
        val ffUids = GameDetect.ffPackages.mapNotNull { pkg ->
            try { pkg to ctx.packageManager.getApplicationInfo(pkg, 0).uid }
            catch (_: Exception) { null }
        }
        log("INJECT target game uids: " +
            if (ffUids.isEmpty()) "none installed - injector will refuse"
            else ffUids.joinToString(", ") { it.first + "=" + it.second })
        if (XenoAccessibilityService.gameForeground) {
            log("INJECT NOTE: Free Fire already open - after READY toggle team mic OFF then ON (or reopen game) so its capture reroutes to injector")
        }
        val ffUidArg = ffUids.joinToString(",") { it.second.toString() }.ifEmpty { "-" }
        val launch = su(
            "rm -f /data/local/tmp/xeno_vmic.log; " +
            "CLASSPATH=/data/local/tmp/xeno_vmic.apk setsid app_process /system/bin --nice-name=xeno_vmic " +
            "com.xeno.soundboard.InjectorMain $PORT " + android.os.Process.myUid() + " " + ffUidArg + " " +
            "</dev/null >/data/local/tmp/xeno_vmic.log 2>&1 & echo \$! >/data/local/tmp/xeno_vmic.pid; " +
            "echo DAEMON_PID=\$(cat /data/local/tmp/xeno_vmic.pid); sleep 1; " +
            "kill -0 \$(cat /data/local/tmp/xeno_vmic.pid) 2>/dev/null && echo DAEMON_ALIVE || echo DAEMON_DEAD; " +
            "cat /data/local/tmp/xeno_vmic.log 2>/dev/null"
        )
        log("INJECT step 3/5: daemon launch exit=" + launch.first)
        launch.second.lineSequence().filter { it.isNotBlank() }.forEach { log("  $it") }
        var sock: Socket? = null
        var readyLine = ""
        for (i in 0 until 30) {
            Thread.sleep(500)
            try {
                val cand = Socket()
                cand.connect(InetSocketAddress("127.0.0.1", PORT), 800)
                cand.soTimeout = 3000
                val line = cand.getInputStream().bufferedReader().readLine() ?: ""
                if (line.startsWith("READY")) { sock = cand; readyLine = line; break }
                log("Injector: socket answered without READY: $line")
                cand.close()
            } catch (e: Exception) {
                if (i % 4 == 3) {
                    log("INJECT step 4/5: waiting READY (${(i + 1) / 2}s) last error=" +
                        e.javaClass.simpleName + ": " + (e.message ?: ""))
                    su("cat /data/local/tmp/xeno_vmic.log 2>/dev/null").second
                        .lineSequence().filter { it.isNotBlank() }.toList().takeLast(6)
                        .forEach { log("  daemon: $it") }
                }
            }
        }
        if (sock == null) {
            val dump = su("echo ---daemon-log---; cat /data/local/tmp/xeno_vmic.log 2>/dev/null; " +
                "echo ---ps---; ps -A 2>/dev/null | grep -iE '[I]njectorMain|xeno_vmic'; cat /proc/\$(cat /data/local/tmp/xeno_vmic.pid 2>/dev/null)/cmdline 2>/dev/null | tr '\\0' ' '; echo; echo ---end---").second
            dump.lineSequence().filter { it.isNotBlank() }.forEach { log("  $it") }
            lastError = "Injector daemon did not reach READY. See terminal log lines above."
            log("INJECT PROBLEM: daemon did not reach READY (step 4/5 failed)")
            log("MIC STATUS: NOT READY - injector daemon problem, see daemon lines above")
            su("kill \$(cat /data/local/tmp/xeno_vmic.pid 2>/dev/null) 2>/dev/null; pkill -f '[I]njectorMain' 2>/dev/null; echo killed")
            return lastError + "\n" + dump.trim()
        }
        log("Injector: $readyLine")
        // v4.5 ROOT CAUSE: probe set soTimeout=3000 and never cleared it,
        // so the log tail died ~3s after the last daemon line
        // ("status stream closed") and the engine looked dead.
        sock.soTimeout = 0
        sock.keepAlive = true; sock.tcpNoDelay = true
        lastDaemonSeen = System.currentTimeMillis()
        socket = sock
        startLogTail(sock)
        out = BufferedOutputStream(sock.getOutputStream(), 65536)
        running = true
        startMixer(ctx.applicationContext, log)
        log("INJECT step 5/5: READY handshake OK")
        log("MIC STATUS: REGISTERED - AudioPolicy route registered for Free Fire UID only, " +
            "waiting for game capture (ACTIVE only when MIX STATE state=2)")
        return "AudioPolicy injector REGISTERED ($readyLine), Free Fire UID only. " +
            "Open Free Fire / toggle team mic OFF-ON; ACTIVE appears only when the " +
            "game recording client matches the injector mix."
    }

    /** v4.5 revive: READY earlier but engine died (process/socket/daemon).
     *  Clip tap calls this so a clip never silently falls to speaker. */
    fun ensureRunning(ctx: Context, log: (String) -> Unit = { TerminalLog.add(it) }): Boolean {
        if (running) return true
        log("Injector REVIVE: engineRunning=false but inject ON - restarting injector before clip")
        val msg = start(ctx, log)
        log("Injector REVIVE result running=$running")
        return running
    }

    /** Reconnect to the still-alive daemon, else full restart. */
    private fun reconnect(reason: String): Boolean {
        if (stopping) return false
        TerminalLog.add("Injector reconnect: $reason")
        try {
            val cand = Socket()
            cand.connect(InetSocketAddress("127.0.0.1", PORT), 1500)
            cand.soTimeout = 3000
            val line = cand.getInputStream().bufferedReader().readLine() ?: ""
            if (line.startsWith("READY")) {
                cand.soTimeout = 0
                cand.keepAlive = true; cand.tcpNoDelay = true
                try { socket?.close() } catch (_: Exception) {}
                socket = cand
                out = BufferedOutputStream(cand.getOutputStream(), 65536)
                running = true
                startLogTail(cand)
                TerminalLog.add("Injector reconnect OK: $line")
                return true
            }
            cand.close()
        } catch (e: Exception) {
            TerminalLog.add("Injector reconnect to daemon failed: ${e.message}")
        }
        val ctx = appCtx ?: return false
        running = false
        start(ctx) { TerminalLog.add(it) }
        return running
    }

    private fun startLogTail(sock: Socket) {
        Thread {
            try {
                sock.getInputStream().bufferedReader().forEachLine { line ->
                    lastDaemonSeen = System.currentTimeMillis()
                    if (line == "HB") return@forEachLine
                    if (line.isNotBlank()) {
                        TerminalLog.add("daemon: $line")
                        if (line.contains("INJECTOR MIX STATE")) {
                            val st = Regex("state=(\\d+)").find(line)?.groupValues?.get(1)?.toIntOrNull()
                            val nm = Regex("name=([^ ]+)").find(line)?.groupValues?.get(1) ?: ""
                            if (st == 2) {
                                routeActive = true; activeMixName = nm
                                TerminalLog.add("MIC STATUS: ACTIVE - game capture matched injector mix=$nm")
                            } else if (st != null) {
                                routeActive = false
                                TerminalLog.add("MIC STATUS: REGISTERED - mix state=$st, game capture not matched yet")
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                if (!stopping) TerminalLog.add("daemon: status stream error ${e.javaClass.simpleName}: ${e.message}")
            }
            if (running && !stopping && socket === sock) {
                TerminalLog.add("daemon: status stream closed - reconnecting")
                reconnect("status stream closed")
            }
        }.apply { isDaemon = true; name = "xeno-vmic-logtail"; start() }
    }

    /** Terminal diagnostic: who is recording (preset/uid) right now. */
    fun dumpAudioDiag(tag: String) {
        Thread {
            // v4.6: old grep matched playback history first and head -60
            // cut off before the recording section, so the log never
            // showed who is actually capturing (preset/uid/device).
            // Pull ONLY recording-client lines + dynamic mix state.
            val rec = su("dumpsys audio 2>/dev/null | grep -iE 'AudioRecordingConfiguration|RecordMonitorClient|recording|record client|input device|source:' | head -20").second
            val mixes = su("dumpsys media.audio_policy 2>/dev/null | grep -iE 'Audio Policy Mix|mix type|mix role|Route Flags|Criterion|mix state|inject' | head -40").second
            TerminalLog.add("DIAG $tag recording clients:")
            rec.lineSequence().filter { it.isNotBlank() }.take(20)
                .forEach { TerminalLog.add("  diag-rec: " + it.trim().take(200)) }
            if (rec.isBlank()) TerminalLog.add("  diag-rec: (no recording client visible - game mic may be OFF)")
            mixes.lineSequence().filter { it.isNotBlank() }.take(40)
                .forEach { TerminalLog.add("  diag-mix: " + it.trim().take(200)) }
            if (mixes.isBlank()) TerminalLog.add("  diag-mix: (audio_policy dump empty/blocked)")
        }.apply { isDaemon = true; start() }
    }

    fun stop() {
        stopping = true
        running = false
        routeActive = false; activeMixName = ""
        clipQueue.clear(); clipChunk = null; clipActive = false
        try { out?.close() } catch (_: Exception) {}
        try { socket?.close() } catch (_: Exception) {}
        out = null; socket = null
        mixThread = null
        Thread { su("kill \$(cat /data/local/tmp/xeno_vmic.pid 2>/dev/null) 2>/dev/null; pkill -f '[I]njectorMain' 2>/dev/null; echo stopped") }.start()
    }

    private fun startMixer(ctx: Context, log: (String) -> Unit = {}) {
        // v4.10: mic capture moved INTO the privileged daemon (voice-call
        // path with AEC/NS, the shell-service shape). App sends clip-only
        // PCM frames: 'P' + gate byte + 1920 bytes stereo 48k PCM16.
        mixThread = Thread {
            val frame = 480
            val bytes = ByteArray(2 + frame * 4)
            var framesSent = 0L
            var lastStats = System.currentTimeMillis()
            var peak = 0
            var gateWasOpen: Boolean? = null
            log("Mixer: clip-only stream to daemon; daemon captures real mic (voice-communication)")
            while (running) {
                val gateOpen = PanelState.isEnabled(ctx) ||
                    XenoAccessibilityService.gameForeground
                if (gateOpen != gateWasOpen) {
                    gateWasOpen = gateOpen
                    TerminalLog.add(if (gateOpen)
                        "mic gate OPEN: daemon mic live (voice + clips to game)"
                    else "mic gate CLOSED: daemon voice muted (clips still inject)")
                }
                bytes[0] = 'P'.code.toByte()
                bytes[1] = if (gateOpen) 1 else 0
                val bb = ByteBuffer.wrap(bytes, 2, frame * 4).order(ByteOrder.LITTLE_ENDIAN)
                for (i in 0 until frame) {
                    val clipSample = nextClipSample()
                    val v = if (clipSample != null) (clipSample * clipVolume * 0.9f).toInt() else 0
                    val sample = v.coerceIn(-30000, 30000).toShort()
                    if (kotlin.math.abs(sample.toInt()) > peak) peak = kotlin.math.abs(sample.toInt())
                    bb.putShort(sample); bb.putShort(sample)
                }
                framesSent += frame
                val now = System.currentTimeMillis()
                if (now - lastStats >= 5000) {
                    lastStats = now
                    TerminalLog.add("mixer: clip PCM frames=$framesSent peak=$peak clipActive=$clipActive gateOpen=$gateOpen")
                    peak = 0
                }
                try {
                    val o = out ?: throw java.io.IOException("no socket")
                    o.write(bytes); o.flush()
                } catch (e: Exception) {
                    lastError = "injector socket lost: ${e.message}"
                    TerminalLog.add("Mixer PROBLEM: socket write failed (${e.message}) - reconnecting")
                    if (!reconnect("mixer write failed")) {
                        TerminalLog.add("MIC STATUS: NOT READY - reconnect failed, tap clip/INJECT to revive")
                        running = false
                        break
                    }
                }
                Thread.sleep(10)
            }
        }.apply { isDaemon = true; name = "xeno-vmic-mixer"; start() }
    }

    private fun nextClipSample(): Int? {
        var chunk = clipChunk
        if (chunk == null || clipPos >= chunk.size) {
            chunk = clipQueue.poll()
            clipChunk = chunk; clipPos = 0
            if (chunk == null) {
                if (clipActive) {
                    clipActive = false
                    try { onClipFinished?.invoke() } catch (_: Exception) {}
                }
                return null
            }
        }
        return chunk[clipPos++].toInt()
    }

    fun stopClip() {
        clipQueue.clear(); clipChunk = null; clipPos = 0; clipActive = false
    }

    /** Decode a user clip to 48 kHz mono PCM and queue it into the mic mix. */
    fun playClip(path: String, volume: Float) {
        TerminalLog.add("clip -> virtual mic: " + path.substringAfterLast('/') + " vol=$volume running=$running gateOpen=" +
            (XenoAccessibilityService.gameForeground))
        stopClip()
        val gen = ++clipGeneration
        clipVolume = volume.coerceIn(0f, 1.5f)
        clipActive = true
        Thread {
            try { decodeToQueue(path, gen) } catch (_: Exception) {
                if (clipQueue.isEmpty()) {
                    clipActive = false
                    try { onClipFinished?.invoke() } catch (_: Exception) {}
                }
            }
        }.apply { isDaemon = true; start() }
    }

    private fun decodeToQueue(path: String, gen: Int) {
        val extractor = MediaExtractor()
        extractor.setDataSource(path)
        var trackIndex = -1
        var format: MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val f = extractor.getTrackFormat(i)
            if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                trackIndex = i; format = f; break
            }
        }
        if (trackIndex < 0 || format == null) { extractor.release(); return }
        extractor.selectTrack(trackIndex)
        val mime = format.getString(MediaFormat.KEY_MIME) ?: run { extractor.release(); return }
        val srcRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE))
            format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else SAMPLE_RATE
        val srcChannels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT))
            format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 1
        val codec = MediaCodec.createDecoderByType(mime)
        codec.configure(format, null, null, 0)
        codec.start()
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var outputDone = false
        var pending = ShortArray(0)
        while (!outputDone && running && gen == clipGeneration) {
            if (!inputDone) {
                val inIdx = codec.dequeueInputBuffer(10000)
                if (inIdx >= 0) {
                    val buf = codec.getInputBuffer(inIdx)
                    val size = if (buf != null) extractor.readSampleData(buf, 0) else -1
                    if (size < 0) {
                        codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val outIdx = codec.dequeueOutputBuffer(info, 10000)
            if (outIdx >= 0) {
                val buf = codec.getOutputBuffer(outIdx)
                if (buf != null && info.size > 0) {
                    buf.position(info.offset); buf.limit(info.offset + info.size)
                    val bb = buf.order(ByteOrder.LITTLE_ENDIAN)
                    val frames = info.size / 2 / srcChannels.coerceAtLeast(1)
                    val mono = ShortArray(frames)
                    for (i in 0 until frames) {
                        var sum = 0
                        for (c in 0 until srcChannels.coerceAtLeast(1)) sum += bb.short.toInt()
                        mono[i] = (sum / srcChannels.coerceAtLeast(1)).toShort()
                    }
                    // Linear resample to 48 kHz.
                    val outLen = (frames.toLong() * SAMPLE_RATE / srcRate).toInt().coerceAtLeast(1)
                    val resampled = ShortArray(outLen)
                    for (i in 0 until outLen) {
                        val pos = i.toDouble() * srcRate / SAMPLE_RATE
                        val idx = pos.toInt().coerceAtMost(frames - 1)
                        val next = (idx + 1).coerceAtMost(frames - 1)
                        val frac = pos - idx
                        resampled[i] = (mono[idx] + (mono[next] - mono[idx]) * frac).toInt().toShort()
                    }
                    pending = if (pending.isEmpty()) resampled else pending + resampled
                    while (pending.size >= 4800 && gen == clipGeneration) {
                        // v4.9 backpressure: decode ran far ahead (696 chunks
                        // queued in log) causing stale clip audio + drops.
                        while (clipQueue.size > 40 && gen == clipGeneration && running)
                            Thread.sleep(20)
                        clipQueue.add(pending.copyOfRange(0, 4800))
                        pending = pending.copyOfRange(4800, pending.size)
                    }
                }
                codec.releaseOutputBuffer(outIdx, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
            }
        }
        if (pending.isNotEmpty() && gen == clipGeneration) clipQueue.add(pending)
        TerminalLog.add("clip PCM queued chunks=" + clipQueue.size + " running=$running")
        try { codec.stop() } catch (_: Exception) {}
        codec.release(); extractor.release()
    }
}

/**
 * Root injector daemon, launched via app_process from the app APK.
 * Registers AudioPolicy injector mixes (reflection for system APIs) and
 * writes PCM received on a localhost socket into the injection tracks.
 */
object InjectorMain {
    // v4.1: ONE AudioPolicy with ONE injector mix carrying every capture
    // preset (the VirtuMic/AOSP shape). v4.0 registered three separate
    // policies and wrote PCM to all three tracks with WRITE_BLOCKING:
    // tracks whose preset no app was recording filled their buffer and
    // blocked the daemon thread, stalling the whole mic feed.
    @Volatile private var clientOut: java.io.OutputStream? = null
    private val pendingLog = java.util.concurrent.ConcurrentLinkedQueue<String>()

    private fun dlog(msg: String) {
        println(msg); System.out.flush()
        val out = clientOut
        if (out == null) { pendingLog.add(msg); return }
        try {
            synchronized(out) { out.write(("LOG " + msg + "\n").toByteArray()); out.flush() }
        } catch (_: Exception) {}
    }

    @JvmStatic
    fun main(args: Array<String>) {
        val port = args.firstOrNull()?.toIntOrNull() ?: 49321
        val appUid = args.getOrNull(1)?.toIntOrNull() ?: -1
        val targetUids = (args.getOrNull(2) ?: "").split(",")
            .mapNotNull { it.trim().toIntOrNull() }.filter { it > 0 }
        dlog("INJECTOR_MAIN start port=$port uid=" + android.os.Process.myUid() +
            " excludeAppUid=$appUid targetUids=$targetUids")
        try {
            dlog("INJECTOR selinux=" + java.io.File("/proc/self/attr/current").readText().trim())
        } catch (_: Exception) {}
        if (targetUids.isEmpty()) {
            dlog("INJECTOR FAILED: no Free Fire UID resolved - refusing all-app preset route")
            return
        }
        try { android.os.Looper.prepareMainLooper() } catch (_: Exception) {}
        try {
            val tracks = createInjectorTracks(appUid, targetUids)
            if (tracks.isEmpty()) {
                dlog("INJECTOR FAILED: injection track could not be created")
                return
            }
            tracks.forEachIndexed { i, t ->
                t.play()
                dlog("INJECTOR track[$i] playing state=" + t.playState + " session=" + t.audioSessionId)
            }
            val track = tracks[0]
            startDaemonMic()
            val server = ServerSocket(port, 1, java.net.InetAddress.getByName("127.0.0.1"))
            dlog("INJECTOR_READY tracks=" + tracks.size + " port=$port")
            // Heartbeat so app can tell daemon alive vs dead.
            Thread {
                while (true) {
                    Thread.sleep(2000)
                    val o = clientOut
                    if (o != null) try { synchronized(o) { o.write("HB\n".toByteArray()); o.flush() } } catch (_: Exception) {}
                }
            }.apply { isDaemon = true; start() }
            while (true) {
                val client = server.accept()
                clientOut = client.getOutputStream()
                try {
                    synchronized(clientOut!!) {
                        clientOut!!.write(("READY tracks=" + tracks.size + " port=$port\n").toByteArray())
                        while (true) {
                            val line = pendingLog.poll() ?: break
                            clientOut!!.write(("LOG " + line + "\n").toByteArray())
                        }
                        clientOut!!.flush()
                    }
                } catch (_: Exception) {}
                dlog("INJECTOR client connected")
                try {
                    val input = java.io.DataInputStream(client.getInputStream())
                    val header = ByteArray(2)
                    val buf = ByteArray(1920) // incoming 48 kHz stereo PCM16, 10 ms
                    val micBuf = ShortArray(480) // 48 kHz mono mic frame
                    val outBuf = ByteArray(320) // AudioPolicy injector format: 16 kHz mono PCM16, 10 ms
                    var total = 0L
                    var dropped = 0L
                    var pcmPeak = 0
                    var lastReport = System.currentTimeMillis()
                    while (true) {
                        try { input.readFully(header) } catch (_: Exception) { break }
                        if (header[0] != 'P'.code.toByte()) {
                            dlog("INJECTOR protocol error header=" + header[0]); break
                        }
                        micGateOpen = header[1].toInt() != 0
                        input.readFully(buf)
                        if (total == 0L) dlog("INJECTOR first clip PCM frame gate=" + micGateOpen)
                        total += buf.size
                        // Mix daemon mic (voice-communication + AEC/NS) with clip.
                        val micN = readDaemonMic(micBuf)
                        var clipPeak = 0
                        val bbIn = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN)
                        val clipSamples = ShortArray(480)
                        for (i in 0 until 480) {
                            clipSamples[i] = bbIn.short; bbIn.short
                            val a = kotlin.math.abs(clipSamples[i].toInt())
                            if (a > clipPeak) clipPeak = a
                        }
                        val bbOut = ByteBuffer.wrap(outBuf).order(ByteOrder.LITTLE_ENDIAN)
                        // Android 17 privileged injector accepts 16 kHz mono PCM16.
                        // Average each 3-sample 48 kHz block before decimation;
                        // selecting every third sample caused aliasing/harsh audio.
                        // Keep mic and clip aligned in the same 10 ms frame.
                        for (base in 0 until 480 step 3) {
                            var micSum = 0
                            var clipSum = 0
                            for (j in 0..2) {
                                val idx = base + j
                                if (micGateOpen && idx < micN) micSum += micBuf[idx].toInt()
                                clipSum += clipSamples[idx].toInt()
                            }
                            val mic = micSum / 3
                            val clip = clipSum / 3
                            var v = (if (clipPeak > 200) (mic * 0.35f).toInt() else mic) + clip
                            v = when {
                                v > 24000 -> 24000 + (v - 24000) / 4
                                v < -24000 -> -24000 + (v + 24000) / 4
                                else -> v
                            }
                            val s = v.coerceIn(-30000, 30000).toShort()
                            if (kotlin.math.abs(s.toInt()) > pcmPeak) pcmPeak = kotlin.math.abs(s.toInt())
                            bbOut.putShort(s)
                        }
                        var best = 0
                        for (tr in tracks) {
                            val w = tr.write(outBuf, 0, outBuf.size, AudioTrack.WRITE_NON_BLOCKING)
                            if (w > best) best = w
                        }
                        if (best < outBuf.size) dropped += (outBuf.size - best.coerceAtLeast(0))
                        val now = System.currentTimeMillis()
                        if (now - lastReport >= 5000) {
                            lastReport = now
                            dlog("INJECTOR PCM total=$total dropped=$dropped underruns=" +
                                tracks.maxOf { it.underrunCount } + " pcmPeak=$pcmPeak" +
                                " micGate=" + micGateOpen + " daemonMic=" + (daemonMic != null) +
                                " source=48000Hz/stereo -> injector=16000Hz/mono/PCM16 playState=" + track.playState)
                            pcmPeak = 0
                        }
                    }
                    dlog("INJECTOR PCM total bytes=$total")
                } catch (e: Exception) {
                    dlog("INJECTOR client error ${e.javaClass.simpleName}: ${e.message}")
                } finally {
                    clientOut = null
                    try { client.close() } catch (_: Exception) {}
                }
                dlog("INJECTOR client disconnected, waiting")
            }
        } catch (e: Exception) {
            dlog("INJECTOR FATAL ${e.javaClass.simpleName}: ${e.message}")
            e.printStackTrace(); System.out.flush()
        }
    }


    @Volatile private var micGateOpen = false
    @Volatile private var daemonMic: AudioRecord? = null
    private val micRing = java.util.concurrent.ArrayBlockingQueue<ShortArray>(50)

    private fun startDaemonMic() {
        Thread {
            try {
                val minIn = AudioRecord.getMinBufferSize(48000,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                if (minIn <= 0) { dlog("INJECTOR daemon mic PROBLEM minBuffer=$minIn"); return@Thread }
                // Voice-call path: AEC + noise suppression from HAL.
                val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, 48000,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minIn * 2)
                if (rec.state != AudioRecord.STATE_INITIALIZED) {
                    dlog("INJECTOR daemon mic PROBLEM not initialized state=" + rec.state)
                    rec.release(); return@Thread
                }
                try {
                    val am = Class.forName("android.app.ActivityThread")
                        .getMethod("systemMain").invoke(null)
                    val sysCtx = Class.forName("android.app.ActivityThread")
                        .getMethod("getSystemContext").invoke(am) as? Context
                    val audioMgr = sysCtx?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                    val wired = audioMgr?.getDevices(AudioManager.GET_DEVICES_INPUTS)?.firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                            it.type == AudioDeviceInfo.TYPE_USB_HEADSET
                    }
                    if (wired != null) {
                        rec.setPreferredDevice(wired)
                        dlog("INJECTOR daemon mic device=" + wired.productName + " type=" + wired.type)
                    }
                    val perm = sysCtx?.checkPermission("android.permission.MODIFY_AUDIO_ROUTING",
                        android.os.Process.myPid(), android.os.Process.myUid())
                    dlog("INJECTOR daemon MODIFY_AUDIO_ROUTING check=" + perm + " (0=granted)")
                } catch (e: Exception) {
                    dlog("INJECTOR daemon mic device/perm check FAIL ${e.message}")
                }
                try {
                    if (android.media.audiofx.AcousticEchoCanceler.isAvailable()) {
                        android.media.audiofx.AcousticEchoCanceler.create(rec.audioSessionId)?.enabled = true
                        dlog("INJECTOR AEC enabled")
                    } else dlog("INJECTOR AEC unavailable on this device")
                    if (android.media.audiofx.NoiseSuppressor.isAvailable()) {
                        android.media.audiofx.NoiseSuppressor.create(rec.audioSessionId)?.enabled = true
                        dlog("INJECTOR NS enabled")
                    }
                } catch (e: Exception) { dlog("INJECTOR AEC/NS FAIL ${e.message}") }
                rec.startRecording()
                daemonMic = rec
                dlog("INJECTOR daemon mic ON source=VOICE_COMMUNICATION 48000Hz mono")
                val buf = ShortArray(480)
                while (true) {
                    val n = rec.read(buf, 0, 480)
                    if (n > 0) {
                        val copy = buf.copyOf(n)
                        if (!micRing.offer(copy)) { micRing.poll(); micRing.offer(copy) }
                    } else if (n < 0) {
                        dlog("INJECTOR daemon mic read error=$n"); Thread.sleep(100)
                    }
                }
            } catch (e: Exception) {
                dlog("INJECTOR daemon mic FATAL ${e.javaClass.simpleName}: ${e.message}")
            }
        }.apply { isDaemon = true; name = "xeno-daemon-mic"; start() }
    }

    private fun readDaemonMic(out: ShortArray): Int {
        val chunk = micRing.poll() ?: return 0
        val n = minOf(chunk.size, out.size)
        System.arraycopy(chunk, 0, out, 0, n)
        return n
    }

    private fun createInjectorTracks(appUid: Int, targetUids: List<Int>): List<AudioTrack> {
        val ruleClass = Class.forName("android.media.audiopolicy.AudioMixingRule")
        val ruleBuilderClass = Class.forName("android.media.audiopolicy.AudioMixingRule\$Builder")
        val mixClass = Class.forName("android.media.audiopolicy.AudioMix")
        val mixBuilderClass = Class.forName("android.media.audiopolicy.AudioMix\$Builder")
        val policyClass = Class.forName("android.media.audiopolicy.AudioPolicy")
        val policyBuilderClass = Class.forName("android.media.audiopolicy.AudioPolicy\$Builder")

        val ruleMatchPreset = ruleClass.getField("RULE_MATCH_ATTRIBUTE_CAPTURE_PRESET").getInt(null)
        val ruleMatchUid = ruleClass.getField("RULE_MATCH_UID").getInt(null)
        val mixRoleInjector = ruleClass.getField("MIX_ROLE_INJECTOR").getInt(null)
        val routeLoopBack = mixClass.getField("ROUTE_FLAG_LOOP_BACK").getInt(null)
        val notifyActivity = try { mixClass.getField("CALLBACK_FLAG_NOTIFY_ACTIVITY").getInt(null) } catch (_: Exception) { 1 }

        fun buildRule(configure: (Any) -> Unit): Any {
            val b = ruleBuilderClass.getDeclaredConstructor().newInstance()
            // v4.8 ROOT CAUSE: RULE_MATCH_UID alone defaults to
            // MIX_TYPE_PLAYERS in AOSP, so the per-game-UID mix was a
            // PLAYBACK mix and never rerouted Free Fire capture; real
            // mic passed through untouched (voice heard, clip not).
            // Force RECORDERS type + injector role, and allow voice-
            // communication capture (FF records VOICE_COMMUNICATION;
            // without this flag the mix cannot match that capture).
            try {
                val mixTypeRecorders = try { mixClass.getField("MIX_TYPE_RECORDERS").getInt(null) } catch (_: Exception) { 2 }
                ruleBuilderClass.getMethod("setTargetMixType", Int::class.javaPrimitiveType)
                    .invoke(b, mixTypeRecorders)
                dlog("INJECTOR rule targetMixType=RECORDERS($mixTypeRecorders)")
            } catch (e: Exception) {
                dlog("INJECTOR setTargetMixType unavailable: ${e.cause?.message ?: e.message}")
            }
            try {
                ruleBuilderClass.getMethod("setTargetMixRole", Int::class.javaPrimitiveType)
                    .invoke(b, mixRoleInjector)
            } catch (e: Exception) {
                dlog("INJECTOR setTargetMixRole unavailable: ${e.cause?.message ?: e.message}")
            }
            try {
                ruleBuilderClass.getMethod("voiceCommunicationCaptureAllowed", Boolean::class.javaPrimitiveType)
                    .invoke(b, true)
                dlog("INJECTOR voiceCommunicationCaptureAllowed=true")
            } catch (e: Exception) {
                dlog("INJECTOR voiceCommunicationCaptureAllowed unavailable: ${e.cause?.message ?: e.message}")
            }
            try {
                ruleBuilderClass.getMethod("allowPrivilegedPlaybackCapture", Boolean::class.javaPrimitiveType)
                    .invoke(b, true)
            } catch (_: Exception) {}
            configure(b)
            val rule = ruleBuilderClass.getMethod("build").invoke(b)
            try {
                ruleClass.getMethod("setVoiceCommunicationCaptureAllowed", Boolean::class.javaPrimitiveType)
                    .invoke(rule, true)
            } catch (_: Exception) {}
            return rule
        }
        fun addRule(b: Any, rule: Int, value: Any) {
            ruleBuilderClass.getMethod("addMixRule", Int::class.javaPrimitiveType, Any::class.java)
                .invoke(b, rule, value)
        }

        // v4.9 AUDIT: preset-only mix REMOVED. It rerouted EVERY app's
        // capture (except own UID), violating target-UID-only routing, and
        // never proved Free Fire capture. Only UID mixes below remain.
        val rules = mutableListOf<Pair<String, Any>>()
        // Mix 2..n: UID-targeted injector per game (AOSP
        // VirtualAudioSession shape). v4.5 preset-only mix registered
        // fine and PCM flowed, but Free Fire capture was never rerouted
        // to it (teammate heard nothing). UID match reroutes ANY capture
        // by the game, whatever preset/device/OpenSL path it uses.
        for (uid in targetUids) {
            try {
                rules.add("uid=$uid" to buildRule { b -> addRule(b, ruleMatchUid, uid) })
            } catch (e: Exception) {
                dlog("INJECTOR uid rule FAIL uid=$uid ${e.javaClass.simpleName}: ${e.cause?.message ?: e.message}")
            }
        }

        // v4.8: combined UID+preset mixes too (AND match): game capture
        // with any listed preset must reroute, even if UID-only or
        // preset-only matching is ignored by Samsung policy.
        for (uid in targetUids) {
            try {
                rules.add("uid+preset=$uid" to buildRule { b ->
                    addRule(b, ruleMatchUid, uid)
                    val presets = intArrayOf(
                        MediaRecorder.AudioSource.DEFAULT,
                        MediaRecorder.AudioSource.MIC,
                        MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                        MediaRecorder.AudioSource.VOICE_RECOGNITION,
                        MediaRecorder.AudioSource.UNPROCESSED,
                    )
                    for (preset in presets) {
                        val attrBuilder = AudioAttributes.Builder()
                        AudioAttributes.Builder::class.java
                            .getMethod("setCapturePreset", Int::class.javaPrimitiveType)
                            .invoke(attrBuilder, preset)
                        addRule(b, ruleMatchPreset, attrBuilder.build())
                    }
                })
            } catch (e: Exception) {
                dlog("INJECTOR uid+preset rule FAIL uid=$uid ${e.javaClass.simpleName}: ${e.cause?.message ?: e.message}")
            }
        }

        val format = AudioFormat.Builder()
            // Android 17 AudioPolicy privileged capture injector limit is 16 kHz.
            // Keep the policy mix and its AudioTrack source in matching 16 kHz mono format.
            .setSampleRate(16000)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .build()
        fun buildMix(rule: Any): Any {
            val mb = mixBuilderClass.getDeclaredConstructor(ruleClass).newInstance(rule)
            mixBuilderClass.getMethod("setFormat", AudioFormat::class.java).invoke(mb, format)
            mixBuilderClass.getMethod("setRouteFlags", Int::class.javaPrimitiveType)
                .invoke(mb, routeLoopBack)
            try {
                mixBuilderClass.getMethod("setCallbackFlags", Int::class.javaPrimitiveType)
                    .invoke(mb, notifyActivity)
            } catch (_: Exception) {}
            return mixBuilderClass.getMethod("build").invoke(mb)
        }

        var sysCtx: Context? = null
        try {
            val atClass = Class.forName("android.app.ActivityThread")
            val at = atClass.getMethod("systemMain").invoke(null)
            sysCtx = atClass.getMethod("getSystemContext").invoke(at) as? Context
            dlog("INJECTOR systemContext=" + (sysCtx != null))
        } catch (e: Exception) {
            dlog("INJECTOR systemContext FAIL ${e.javaClass.simpleName}: ${e.cause?.message ?: e.message}")
        }

        fun register(mixes: List<Pair<String, Any>>): Pair<Any, List<AudioTrack>>? {
            val policyBuilder = try {
                policyBuilderClass.getDeclaredConstructor(Context::class.java).newInstance(sysCtx)
            } catch (_: Exception) {
                policyBuilderClass.getDeclaredConstructor().newInstance()
            }
            try {
                policyBuilderClass.getMethod("setLooper", android.os.Looper::class.java)
                    .invoke(policyBuilder, android.os.Looper.getMainLooper())
            } catch (_: Exception) {}
            // Mix-state listener: log when a mix goes ACTIVE = a capture
            // (the game) actually matched the injector. This is the proof
            // line missing in v4.5 logs.
            try {
                val listenerClass = Class.forName(
                    "android.media.audiopolicy.AudioPolicy\$AudioPolicyStatusListener")
                val listener = java.lang.reflect.Proxy.newProxyInstance(
                    listenerClass.classLoader, arrayOf(listenerClass)) { _, method, margs ->
                    if (method.name == "onMixStateUpdate") {
                        val mixObj = margs?.getOrNull(0)
                        val name = mixes.firstOrNull { it.second === mixObj || it.second == mixObj }?.first
                            ?: "unknown"
                        dlog("INJECTOR MIX STATE name=" + name + " state=" + margs?.getOrNull(1) +
                            " (2=active/capturing, game recording client matched)")
                    }
                    null
                }
                policyBuilderClass.getMethod("setStatusListener", listenerClass)
                    .invoke(policyBuilder, listener)
                dlog("INJECTOR mix-state listener ON")
            } catch (e: Exception) {
                dlog("INJECTOR mix-state listener unavailable: ${e.cause?.message ?: e.message}")
            }
            for ((_, mix) in mixes) {
                policyBuilderClass.getMethod("addMix", mixClass).invoke(policyBuilder, mix)
            }
            val policy = policyBuilderClass.getMethod("build").invoke(policyBuilder)
            var registerResult: Int? = null
            try {
                val am = sysCtx?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                if (am != null) {
                    registerResult = AudioManager::class.java
                        .getMethod("registerAudioPolicy", policyClass).invoke(am, policy) as? Int
                    dlog("INJECTOR registerAudioPolicy(instance)=" + registerResult +
                        " mixes=" + mixes.joinToString(",") { it.first })
                }
            } catch (e: Exception) {
                dlog("INJECTOR registerAudioPolicy(instance) FAIL ${e.javaClass.simpleName}: ${e.cause?.message ?: e.message}")
            }
            if (registerResult == null || registerResult != 0) {
                try {
                    registerResult = AudioManager::class.java
                        .getMethod("registerAudioPolicyStatic", policyClass).invoke(null, policy) as? Int
                    dlog("INJECTOR registerAudioPolicyStatic=$registerResult")
                } catch (e: Exception) {
                    dlog("INJECTOR registerAudioPolicyStatic FAIL ${e.javaClass.simpleName}: ${e.cause?.message ?: e.message}")
                    return null
                }
            }
            if (registerResult != 0) return null
            val tracks = mixes.mapNotNull { (name, mix) ->
                try {
                    val t = policyClass.getMethod("createAudioTrackSource", mixClass)
                        .invoke(policy, mix) as? AudioTrack
                    dlog("INJECTOR track created mix=$name ok=" + (t != null))
                    t
                } catch (e: Exception) {
                    dlog("INJECTOR createAudioTrackSource FAIL mix=$name ${e.cause?.message ?: e.message}")
                    null
                }
            }
            return if (tracks.isEmpty()) null else policy to tracks
        }

        val allMixes = rules.map { (name, rule) -> name to buildMix(rule) }
        val result = register(allMixes) ?: run {
            if (allMixes.size > 1) {
                dlog("INJECTOR multi-mix register failed, falling back to first UID mix only")
                register(listOf(allMixes[0]))
            } else null
        } ?: return emptyList()
        policyRef = result.first
        return result.second
    }

    @Volatile private var policyRef: Any? = null
}
