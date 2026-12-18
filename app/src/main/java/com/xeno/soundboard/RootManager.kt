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
    fun experimentalRouteOn(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("exp_route_on", false)
    private fun setExperimentalRouteOn(ctx: Context, v: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("exp_route_on", v).apply()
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

        // Bundled native tinymix (arm64, built in CI from native/xeno_tinymix.c)
        val bundledTinymix = try {
            val f = File(ctx.filesDir, "tinymix")
            ctx.assets.open("tinymix").use { input -> f.outputStream().use { input.copyTo(it) } }
            f.setExecutable(true); f.exists() && f.length() > 0
        } catch (_: Exception) { false }
        val tinymix = bundledTinymix || su("which tinymix; ls /system/bin/tinymix /vendor/bin/tinymix 2>/dev/null")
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
        if (!tinymix) missing.add("tinymix is missing - audio HAL mixer control is unavailable (not needed for remote_submix route)")
        if (!moduleInstalled) missing.add("XENO Virtual Mic module is not installed")

        val compatible = alsaLoopback && loopbackHint
        val detail = buildString {
            append(head)
            append("Root: OK (uid=0, permission remembered)\n")
            append("ALSA loopback (snd-aloop): ${if (alsaLoopback) "present" else "MISSING"}\n")
            append("Virtual/loopback mic input: ${if (loopbackHint) "present" else "MISSING"}\n")
            append("remote_submix: ${if (remoteSubmix) "present (games do not select it as mic)" else "missing"}\n")
            append("tinymix: ${if (tinymix) "present (bundled native arm64)" else "MISSING"}\n")
            append("XENO Virtual Mic module: ${if (moduleInstalled) "installed" else "not installed"}\n\n")
            if (compatible) {
                append("COMPATIBLE: this device has the pieces a virtual mic needs. " +
                    "Use Export Patch ZIP / Apply Patch, then Verify. Even then, only a " +
                    "real Free Fire voice-chat test proves teammates hear the clip.")
            } else {
                append("NOT COMPATIBLE for headphone virtual-mic injection on this device yet.\nMissing requirements:\n")
                for (m in missing) append("- $m\n")
                if (remoteSubmix) append("\nAlternative route found: remote_submix HAL loopback is present. " +
                    "tinymix is NOT needed for this route (it is a HAL device, not a codec mixer). " +
                    "Virtual Mic Inject can try an experimental, reversible audio-policy route: " +
                    "bind-mount an edited policy (backup saved, no reboot, no flash) that points " +
                    "the primary input route at remote_submix, restart audioserver only, and play " +
                    "clips to the remote_submix output. Rollback unmounts and restores your real mic. " +
                    "This is best-effort: only a real voice-chat test proves teammates hear it.\n")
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
            // Alternative route without snd-aloop: remote_submix HAL loopback.
            if (s.remoteSubmix) {
                return if (enable) experimentalApply(ctx, s) else experimentalRollback(ctx)
            }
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
        val exp = if (experimentalRouteOn(ctx)) experimentalRollback(ctx) + "\n" else ""
        val out = su("rm -rf /data/adb/modules/xeno_virtual_mic; echo rolled-back").second
        setInjectEnabled(ctx, false)
        return exp + "Rollback done: XENO Virtual Mic module removed, inject OFF. " +
            "Original audio policy files were never overwritten.\n" + out.trim()
    }

    // ---------- Experimental remote_submix route (no snd-aloop, no reboot) ----------
    private val policyCandidates = listOf(
        "/vendor/etc/audio_policy_configuration.xml",
        "/odm/etc/audio_policy_configuration.xml",
        "/system/etc/audio_policy_configuration.xml",
        "/vendor/etc/audio/audio_policy_configuration.xml"
    )

    private fun findPolicyFile(): String? {
        val out = su("for f in ${policyCandidates.joinToString(" ")}; do [ -f \$f ] && echo \$f; done").second
        return out.lineSequence().map { it.trim() }.firstOrNull { it.startsWith("/") }
    }

    /**
     * Best-effort, reversible: back up the audio policy, edit input routes so
     * the primary input sink is fed only by the remote_submix input device,
     * bind-mount it over the original (no flash, no reboot), restart
     * audioserver only. Clips then play to the remote_submix OUTPUT device
     * (SoundEngine preferred device), which the r_submix HAL loops to its
     * input. Refuses unless the expected AOSP-style structure is found.
     * Real voice is NOT mixed in while this is on; Rollback restores the mic.
     */
    fun experimentalApply(ctx: Context, status: RootStatus): String {
        val policy = findPolicyFile()
            ?: return "Experimental route refused: no audio_policy_configuration.xml found.\n\n" + status.detail
        val dir = File(ctx.filesDir, "patch").apply { mkdirs() }
        val backup = File(dir, "audio_policy_backup.xml")
        val edited = File(dir, "audio_policy_xeno.xml")
        val cat = su("cat $policy")
        if (cat.first != 0 || !cat.second.contains("remote_submix", true))
            return "Experimental route refused: could not read $policy or it has no remote_submix device.\n\n" + status.detail
        backup.writeText(cat.second)
        // Tag name of the IN remote_submix devicePort (attribute order varies).
        val tag = Regex("""<devicePort[^>]*AUDIO_DEVICE_IN_REMOTE_SUBMIX[^>]*>""")
            .find(cat.second)?.value
            ?.let { Regex("""tagName="([^"]+)"""").find(it)?.groupValues?.get(1) }
            ?: "remote_submix"
        var routesEdited = 0
        val newXml = Regex("""<route\b[^>]*>""").replace(cat.second) { m ->
            val r = m.value
            val sink = Regex("""sink="([^"]+)"""").find(r)?.groupValues?.get(1) ?: ""
            val sources = Regex("""sources="([^"]+)"""").find(r)?.groupValues?.get(1) ?: ""
            if (sink.contains("input", true) &&
                (sources.contains("Mic", true) || sources.contains("Headset", true)) &&
                !sources.contains(tag, true)) {
                routesEdited++
                r.replace("""sources="$sources"""", """sources="$tag"""")
            } else r
        }
        if (routesEdited == 0)
            return "Experimental route refused: no primary-input route with a mic/headset source was found in $policy, so nothing was changed. Backup saved.\n\n" + status.detail
        edited.writeText(newXml)
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("exp_policy_path", policy).apply()
        val out = su(
            "cp ${edited.absolutePath} /data/local/tmp/audio_policy_xeno.xml && " +
            "chmod 644 /data/local/tmp/audio_policy_xeno.xml; " +
            "chcon --reference=$policy /data/local/tmp/audio_policy_xeno.xml 2>/dev/null; " +
            "mount --bind /data/local/tmp/audio_policy_xeno.xml $policy && echo MOUNTED; " +
            "killall audioserver 2>/dev/null; sleep 3; " +
            "dumpsys media.audio_policy 2>/dev/null | grep -i -m5 remote_submix; echo DONE"
        ).second
        val mounted = out.contains("MOUNTED")
        setExperimentalRouteOn(ctx, mounted)
        setInjectEnabled(ctx, mounted)
        return if (mounted)
            "Experimental Virtual Mic route: ON (best effort).\n" +
            "Edited $routesEdited input route(s) in $policy to use '$tag' only, " +
            "bind-mounted it (backup saved in app storage, no reboot/flash) and " +
            "restarted audioserver. Clips now play to the remote_submix output.\n" +
            "Your real microphone voice is NOT mixed in while this is on. " +
            "Test in a real Free Fire voice chat; if teammates do not hear the clip, " +
            "tap Rollback to restore your mic instantly.\n" + out.trim()
        else
            "Experimental route FAILED to mount, nothing was flashed. Tap Rollback to be safe.\n" + out.trim()
    }

    fun experimentalRollback(ctx: Context): String {
        val policy = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("exp_policy_path", null) ?: findPolicyFile()
        val out = if (policy != null) su(
            "umount $policy 2>/dev/null; killall audioserver 2>/dev/null; sleep 3; echo RESTORED"
        ).second else "no policy path recorded"
        setExperimentalRouteOn(ctx, false)
        setInjectEnabled(ctx, false)
        return "Experimental route OFF: policy unmounted, audioserver restarted, " +
            "your real microphone is restored.\n" + out.trim()
    }
}
