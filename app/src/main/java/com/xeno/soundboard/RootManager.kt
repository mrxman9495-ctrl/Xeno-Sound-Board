package com.xeno.soundboard

import android.os.Build
import java.io.File

data class RootStatus(
    val manager: String,
    val suFound: Boolean,
    val uid0: Boolean,
    val kernel: String,
    val tinymix: Boolean,
    val loopbackHint: Boolean,
    val detail: String
)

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

    /** Asks for root (system prompt may appear) and checks uid=0. */
    fun checkRoot(): RootStatus {
        val manager = detectManager()
        val suFound = suPaths.any { File(it).exists() }
        val kernel = System.getProperty("os.version") ?: Build.DISPLAY ?: "unknown"

        if (!suFound && manager.startsWith("Unknown")) {
            return RootStatus(manager, false, false, kernel, false, false,
                "Root পাওয়া যায় নাই। KernelSU/Magisk/APatch কোনোটাই detect হয় নাই।")
        }

        val (code, idOut) = run(arrayOf("su", "-c", "id"))
        val uid0 = code == 0 && idOut.contains("uid=0")

        if (!uid0) {
            return RootStatus(manager, suFound, false, kernel, false, false,
                "su আছে কিন্তু uid=0 পাওয়া যায় নাই। Root manager-এ XENO Sound Board-কে Superuser Allow দাও।\n$idOut".trim())
        }

        // Documented, read-only checks only. No kernel module, no exploit, no HAL patch.
        val (_, tinymixOut) = run(arrayOf("su", "-c", "which tinymix; ls /system/bin/tinymix /vendor/bin/tinymix 2>/dev/null"))
        val tinymix = tinymixOut.contains("tinymix")

        val (_, audioOut) = run(
            arrayOf("su", "-c", "dumpsys audio 2>/dev/null | grep -i -E 'loopback|remote_submix|virtual' | head -20")
        )
        val loopbackHint = audioOut.isNotBlank()

        val detail = buildString {
            append("Root OK: uid=0, manager=$manager\n")
            append("Kernel: $kernel\n")
            append("tinymix (audio HAL tool): ${if (tinymix) "আছে" else "নাই"}\n")
            append("Loopback/virtual audio hint: ${if (loopbackHint) "কিছু পাওয়া গেছে" else "পাওয়া যায় নাই"}\n\n")
            if (!tinymix || !loopbackHint) {
                append(
                    "সৎ status: এই phone-এর audio HAL-এ documented virtual-mic routing পাওয়া যায় নাই। " +
                    "তাই sound সরাসরি game-এর mic-এ ঢুকানো যাবে না — speaker দিয়ে বাজবে, " +
                    "teammate-রা mic দিয়ে শুনতে পাবে। Kernel module/exploit install করা হবে না।"
                )
            } else {
                append(
                    "Audio HAL tool আছে, কিন্তু virtual-mic routing device অনুযায়ী আলাদা। " +
                    "নিশ্চিত না হয়ে routing চালু করা হবে না — speaker playback-ই safe উপায়।"
                )
            }
        }
        return RootStatus(manager, suFound, true, kernel, tinymix, loopbackHint, detail)
    }
}
