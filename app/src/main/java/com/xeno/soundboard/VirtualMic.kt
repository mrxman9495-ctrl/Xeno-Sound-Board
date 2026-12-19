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

    /** Start root injector daemon + mixer. Returns honest status text. */
    fun start(ctx: Context): String {
        if (running) return "Virtual mic injector already running."
        if (Build.VERSION.SDK_INT < 33) {
            lastError = "Android 13+ required for AudioPolicy injector (this phone: API ${Build.VERSION.SDK_INT})"
            return lastError
        }
        val apk = ctx.applicationInfo.sourceDir
        su("pkill -f xeno_vmic 2>/dev/null; sleep 1; echo cleaned")
        val launch = su(
            "CLASSPATH=$apk nohup app_process /system/bin --nice-name=xeno_vmic " +
                "com.xeno.soundboard.InjectorMain $PORT " +
                "> /data/local/tmp/xeno_vmic.log 2>&1 & echo \$!"
        )
        // Wait for the daemon socket (policy registration can take a moment).
        var sock: Socket? = null
        var log = ""
        for (i in 0 until 24) {
            Thread.sleep(500)
            try {
                val s = Socket()
                s.connect(InetSocketAddress("127.0.0.1", PORT), 800)
                s.tcpNoDelay = true
                sock = s; break
            } catch (_: Exception) {}
            if (i == 10) log = su("cat /data/local/tmp/xeno_vmic.log 2>/dev/null").second
        }
        if (sock == null) {
            log = su("cat /data/local/tmp/xeno_vmic.log 2>/dev/null; echo ---; ps -A | grep -i xeno_vmic").second
            lastError = "Injector daemon did not start. Log:\n$log launch=${launch.second.trim()}"
            su("pkill -f xeno_vmic 2>/dev/null; echo killed")
            return lastError
        }
        socket = sock
        out = BufferedOutputStream(sock.getOutputStream(), 65536)
        running = true
        startMixer(ctx.applicationContext)
        val readyLog = su("cat /data/local/tmp/xeno_vmic.log 2>/dev/null").second.trim()
        return "Virtual mic injector: ON (open-source AudioPolicy injector route, " +
            "no snd-aloop needed). Your real voice + clips mix into the mic feed " +
            "for MIC / VOICE_COMMUNICATION recording apps. Test in Free Fire " +
            "voice chat to confirm teammates hear it.\n$readyLog"
    }

    fun stop() {
        running = false
        clipQueue.clear(); clipChunk = null; clipActive = false
        try { out?.close() } catch (_: Exception) {}
        try { socket?.close() } catch (_: Exception) {}
        out = null; socket = null
        mixThread = null
        Thread { su("pkill -f xeno_vmic 2>/dev/null; echo stopped") }.start()
    }

    private fun startMixer(ctx: Context) {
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
                        if (rec.state == AudioRecord.STATE_INITIALIZED) rec.startRecording()
                        else { rec.release(); rec = null }
                    }
                }
                // Capture/mix at 48 kHz, then convert each 10 ms frame to
                // 16 kHz mono because Android privileged injector AudioMix
                // rejects 48 kHz on some Samsung/Android builds.
                val frame = 480
                val micBuf = ShortArray(frame)
                val mixBuf = ShortArray(frame)
                val bytes16k = ByteArray(160 * 2)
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
                    // Average each group of 3 samples (48k -> 16k) to reduce
                    // aliasing compared with simply dropping two samples.
                    val bb = ByteBuffer.wrap(bytes16k).order(ByteOrder.LITTLE_ENDIAN)
                    for (i in 0 until 160) {
                        val sum = mixBuf[i * 3].toInt() +
                            mixBuf[i * 3 + 1].toInt() +
                            mixBuf[i * 3 + 2].toInt()
                        bb.putShort((sum / 3).coerceIn(-32768, 32767).toShort())
                    }
                    try {
                        out?.write(bytes16k); out?.flush()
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
                    val input = client.getInputStream()
                    // App sends fixed 10 ms PCM frames: 16 kHz, mono, 16-bit = 320 bytes.
                    // TCP reads are arbitrary-sized; never write a partial PCM frame to AudioTrack.
                    val frame = ByteArray(320)
                    while (true) {
                        var offset = 0
                        while (offset < frame.size) {
                            val n = input.read(frame, offset, frame.size - offset)
                            if (n < 0) break
                            offset += n
                        }
                        if (offset == 0) break
                        if (offset != frame.size) {
                            println("INJECTOR partial PCM frame: " + offset + "/" + frame.size + "; dropping truncated tail")
                            System.out.flush()
                            break
                        }
                        for (t in tracks) {
                            var written = 0
                            while (written < frame.size) {
                                val n = try {
                                    t.write(frame, written, frame.size - written, AudioTrack.WRITE_BLOCKING)
                                } catch (e: Exception) {
                                    println("INJECTOR AudioTrack write failed: " + e.javaClass.simpleName + ": " + e.message)
                                    System.out.flush()
                                    -1
                                }
                                if (n <= 0) {
                                    println("INJECTOR AudioTrack write returned " + n + "; stopping this frame")
                                    System.out.flush()
                                    break
                                }
                                written += n
                            }
                        }
                    }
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
        ruleBuilderClass.getMethod("addMixRule", Int::class.javaPrimitiveType, Any::class.java)
            .invoke(ruleBuilder, ruleMatch, attributes)
        try {
            ruleBuilderClass.getMethod("setTargetMixRole", Int::class.javaPrimitiveType)
                .invoke(ruleBuilder, mixRoleInjector)
        } catch (_: Exception) {
            ruleBuilderClass.methods.firstOrNull {
                it.name == "setTargetMixType" && it.parameterTypes.size == 1
            }?.invoke(ruleBuilder, mixRoleInjector)
        }
        val rule = ruleBuilderClass.getMethod("build").invoke(ruleBuilder)

        val format = AudioFormat.Builder()
            .setSampleRate(16000)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .build()
        val mixBuilder = mixBuilderClass.getDeclaredConstructor(ruleClass).newInstance(rule)
        mixBuilderClass.getMethod("setFormat", AudioFormat::class.java).invoke(mixBuilder, format)
        mixBuilderClass.getMethod("setRouteFlags", Int::class.javaPrimitiveType)
            .invoke(mixBuilder, routeLoopBack)
        val mix = mixBuilderClass.getMethod("build").invoke(mixBuilder)

        val policyBuilder = try {
            policyBuilderClass.getDeclaredConstructor(Context::class.java).newInstance(null)
        } catch (_: Exception) {
            policyBuilderClass.getDeclaredConstructor().newInstance()
        }
        policyBuilderClass.getMethod("addMix", mixClass).invoke(policyBuilder, mix)
        val policy = policyBuilderClass.getMethod("build").invoke(policyBuilder)

        val registerResult = try {
            AudioManager::class.java.getMethod("registerAudioPolicyStatic", policyClass)
                .invoke(null, policy) as? Int
        } catch (_: Exception) { null }
        if (registerResult != null && registerResult != 0) {
            println("INJECTOR preset=$preset registerAudioPolicyStatic=$registerResult")
            return null
        }
        val track = policyClass.getMethod("createAudioTrackSource", mixClass)
            .invoke(policy, mix) as? AudioTrack
        return track
    }
}
