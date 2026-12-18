package com.xeno.soundboard

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import java.io.File

data class RootStatus(
    val manager: String,
    val suFound: Boolean,
    val uid0: Boolean,
    val kernel: String,
    val tinymix: Boolean,
    val loopbackHint: Boolean,
    val alsaLoopback: Boolean,
    val remoteSubmix: Boolean,
    val moduleInstalled: Boolean,
    val detail: String
)

/**
 * Root virtual-microphone investigation (best effort, honest status).
 *
 * Headphone use means speaker playback will NOT reach teammates, so the
 * only real route is virtual-mic injection. On Android that needs one of:
 *  1. Kernel ALSA loopback (CONFIG_SND_ALOOP / snd-aloop module) PLUS an
 *     audio HAL/policy that exposes the loopback capture as a mic input.
 *  2. A device-specific audio policy / HAL modification (Magisk/KernelSU
 *     module) that adds a virtual input device.
 *  3. remote_submix (screen-capture audio), which games do not select
 *     as their microphone input.
 *
 * This class only DETECTS what the device supports and reports exactly
 * what is missing. It never fakes success, never modifies game memory
 * and never bypasses anti-cheat.
 */
object RootManager {

    private val suPaths = listOf(
        "/system/bin/su", "/system/xbin/su", "/sbin/su",
        "/data/adb/ksu/bin/su", "/data/adb/magisk/su", "/data/adb/ap/bin/su"
    )

    fun detectManager(): String = when {
        File("/data/adb/ksu").exists() -> "KernelSU"
        File("/data/adb/magisk").exists() -> "Magisk"
        File("/data/adb/ap").exists() -> "APatch"
        else -> "Unknown / none detected"
    }

    private fun run(cmd: Array<String>, timeoutSec: Long = 8): Pair<Int, String> {
        return try {
            val p = ProcessBuilder(*cmd).redirectErrorStream(true).start()
            val out = StringBuilder()
            val reader = Thread {
                p.inputStream.bufferedReader().forEachLine { out.append(it).append('\n') }
            }
            reader.start()
            val done = p.waitFor(timeoutSec, java.util.concurrent.TimeUnit.SECONDS)
            if (!done) {
                p.destroyForcibly()
                return -1 to out.toString()
            }
            reader.join(1000)
            p.exitValue() to out.toString()
        } catch (e: Exception) {
            -1 to (e.message ?: "error")
        }
    }

    /** Non-root audio device scan: remote_submix / loopback input devices. */
    fun audioDeviceReport(ctx: Context): Pair<Boolean, String> {
        return try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val devices = am.getDevices(AudioManager.GET_DEVICES_INPUTS)
            var remoteSubmix = false
            val names = mutableListOf<String>()
            for (d in devices) {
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
        } catch (e: Exception) {
            false to "audio device scan failed: ${e.message}"
        }
    }

    fun checkRoot(ctx: Context): RootStatus {
        val manager = detectManager()
        val suFound = suPaths.any { File(it).exists() }
        val kernel = System.getProperty("os.version") ?: Build.DISPLAY ?: "unknown"
        val (remoteSubmix, deviceList) = audioDeviceReport(ctx)

        if (!suFound && manager.startsWith("Unknown")) {
            return RootStatus(
                manager, false, false, kernel, false, false, false, remoteSubmix, false,
                "Root পাওয়া যায় নাই। KernelSU/Magisk/APatch কোনোটাই detect হয় নাই।\n" +
                    "Headphone দিয়ে teammate-কে sound পাঠাতে virtual mic লাগবে, " +
                    "আর virtual mic-এর জন্য root দরকার।\n" +
                    "Mic input devices: $deviceList"
            )
        }

        val (code, idOut) = run(arrayOf("su", "-c", "id"))
        val uid0 = code == 0 && idOut.contains("uid=0")
        if (!uid0) {
            return RootStatus(
                manager, suFound, false, kernel, false, false, false, remoteSubmix, false,
                "su আছে কিন্তু uid=0 পাওয়া যায় নাই। Root manager-এ XENO SOUND PRO-কে " +
                    "Superuser Allow দাও, তারপর আবার check করো।\n$idOut".trim()
            )
        }

        // Read-only capability probes. No kernel module install, no HAL patch.
        val (_, tinymixOut) = run(
            arrayOf("su", "-c", "which tinymix; ls /system/bin/tinymix /vendor/bin/tinymix 2>/dev/null")
        )
        val tinymix = tinymixOut.contains("tinymix")

        val (_, alsaOut) = run(
            arrayOf(
                "su", "-c",
                "cat /proc/asound/cards 2>/dev/null; ls /dev/snd 2>/dev/null; " +
                    "lsmod 2>/dev/null | grep -i alo; " +
                    "find /vendor/lib/modules /system/lib/modules -iname '*aloop*' 2>/dev/null | head -5"
            )
        )
        val alsaLoopback = alsaOut.contains("Loopback", ignoreCase = true) ||
            alsaOut.contains("aloop", ignoreCase = true)

        val (_, policyOut) = run(
            arrayOf(
                "su", "-c",
                "dumpsys media.audio_policy 2>/dev/null | grep -i -E 'loopback|remote_submix|virtual' | head -20; " +
                    "ls /vendor/etc/audio_policy*.xml /system/etc/audio_policy*.xml 2>/dev/null"
            )
        )
        val loopbackHint = policyOut.contains("loopback", ignoreCase = true) ||
            policyOut.contains("virtual", ignoreCase = true)

        val (_, moduleOut) = run(
            arrayOf(
                "su", "-c",
                "ls -d /data/adb/modules/xeno_virtual_mic 2>/dev/null; " +
                    "ls /data/adb/modules 2>/dev/null | head -20"
            )
        )
        val moduleInstalled = moduleOut.contains("xeno_virtual_mic")

        val missing = mutableListOf<String>()
        if (!alsaLoopback) missing.add("Kernel ALSA loopback (snd-aloop) নাই — kernel-এ CONFIG_SND_ALOOP চালু নাই বা module নাই")
        if (!loopbackHint) missing.add("Audio policy/HAL-এ virtual mic input device নাই — game mic হিসেবে select করার মতো virtual input পাওয়া যায় নাই")
        if (!tinymix) missing.add("tinymix নাই — audio HAL mixer control করা যাবে না")
        if (!moduleInstalled) missing.add("XENO Virtual Mic module install করা নাই (নিচের button দিয়ে zip বের করে KernelSU/Magisk-এ flash করতে হবে)")

        val detail = buildString {
            append("Root OK: uid=0, manager=$manager\n")
            append("Kernel: $kernel\n")
            append("ALSA loopback (snd-aloop): ${if (alsaLoopback) "আছে" else "নাই"}\n")
            append("Audio policy virtual/loopback input: ${if (loopbackHint) "hint পাওয়া গেছে" else "নাই"}\n")
            append("remote_submix input: ${if (remoteSubmix) "আছে (কিন্তু game এটা mic হিসেবে নেয় না)" else "নাই"}\n")
            append("tinymix: ${if (tinymix) "আছে" else "নাই"}\n")
            append("XENO Virtual Mic module: ${if (moduleInstalled) "install করা" else "install করা নাই"}\n")
            append("Mic input devices: $deviceList\n\n")
            if (missing.isEmpty()) {
                append(
                    "সব capability hint পাওয়া গেছে। তবু নিশ্চিত বলা যাবে না teammate শুনবে কিনা — " +
                        "Free Fire voice chat-এ নিজে test করে দেখতে হবে। Test-এ না শুনলে " +
                        "device-এর audio HAL routing আলাদা, speaker/headphone ছাড়া উপায় নাই।"
                )
            } else {
                append("যা যা missing (ঠিক এই কারণে headphone দিয়ে teammate-এর কাছে sound যাবে না):\n")
                for (m in missing) append("• $m\n")
                append(
                    "\nSetup steps:\n" +
                        "১. নিচের button দিয়ে XENO Virtual Mic module zip বের করো\n" +
                        "২. KernelSU/Magisk app-এ module flash করে restart দাও\n" +
                        "৩. Restart-এর পর আবার এই check চালাও\n" +
                        "৪. ALSA loopback তখনো না থাকলে এই kernel-এ virtual mic সম্ভব না — " +
                        "তখন speaker mode-ই একমাত্র উপায় (headphone খুলে mic ON)\n" +
                        "সতর্কতা: temporary root restart-এ চলে যায়; module flash-এর আগে backup রাখো।"
                )
            }
        }
        return RootStatus(
            manager, suFound, true, kernel, tinymix, loopbackHint,
            alsaLoopback, remoteSubmix, moduleInstalled, detail
        )
    }
}
