package com.powertracker.data.cloud

import com.powertracker.domain.cloud.RecoveryCode
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Thrown when a backup cannot be unlocked: wrong code, damaged bytes, or not a Grit backup. */
class CloudDecryptException(message: String) : Exception(message)

/** The three values derived from a recovery code. [toString] hides the keys. */
class CloudKeys(val backupId: String, val writeKey: String, internal val encKey: ByteArray) {
    override fun toString(): String = "CloudKeys(backupId=$backupId)"
}

/**
 * Cloud backup crypto, byte-identical with web/src/cloud/crypto.ts (checked against the shared vectors).
 * The recovery code is the only secret; HKDF-SHA256 turns it into an id, a write key and an encrypt key.
 */
object CloudCrypto {
    private val MAGIC = "GRT1".toByteArray(Charsets.US_ASCII)
    private val SALT = "grit-cloud-backup-v1".toByteArray(Charsets.US_ASCII)
    private const val NONCE_BYTES = 12
    private const val TAG_BYTES = 16
    private val random = SecureRandom()

    /** `code` is already normalized (the 25 characters). */
    fun deriveKeys(code: String): CloudKeys {
        require(code.length == RecoveryCode.LENGTH) { "The recovery code must be normalized first" }
        val prk = hmac(SALT, code.toByteArray(Charsets.US_ASCII)) // RFC 5869 extract
        // Each output is 32 bytes, one HMAC block: T(1) = HMAC(prk, info || 0x01).
        fun expand(info: String) = hmac(prk, info.toByteArray(Charsets.US_ASCII) + byteArrayOf(1))
        return CloudKeys(
            backupId = expand("id").joinToString("") { "%02x".format(it) },
            writeKey = Base64.getUrlEncoder().withoutPadding().encodeToString(expand("write")),
            encKey = expand("encrypt"),
        )
    }

    /** Envelope: `GRT1`, a 12-byte nonce, then the AES-GCM ciphertext with its tag. The nonce is random unless a test gives one. */
    fun seal(keys: CloudKeys, plaintext: String, nonce: ByteArray = random12()): ByteArray {
        require(nonce.size == NONCE_BYTES) { "The nonce must be $NONCE_BYTES bytes" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keys.encKey, "AES"), GCMParameterSpec(TAG_BYTES * 8, nonce))
        cipher.updateAAD(MAGIC)
        return MAGIC + nonce + cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
    }

    fun open(keys: CloudKeys, envelope: ByteArray): String {
        if (envelope.size < MAGIC.size + NONCE_BYTES + TAG_BYTES) throw CloudDecryptException("The backup is too short.")
        if (!envelope.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) throw CloudDecryptException("This is not a Grit backup.")
        val nonce = envelope.copyOfRange(MAGIC.size, MAGIC.size + NONCE_BYTES)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keys.encKey, "AES"), GCMParameterSpec(TAG_BYTES * 8, nonce))
            cipher.updateAAD(MAGIC)
            String(cipher.doFinal(envelope, MAGIC.size + NONCE_BYTES, envelope.size - MAGIC.size - NONCE_BYTES), Charsets.UTF_8)
        } catch (e: GeneralSecurityException) {
            throw CloudDecryptException("The backup could not be unlocked.")
        }
    }

    /** Lowercase hex SHA-256 of the UTF-8 text. */
    fun contentHash(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    fun newCode(): String = RecoveryCode.fromRandom(ByteArray(RecoveryCode.LENGTH).also { random.nextBytes(it) })

    private fun random12() = ByteArray(NONCE_BYTES).also { random.nextBytes(it) }

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(key, "HmacSHA256"))
            doFinal(data)
        }
}
