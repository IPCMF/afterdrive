package app.afterdrive.sync

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Setting up a browser without a camera: the phone shows a code to type, and uploads the data key locked with it.
 *
 * The locked file is public, and stays in the repo's history, so the code has to survive offline guessing for good:
 * 16 random characters from 32 (80 bits), stretched with PBKDF2-HMAC-SHA256.
 *
 * File format: "MLK1" + 16-byte salt + 12-byte IV + AES-256-GCM(data key), with the file's path as associated data.
 */
object SetupCode {
    const val PATH = "data/unlock.bin"
    const val ROUNDS = 210_000
    /** No I, L, O or U, so nothing looks like 1, 0 or V. */
    private const val LETTERS = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    private val MAGIC = "MLK1".toByteArray()

    fun create(rnd: SecureRandom = SecureRandom()) = String(CharArray(16) { LETTERS[rnd.nextInt(LETTERS.length)] })

    /** ABCD-EFGH-JKMN-PQRS */
    fun pretty(code: String) = code.chunked(4).joinToString("-")

    fun lock(key: ByteArray, code: String, rnd: SecureRandom = SecureRandom()): ByteArray {
        val salt = ByteArray(16).also { rnd.nextBytes(it) }; val iv = ByteArray(12).also { rnd.nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(stretch(code, salt), "AES"), GCMParameterSpec(128, iv))
        c.updateAAD(PATH.toByteArray())
        return MAGIC + salt + iv + c.doFinal(key)
    }

    /** One 32-byte block of PBKDF2-HMAC-SHA256. Written out because Android only has it built in from version 8. */
    fun stretch(code: String, salt: ByteArray, rounds: Int = ROUNDS): ByteArray {
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(code.toByteArray(), "HmacSHA256")) }
        var u = mac.doFinal(salt + byteArrayOf(0, 0, 0, 1))
        val out = u.copyOf()
        repeat(rounds - 1) {
            u = mac.doFinal(u)
            for (i in out.indices) out[i] = (out[i].toInt() xor u[i].toInt()).toByte()
        }
        return out
    }
}
