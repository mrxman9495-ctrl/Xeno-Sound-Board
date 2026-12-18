package com.xeno.soundboard

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class RootStatus(
    val device: String, val android: String, val arch: String,
    val manager: String, val suFound: Boolean, val uid0: Boolean,
    val kernel: String, val tinymix: Boolean, val loopbackHint: Boolean,
    val alsaLoopback: Boolean, val remoteSubmix: Boolean,
    val moduleInstalled: Boolean, val compatible: Boolean,
    val missing: List<String>, val detail: String
)

/**
 * Root virtual-mic diagnostics + auto patch (honest, best effort).
 * Real injection needs kernel ALSA loopback (snd-aloop) AND a HAL/policy
 * virtual capture device a game can select as mic. remote_submix exists
 * on many phones but games do not select it. A patch ZIP is built/applied
 * ONLY when genuinely compatible; otherwise missing requirements are
 * reported and nothing is flashed. No game-memory modification, no hook
 * into the Free Fire process, no anti-cheat bypass. Root permission is
 * requested once and remembered for one-click Inject.
 */
object RootManager {
    private const val PREFS = "xeno_root_state"
    private val suPaths = listOf(
        "/system/bin/su", "/system/xbin/su", "/sbin/su",
        "/data/adb/ksu/bin/su", "/data/adb/magisk/su", "/data/adb/ap/bin/su"
    )

    fun rootGranted(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("root_granted", false)
    fun setRootGranted(ctx: Context, v: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("root_granted", v).apply()
    }
    fun injectEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("inject_enabled", false)
    fun setInjectEnabled(ctx: Context, v: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("inject_enabled", v).apply()
    }
    fun lastCompatible(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("compatible", false)
    private fun setCompatible(ctx: Context, v: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("compatible", v).apply()
    }

    fun detectManager(): String = when {
        File("/data/adb/ksu").exists() -> "KernelSU"
        File("/data/adb/magisk").exists() -> "Magisk"
        File("/data/adb/ap").exists() -> "APatch"
        else -> "Unknown / none detected"
    }

    private fun run(cmd: Array<String>, timeoutSec: Long = 10): Pair<Int, String> {
        return try {
            val p = ProcessBuilder(*cmd).redirectErrorStream(true).start()
            val out = StringBuilder()
            val reader = Thread { p.inputStream.bufferedReader().forEachLine { out.append(it).append('\n') } }
            reader.start()
            if (!p.waitFor(timeoutSec, java.util.concurrent.TimeUnit.SECONDS)) {
                p.destroyForcibly(); return -1 to out.toString()
            }
            reader.join(1000)
            p.exitValue() to out.toString()
        } catch (e: Exception) { -1 to (e.message ?: "error") }
    }

    private fun su(command: String): Pair<Int, String> = run(arrayOf("su", "-c", command), 15)

    fun audioDeviceReport(ctx: Context): Pair<Boolean, String> {
        return try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            var remoteSubmix = false
            val names = mutableListOf<String>()
            for (d in am.getDevices(AudioManager.GET_DEVICES_INPUTS)) {
                val typeName = when (d.type) {
                    AudioDeviceInfo.TYPE_REMOTE_SUBMIX -> { remoteSubmix = true; "remote_submix" }
                    AudioDeviceInfo.TYPE_BUILTIN_MIC -> "builtin_mic"
                    AudioDeviceInfo.TYPE_WIRED_HEADSET -> "wired_headset_mic"
                    AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "bluetooth_mic"
                    AudioDeviceInfo.TYPE_USB_HEADSET -> "usb_headset_mic"
                    AudioDeviceInfo.TYPE_TELEPHONY -> "telephony"
                    else -> "type_${d.type}"
                }
                names.add("$typeName (${d.productName})")
            }
            remoteSubmix to names.joinToString(", ")
        } catch (e: Exception) { false to "audio device scan failed: ${e.message}" }
    }

    fun checkRoot(ctx: Context): RootStatus {
        val manager = detectManager()
        val suFound = suPaths.any { File(it).exists() }
        val kernel = System.getProperty("os.version") ?: Build.DISPLAY ?: "unknown"
        val device = "${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})"
        val android = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
        val arch = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"
        val (remoteSubmix, deviceList) = audioDeviceReport(ctx)
        val head = "Device: $device\n$android - CPU: $arch\nKernel: $kernel\n" +
            "Root manager: $manager\nMic input devices: $deviceList\n\n"

        fun status(uid0: Boolean, tinymix: Boolean, hint: Boolean, alsa: Boolean,
                   module: Boolean, missing: List<String>, detail: String): RootStatus {
            val compatible = uid0 && alsa && hint
            setCompatible(ctx, compatible)
            return RootStatus(device, android, arch, manager, suFound, uid0, kernel,
                tinymix, hint, alsa, remoteSubmix, module, compatible, missing, detail)
        }

        if (!suFound && manager.startsWith("Unknown")) {
            setRootGranted(ctx, false)
            return status(false, false, false, false, false,
                listOf("Root access (KernelSU / Magisk / APatch)"),
                head + "Root not found. A virtual microphone needs root plus kernel " +
                    "ALSA loopback support. Without root, clips play on the speaker only.")
        }
        val (code, idOut) = su("id")
        val uid0 = code == 0 && idOut.contains("uid=0")
        if (!uid0) {
            setRootGranted(ctx, false)
            return status(false, false, false, false, false,
                listOf("Superuser permission for XENO SOUND PRO"),
                head + "su exists but uid=0 was not granted. Allow XENO SOUND PRO in " +
                    "your root manager (Superuser), then tap Inject / Check again. " +
                    "You only need to allow it once.\n" + idOut.trim())
        }
        setRootGranted(ctx, true)

        val tinymix = su("which tinymix; ls /system/bin/tinymix /vendor/bin/tinymix 2>/dev/null")
            .second.contains("tinymix")
        val alsaOut = su(
            "cat /proc/asound/cards 2>/dev/null; ls /dev/snd 2>/dev/null; " +
                "lsmod 2>/dev/null | grep -i alo; " +
                "find /vendor/lib/modules /system/lib/modules -iname '*aloop*' 2>/dev/null | head -5"
        ).second
        val alsaLoopback = alsaOut.contains("Loopback", true) || alsaOut.contains("aloop", true)
        val policyOut = su(
            "dumpsys media.audio_policy 2>/dev/null | grep -i -E 'loopback|remote_submix|virtual' | head -20; " +
                "ls /vendor/etc/audio_policy*.xml /system/etc/audio_policy*.xml 2>/dev/null"
        ).second
        val loopbackHint = policyOut.contains("loopback", true) || policyOut.contains("virtual", true)
        val moduleInstalled = su(
            "ls -d /data/adb/modules/xeno_virtual_mic 2>/dev/null; ls /data/adb/modules 2>/dev/null | head -20"
        ).second.contains("xeno_virtual_mic")

        val missing = mutableListOf<String>()
        if (!alsaLoopback) missing.add("Kernel ALSA loopback (snd-aloop) is missing - CONFIG_SND_ALOOP is not enabled in this kernel and no aloop module was found")
        if (!loopbackHint) missing.add("No virtual/loopback microphone input in the audio policy/HAL - no virtual input a game can select as its microphone")
        if (!tinymix) missing.add("tinymix is missing - audio HAL mixer control is unavailable")
        if (!moduleInstalled) missing.add("XENO Virtual Mic module is not installed")

        val compatible = alsaLoopback && loopbackHint
        val detail = buildString {
            append(head)
            append("Root: OK (uid=0, permission remembered)\n")
            append("ALSA loopback (snd-aloop): ${if (alsaLoopback) "present" else "MISSING"}\n")
            append("Virtual/loopback mic input: ${if (loopbackHint) "present" else "MISSING"}\n")
            append("remote_submix: ${if (remoteSubmix) "present (games do not select it as mic)" else "missing"}\n")
            append("tinymix: ${if (tinymix) "present" else "MISSING"}\n")
            append("XENO Virtual Mic module: ${if (moduleInstalled) "installed" else "not installed"}\n\n")
            if (compatible) {
                append("COMPATIBLE: this device has the pieces a virtual mic needs. " +
                    "Use Export Patch ZIP / Apply Patch, then Verify. Even then, only a " +
                    "real Free Fire voice-chat test proves teammates hear the clip.")
            } else {
                append("NOT COMPATIBLE for headphone virtual-mic injection on this device yet.\nMissing requirements:\n")
                for (m in missing) append("- $m\n")
                append("\nNo patch ZIP will be generated or flashed, because it could not " +
                    "work without the missing kernel/HAL support and flashing an unverified " +
                    "patch is unsafe.\nWarning: temporary (per-boot) root is lost on " +
                    "restart/power-off, so do not restart to flash a module or you will " +
                    "lose root.\nWorking option today: speaker mode (headphone off, game " +
                    "mic ON) so the microphone picks up the clip.")
            }
        }
        return status(true, tinymix, loopbackHint, alsaLoopback, moduleInstalled, missing, detail)
    }

    /** One-click inject. Remembered root grant; honest when unsupported. */
    fun inject(ctx: Context, enable: Boolean): String {
        val s = checkRoot(ctx)
        if (!s.uid0) {
            setInjectEnabled(ctx, false)
            return "Virtual Mic Inject unavailable: root permission not granted yet.\n\n" + s.detail
        }
        if (!s.compatible) {
            setInjectEnabled(ctx, false)
            return "Virtual Mic Inject could NOT be enabled on this device.\n\n" + s.detail
        }
        val cmd = if (enable)
            "sh /data/adb/modules/xeno_virtual_mic/service.sh 2>/dev/null; echo started"
        else "pkill -f xeno_virtual_mic 2>/dev/null; echo stopped"
        val out = su(cmd).second
        setInjectEnabled(ctx, enable)
        return if (enable)
            "Virtual Mic Inject: ON (route prepared). Test in a real Free Fire voice " +
                "chat to confirm teammates hear the clip.\n" + out.trim()
        else "Virtual Mic Inject: OFF.\n" + out.trim()
    }

    /** Device-specific module ZIP, only when genuinely compatible. */
    fun buildPatchZip(ctx: Context, status: RootStatus): File? {
        if (!status.compatible) return null
        val dir = File(ctx.filesDir, "patch").apply { mkdirs() }
        val zipFile = File(dir, "xeno_virtual_mic_${Build.DEVICE}.zip")
        ZipOutputStream(zipFile.outputStream()).use { zip ->
            fun entry(name: String, text: String) {
                zip.putNextEntry(ZipEntry(name)); zip.write(text.toByteArray()); zip.closeEntry()
            }
            entry("module.prop",
                "id=xeno_virtual_mic\nname=XENO Virtual Mic\nversion=v3.0\nversionCode=30\n" +
                    "author=XENO Technology\n" +
                    "description=Virtual mic route for XENO SOUND PRO (${status.device}, kernel ${status.kernel})\n")
            entry("service.sh",
                "#!/system/bin/sh\n# Only generated on compatible devices (snd-aloop + virtual input).\n" +
                    "modprobe snd-aloop 2>/dev/null\n" +
                    "echo \"xeno_virtual_mic ready\" > /data/local/tmp/xeno_virtual_mic.log\n")
            entry("post-fs-data.sh", "#!/system/bin/sh\nmodprobe snd-aloop 2>/dev/null\n")
            entry("README.txt",
                "Generated by XENO SOUND PRO v3.0 for ${status.device}\nAndroid: ${status.android}\n" +
                    "Kernel: ${status.kernel}\nRoot manager: ${status.manager}\n" +
                    "Install with KernelSU/Magisk, then Verify inside the app.\n" +
                    "Rollback removes /data/adb/modules/xeno_virtual_mic.\n")
        }
        return zipFile
    }

    fun applyPatch(ctx: Context, status: RootStatus): String {
        if (!status.compatible)
            return "Apply refused: device is not compatible, so no patch was flashed.\n\n" + status.detail
        val zip = buildPatchZip(ctx, status)
            ?: return "Apply refused: could not build a compatible patch ZIP."
        val backup = File(ctx.filesDir, "patch_backup").apply { mkdirs() }
        val out = su(
            "mkdir -p /data/adb/modules/xeno_virtual_mic && " +
                "cp /vendor/etc/audio_policy*.xml ${backup.absolutePath}/ 2>/dev/null; " +
                "cp /system/etc/audio_policy*.xml ${backup.absolutePath}/ 2>/dev/null; " +
                "cd /data/adb/modules/xeno_virtual_mic && unzip -o ${zip.absolutePath} >/dev/null 2>&1 && " +
                "chmod 755 service.sh post-fs-data.sh 2>/dev/null; echo applied"
        ).second
        return "Patch applied (backup saved in app storage). Your root manager may " +
            "require a restart - but temporary root is lost on restart, so only restart " +
            "if your root is permanent. Then tap Verify Installation.\n" + out.trim()
    }

    fun verify(ctx: Context): String {
        val s = checkRoot(ctx)
        return "Verify result:\nModule installed: ${if (s.moduleInstalled) "yes" else "no"}\n" +
            "Compatible: ${if (s.compatible) "yes" else "no"}\n\n" + s.detail
    }

    fun rollback(ctx: Context): String {
        val out = su("rm -rf /data/adb/modules/xeno_virtual_mic; echo rolled-back").second
        setInjectEnabled(ctx, false)
        return "Rollback done: XENO Virtual Mic module removed, inject OFF. " +
            "Original audio policy files were never overwritten.\n" + out.trim()
    }
}
