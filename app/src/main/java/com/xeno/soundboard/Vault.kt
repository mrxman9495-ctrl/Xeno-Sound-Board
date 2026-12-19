package com.xeno.soundboard

import android.content.Context
import android.util.Base64
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * v4.7 PIN vault. The user's PIN itself is never stored anywhere:
 * only a salted PBKDF2 hash (below) is kept in code, and the AES-256
 * key is derived from the PIN the user types at unlock time.
 * Clips, thumbnails, the pad library and settings are stored
 * AES-GCM encrypted at rest (.xenc files / xenc1: pref values);
 * plaintext exists only briefly in cache while a clip plays.
 * Honest limit: a root user who can read app memory / the unlocked
 * process, or brute-force a short PIN offline against the hash,
 * can still get in. This stops casual access and file copying.
 */
object Vault {
    // Salted PBKDF2-HMAC-SHA256 hash of the owner's PIN (210k rounds).
    private const val SALT_B64 = "ErmaSRj/IunUfgycSIEi8Q=="
    private const val HASH_B64 = "9gGkb6T06LCnWmgcbq1IaQSSGbcte3ts2y7GRQjbeSc="
    private const val ITERATIONS = 210000
    private val MAGIC = "XENC1".toByteArray(Charsets.US_ASCII)
    private val random = SecureRandom()

    @Volatile private var key: SecretKeySpec? = null
    val unlocked: Boolean get() = key != null

    private fun derive(pin: CharArray): ByteArray {
        val salt = Base64.decode(SALT_B64, Base64.NO_WRAP)
        val spec = PBEKeySpec(pin, salt, ITERATIONS, 256)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(spec).encoded
    }

    /** True only for the correct PIN. Wrong PIN: no key, no access. */
    fun unlock(ctx: Context, pin: String): Boolean {
        if (pin.isEmpty()) return false
        val derived = derive(pin.toCharArray())
        val expected = Base64.decode(HASH_B64, Base64.NO_WRAP)
        if (!MessageDigest.isEqual(derived, expected)) return false
        key = SecretKeySpec(derived, "AES")
        try { migrate(ctx) } catch (_: Exception) {}
        return true
    }

    fun lock() { key = null }

    private fun cipher(mode: Int, iv: ByteArray): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, key ?: throw IllegalStateException("Vault locked"),
                GCMParameterSpec(128, iv))
        }

    fun isEncrypted(file: File): Boolean = file.name.endsWith(".xenc")

    /** Encrypt a stream into dest (dest name should end .xenc). */
    fun encryptStream(input: InputStream, dest: File): Boolean {
        if (!unlocked) return false
        return try {
            val iv = ByteArray(12).also { random.nextBytes(it) }
            val plain = input.readBytes()
            val ct = cipher(Cipher.ENCRYPT_MODE, iv).doFinal(plain)
            dest.outputStream().use { out ->
                out.write(MAGIC); out.write(iv); out.write(ct)
            }
            dest.length() > MAGIC.size + 12
        } catch (_: Exception) { false }
    }

    fun encryptBytes(plain: ByteArray, dest: File): Boolean =
        encryptStream(plain.inputStream(), dest)

    /** Decrypt an .xenc file to bytes (thumbnails / small data). */
    fun decryptBytes(file: File): ByteArray? {
        if (!unlocked || !file.exists()) return null
        return try {
            val all = file.readBytes()
            if (all.size <= MAGIC.size + 12) return null
            val iv = all.copyOfRange(MAGIC.size, MAGIC.size + 12)
            val ct = all.copyOfRange(MAGIC.size + 12, all.size)
            cipher(Cipher.DECRYPT_MODE, iv).doFinal(ct)
        } catch (_: Exception) { null }
    }

    /**
     * Decrypt a clip to a short-lived cache file for playback.
     * Caller deletes it when playback ends. Plain (pre-v4.7) files
     * are returned as-is so nothing breaks before migration.
     */
    fun playableFile(ctx: Context, path: String): File? {
        val src = File(path)
        if (!src.exists()) return null
        if (!isEncrypted(src)) return src
        val bytes = decryptBytes(src) ?: return null
        val ext = src.name.removeSuffix(".xenc").substringAfterLast('.', "mp3")
        val dir = File(ctx.cacheDir, "xeno_play").apply { mkdirs() }
        val tmp = File(dir, "play_${System.nanoTime()}.$ext")
        return try { tmp.writeBytes(bytes); tmp } catch (_: Exception) { null }
    }

    fun wipePlayCache(ctx: Context) {
        try { File(ctx.cacheDir, "xeno_play").deleteRecursively() } catch (_: Exception) {}
    }

    // ---- Encrypted preference strings ----
    fun encryptString(plain: String): String {
        if (!unlocked) return plain
        return try {
            val iv = ByteArray(12).also { random.nextBytes(it) }
            val ct = cipher(Cipher.ENCRYPT_MODE, iv)
                .doFinal(plain.toByteArray(Charsets.UTF_8))
            "xenc1:" + Base64.encodeToString(iv + ct, Base64.NO_WRAP)
        } catch (_: Exception) { plain }
    }

    /** Returns null when locked / undecryptable; plain legacy passes. */
    fun decryptString(stored: String?): String? {
        if (stored == null) return null
        if (!stored.startsWith("xenc1:")) return stored
        if (!unlocked) return null
        return try {
            val all = Base64.decode(stored.removePrefix("xenc1:"), Base64.NO_WRAP)
            val iv = all.copyOfRange(0, 12)
            val ct = all.copyOfRange(12, all.size)
            String(cipher(Cipher.DECRYPT_MODE, iv).doFinal(ct), Charsets.UTF_8)
        } catch (_: Exception) { null }
    }

    /**
     * First unlock after upgrade: encrypt every plain clip/thumbnail
     * already on the phone (A-Z), delete the plaintext, and rewrite
     * the library/settings encrypted. Pad paths are fixed by
     * PadStore.load (it maps old plain paths to .xenc siblings).
     */
    private fun migrate(ctx: Context) {
        for (dirName in listOf("sounds", "thumbs")) {
            val dir = File(ctx.filesDir, dirName)
            dir.listFiles()?.forEach { f ->
                if (f.isFile && !isEncrypted(f) && f.length() > 0) {
                    val dest = File(dir, f.name + ".xenc")
                    if (!dest.exists() && encryptStream(f.inputStream(), dest)) {
                        f.delete()
                    }
                }
            }
        }
        val diag = File(ctx.filesDir, "xeno_mic_diagnostic.txt")
        if (diag.exists()) {
            val dest = File(ctx.filesDir, "xeno_mic_diagnostic.txt.xenc")
            if (encryptStream(diag.inputStream(), dest)) diag.delete()
        }
        wipePlayCache(ctx)
    }
}
