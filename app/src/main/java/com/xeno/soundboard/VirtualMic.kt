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
    @Volatile private var clipVolume = 1f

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
    fun start(ctx: Context, log: (String) -> Unit = {}): String {
        if (running) { log("Injector already running (READY earlier)"); return "Virtual mic injector already running." }
        if (Build.VERSION.SDK_INT < 33) {
            lastError = "Android 13+ required for AudioPolicy injector (this phone: API ${Build.VERSION.SDK_INT})"
            log(lastError); return lastError
        }
        val apk = ctx.applicationInfo.sourceDir
        log("Injector: preparing daemon (apk=$apk)")
        val prep = su(
            "pkill -f 'xeno[_]vmic' 2>/dev/null; sleep 1; " +
            "cp $apk /data/local/tmp/xeno_vmic.apk && chmod 644 /data/local/tmp/xeno_vmic.apk && echo APK_COPIED; " +
            "id; getenforce 2>/dev/null; ls -l /data/local/tmp/xeno_vmic.apk"
        )
        prep.second.lineSequence().filter { it.isNotBlank() }.forEach { log("  $it") }
        val launch = su(
            "rm -f /data/local/tmp/xeno_vmic.log; " +
            "CLASSPATH=/data/local/tmp/xeno_vmic.apk setsid app_process /system/bin --nice-name=xeno_vmic " +
            "com.xeno.soundboard.InjectorMain $PORT " +
            "</dev/null >/data/local/tmp/xeno_vmic.log 2>&1 & echo DAEMON_PID=\$!"
        )
        log("Injector: " + launch.second.trim().replace("\n", " "))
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
                if (i == 9 || i == 19) {
                    log("Injector: waiting for daemon (${(i + 1) / 2}s)...")
                    su("cat /data/local/tmp/xeno_vmic.log 2>/dev/null").second
                        .lineSequence().filter { it.isNotBlank() }.forEach { log("  daemon: $it") }
                }
            }
        }
        if (sock == null) {
            val dump = su("echo ---daemon-log---; cat /data/local/tmp/xeno_vmic.log 2>/dev/null; " +
                "echo ---ps---; ps -A 2>/dev/null | grep -i 'xeno[_]vmic'; echo ---end---").second
            dump.lineSequence().filter { it.isNotBlank() }.forEach { log("  $it") }
            lastError = "Injector daemon did not reach READY. See terminal log lines above."
            log("Injector: FAILED - no READY handshake")
            su("pkill -f 'xeno[_]vmic' 2>/dev/null; echo killed")
            return lastError + "\n" + dump.trim()
        }
        log("Injector: $readyLine")
        socket = sock
        out = BufferedOutputStream(sock.getOutputStream(), 65536)
        running = true
        startMixer(ctx.applicationContext, log)
        log("Injector: READY - mic + clip mix streaming to injection track")
        return "Virtual mic injector: ON ($readyLine). Your real voice + clips mix " +
            "into the mic feed for MIC / VOICE_COMMUNICATION recording apps. " +
            "Test in Free Fire voice chat to confirm teammates hear it."
    }

    fun stop() {
        running = false
        clipQueue.clear(); clipChunk = null; clipActive = false
        try { out?.close() } catch (_: Exception) {}
        try { socket?.close() } catch (_: Exception) {}
        out = null; socket = null
        mixThread = null
        Thread { su("pkill -f 'xeno[_]vmic' 2>/dev/null; echo stopped") }.start()
    }

    private fun startMixer(ctx: Context, log: (String) -> Unit = {}) {
        mixThread = Thread {
            var rec: AudioRecord? = null
            try {
                if (ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
                    android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    val minIn = AudioRecord.getMinBufferSize(SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                    if (minIn > 0) {
                        rec = AudioRecord(MediaRecorder.AudioSource.UNPROCESSED, SAMPLE_RATE,
                            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minIn * 2)
                        try {
                            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                            val realMic = am.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull {
                                it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                                    it.type == AudioDeviceInfo.TYPE_USB_HEADSET
                            } ?: am.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull {
                                it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC
                            }
                            if (realMic != null) rec.setPreferredDevice(realMic)
                        } catch (_: Exception) {}
                        if (rec.state == AudioRecord.STATE_INITIALIZED) { rec.startRecording(); log("Mixer: real mic capture ON (voice + clip mix)") }
                        else { rec.release(); rec = null }
                    }
                }
                val frame = 480 // 10 ms at 48 kHz
                val micBuf = ShortArray(frame)
                val mixBuf = ShortArray(frame)
                val bytes = ByteArray(frame * 2)
                while (running) {
                    var micN = 0
                    if (rec != null) {
                        micN = rec.read(micBuf, 0, frame)
                        if (micN < 0) micN = 0
                    }
                    for (i in 0 until frame) {
                        var v = if (i < micN) micBuf[i].toInt() else 0
                        val clipSample = nextClipSample()
                        if (clipSample != null) v += (clipSample * clipVolume).toInt()
                        mixBuf[i] = v.coerceIn(-32768, 32767).toShort()
                    }
                    val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                    for (s in mixBuf) bb.putShort(s)
                    try {
                        out?.write(bytes); out?.flush()
                    } catch (e: Exception) {
                        lastError = "injector socket lost: ${e.message}"
                        running = false
                        break
                    }
                    if (rec == null) Thread.sleep(10)
                }
            } catch (e: Exception) {
                lastError = "mixer error: ${e.message}"
            } finally {
                try { rec?.stop() } catch (_: Exception) {}
                try { rec?.release() } catch (_: Exception) {}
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
        stopClip()
        clipVolume = volume.coerceIn(0f, 1.5f)
        clipActive = true
        Thread {
            try { decodeToQueue(path) } catch (_: Exception) {
                if (clipQueue.isEmpty()) {
                    clipActive = false
                    try { onClipFinished?.invoke() } catch (_: Exception) {}
                }
            }
        }.apply { isDaemon = true; start() }
    }

    private fun decodeToQueue(path: String) {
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
        while (!outputDone && running) {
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
                    while (pending.size >= 4800) {
                        clipQueue.add(pending.copyOfRange(0, 4800))
                        pending = pending.copyOfRange(4800, pending.size)
                    }
                }
                codec.releaseOutputBuffer(outIdx, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
            }
        }
        if (pending.isNotEmpty()) clipQueue.add(pending)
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
    @JvmStatic
    fun main(args: Array<String>) {
        val port = args.firstOrNull()?.toIntOrNull() ?: 49321
        println("INJECTOR_MAIN start port=$port uid=" + android.os.Process.myUid())
        System.out.flush()
        try { android.os.Looper.prepareMainLooper() } catch (_: Exception) {}
        try {
            val tracks = mutableListOf<AudioTrack>()
            val presets = intArrayOf(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                MediaRecorder.AudioSource.MIC,
                MediaRecorder.AudioSource.DEFAULT,
            )
            for (preset in presets) {
                try {
                    val track = createInjectorTrack(preset)
                    if (track != null) {
                        track.play(); tracks.add(track)
                        println("INJECTOR preset=$preset OK")
                    } else println("INJECTOR preset=$preset NULL")
                } catch (e: Exception) {
                    println("INJECTOR preset=$preset FAIL ${e.javaClass.simpleName}: ${e.message}")
                }
                System.out.flush()
            }
            if (tracks.isEmpty()) {
                println("INJECTOR FAILED: no injection track could be created")
                System.out.flush()
                return
            }
            val server = ServerSocket(port, 1, java.net.InetAddress.getByName("127.0.0.1"))
            println("INJECTOR_READY tracks=${tracks.size} port=$port")
            System.out.flush()
            while (true) {
                val client = server.accept()
                println("INJECTOR client connected")
                System.out.flush()
                try {
                    client.getOutputStream().write(
                        ("READY tracks=" + tracks.size + " port=" + port + "\n").toByteArray())
                    client.getOutputStream().flush()
                } catch (_: Exception) {}
                try {
                    val input = client.getInputStream()
                    val buf = ByteArray(9600)
                    var total = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total <= n) { println("INJECTOR first PCM bytes=$n"); System.out.flush() }
                        for (t in tracks) {
                            try { t.write(buf, 0, n, AudioTrack.WRITE_BLOCKING) } catch (_: Exception) {}
                        }
                    }
                    println("INJECTOR PCM total bytes=$total")
                    System.out.flush()
                } catch (_: Exception) {
                } finally {
                    try { client.close() } catch (_: Exception) {}
                }
                println("INJECTOR client disconnected, waiting")
                System.out.flush()
            }
        } catch (e: Exception) {
            println("INJECTOR FATAL ${e.javaClass.simpleName}: ${e.message}")
            e.printStackTrace()
            System.out.flush()
        }
    }

    private fun createInjectorTrack(preset: Int): AudioTrack? {
        val ruleClass = Class.forName("android.media.audiopolicy.AudioMixingRule")
        val ruleBuilderClass = Class.forName("android.media.audiopolicy.AudioMixingRule\$Builder")
        val mixClass = Class.forName("android.media.audiopolicy.AudioMix")
        val mixBuilderClass = Class.forName("android.media.audiopolicy.AudioMix\$Builder")
        val policyClass = Class.forName("android.media.audiopolicy.AudioPolicy")
        val policyBuilderClass = Class.forName("android.media.audiopolicy.AudioPolicy\$Builder")

        val ruleMatch = ruleClass.getField("RULE_MATCH_ATTRIBUTE_CAPTURE_PRESET").getInt(null)
        val mixRoleInjector = ruleClass.getField("MIX_ROLE_INJECTOR").getInt(null)
        val routeLoopBack = mixClass.getField("ROUTE_FLAG_LOOP_BACK").getInt(null)

        val attrBuilder = AudioAttributes.Builder()
        try {
            AudioAttributes.Builder::class.java
                .getMethod("setCapturePreset", Int::class.javaPrimitiveType)
                .invoke(attrBuilder, preset)
        } catch (_: Exception) {
            // Some builds name it differently; try internal variant.
            AudioAttributes.Builder::class.java.methods
                .firstOrNull { it.name.contains("CapturePreset") && it.parameterTypes.size == 1 }
                ?.invoke(attrBuilder, preset)
        }
        val attributes = attrBuilder.build()

        val ruleBuilder = ruleBuilderClass.getDeclaredConstructor().newInstance()
        // Role FIRST (AOSP examples do this; adding a capture-preset rule
        // before setting the role can throw role/rule incompatibility).
        try {
            ruleBuilderClass.getMethod("setTargetMixRole", Int::class.javaPrimitiveType)
                .invoke(ruleBuilder, mixRoleInjector)
            println("INJECTOR preset=$preset role=INJECTOR set")
        } catch (e: Exception) {
            println("INJECTOR preset=$preset setTargetMixRole FAIL ${e.javaClass.simpleName}: ${e.cause?.message ?: e.message}")
        }
        System.out.flush()
        ruleBuilderClass.getMethod("addMixRule", Int::class.javaPrimitiveType, Any::class.java)
            .invoke(ruleBuilder, ruleMatch, attributes)
        val rule = ruleBuilderClass.getMethod("build").invoke(ruleBuilder)

        val format = AudioFormat.Builder()
            .setSampleRate(VirtualMicEngine.SAMPLE_RATE)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .build()
        val mixBuilder = mixBuilderClass.getDeclaredConstructor(ruleClass).newInstance(rule)
        mixBuilderClass.getMethod("setFormat", AudioFormat::class.java).invoke(mixBuilder, format)
        mixBuilderClass.getMethod("setRouteFlags", Int::class.javaPrimitiveType)
            .invoke(mixBuilder, routeLoopBack)
        val mix = mixBuilderClass.getMethod("build").invoke(mixBuilder)

        // AudioPolicy.Builder needs a real Context (null can NPE inside
        // build/register on Samsung). app_process has no app context, so
        // borrow the system context via ActivityThread.
        var sysCtx: Context? = null
        try {
            val atClass = Class.forName("android.app.ActivityThread")
            val at = atClass.getMethod("systemMain").invoke(null)
            sysCtx = atClass.getMethod("getSystemContext").invoke(at) as? Context
            println("INJECTOR systemContext=" + (sysCtx != null))
        } catch (e: Exception) {
            println("INJECTOR systemContext FAIL ${e.javaClass.simpleName}: ${e.cause?.message ?: e.message}")
        }
        System.out.flush()
        val policyBuilder = try {
            policyBuilderClass.getDeclaredConstructor(Context::class.java).newInstance(sysCtx)
        } catch (_: Exception) {
            policyBuilderClass.getDeclaredConstructor().newInstance()
        }
        policyBuilderClass.getMethod("addMix", mixClass).invoke(policyBuilder, mix)
        val policy = policyBuilderClass.getMethod("build").invoke(policyBuilder)

        val registerResult = try {
            AudioManager::class.java.getMethod("registerAudioPolicyStatic", policyClass)
                .invoke(null, policy) as? Int
        } catch (e: Exception) {
            println("INJECTOR preset=$preset register FAIL ${e.javaClass.simpleName}: ${e.cause?.message ?: e.message}")
            System.out.flush(); -99
        }
        println("INJECTOR preset=$preset registerAudioPolicyStatic=$registerResult")
        System.out.flush()
        if (registerResult != null && registerResult != 0) {
            println("INJECTOR preset=$preset registerAudioPolicyStatic=$registerResult")
            return null
        }
        val track = policyClass.getMethod("createAudioTrackSource", mixClass)
            .invoke(policy, mix) as? AudioTrack
        return track
    }
}
