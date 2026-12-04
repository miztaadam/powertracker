package com.powertracker.data.cloud

import com.powertracker.domain.cloud.RecoveryCode
import java.io.File
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** Checks the Android crypto against the same vectors the web tests use (made independently with node:crypto). */
class CloudCryptoTest {
    // Gradle runs app tests with the module directory as the working directory.
    private val v: JsonObject =
        Json.parseToJsonElement(File("../web/src/backup/__fixtures__/cloud-vectors.json").readText()).jsonObject

    private fun field(name: String) = v.getValue(name).jsonPrimitive.content
    private fun fromHex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private val envelope get() = Base64.getDecoder().decode(field("envelopeBase64"))

    @Test
    fun deriveKeys_matchesVectors() {
        val keys = CloudCrypto.deriveKeys(field("code"))
        assertEquals(field("backupId"), keys.backupId)
        assertEquals(field("writeKey"), keys.writeKey)
        assertEquals(field("encKeyHex"), hex(keys.encKey))
    }

    @Test
    fun seal_withFixedNonce_matchesVectors() {
        val keys = CloudCrypto.deriveKeys(field("code"))
        val sealed = CloudCrypto.seal(keys, field("plaintext"), fromHex(field("nonceHex")))
        assertEquals(field("envelopeBase64"), Base64.getEncoder().encodeToString(sealed))
    }

    @Test
    fun open_vectorEnvelope_givesPlaintext() {
        val keys = CloudCrypto.deriveKeys(field("code"))
        assertEquals(field("plaintext"), CloudCrypto.open(keys, envelope))
    }

    @Test
    fun open_tamperedByte_throws() {
        val keys = CloudCrypto.deriveKeys(field("code"))
        val bad = envelope.also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        assertThrows(CloudDecryptException::class.java) { CloudCrypto.open(keys, bad) }
    }

    @Test
    fun open_wrongMagic_throws() {
        val keys = CloudCrypto.deriveKeys(field("code"))
        val bad = envelope.also { it[3] = 0x32 }
        assertThrows(CloudDecryptException::class.java) { CloudCrypto.open(keys, bad) }
    }

    @Test
    fun open_shortEnvelope_throws() {
        val keys = CloudCrypto.deriveKeys(field("code"))
        assertThrows(CloudDecryptException::class.java) { CloudCrypto.open(keys, envelope.copyOf(20)) }
    }

    @Test
    fun open_wrongKey_throws() {
        val other = CloudCrypto.deriveKeys(CloudCrypto.newCode())
        assertThrows(CloudDecryptException::class.java) { CloudCrypto.open(other, envelope) }
    }

    @Test
    fun seal_randomNonce_differsEachTime() {
        val keys = CloudCrypto.deriveKeys(field("code"))
        val a = CloudCrypto.seal(keys, "same text")
        val b = CloudCrypto.seal(keys, "same text")
        assertNotEquals(Base64.getEncoder().encodeToString(a), Base64.getEncoder().encodeToString(b))
        assertEquals("same text", CloudCrypto.open(keys, a))
    }

    @Test
    fun seal_badNonceLength_throws() {
        val keys = CloudCrypto.deriveKeys(field("code"))
        assertThrows(IllegalArgumentException::class.java) { CloudCrypto.seal(keys, "x", ByteArray(8)) }
    }

    @Test
    fun deriveKeys_unnormalizedCode_throws() {
        assertThrows(IllegalArgumentException::class.java) { CloudCrypto.deriveKeys("grit-7kq4") }
    }

    @Test
    fun contentHash_matchesVectors() {
        assertEquals(field("contentHashHex"), CloudCrypto.contentHash(field("plaintext")))
    }

    @Test
    fun newCode_isValidAndNormalized() {
        val code = CloudCrypto.newCode()
        assertEquals(code, RecoveryCode.normalize(code))
        assertNotEquals(code, CloudCrypto.newCode())
    }
}
