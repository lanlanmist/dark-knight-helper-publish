package com.landosol.toolbox.protocol.tw

import java.security.SecureRandom
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TwGameProtocolCryptoTest {
    private val crypto = TwGameProtocolCrypto(FixedSecureRandom())
    private val udid = "11111111-2222-4333-8444-555555555555"
    private val iv = crypto.ivFor(udid)

    @Test
    fun `iv is the first 16 characters of udid without hyphens`() {
        assertEquals("1111111122224333", iv.toString(Charsets.US_ASCII))
        assertTrue(iv.contentEquals("1111111122224333".toByteArray(Charsets.US_ASCII)))
    }

    @Test
    fun `request encryption appends 32 byte key and round trips`() {
        val key = crypto.createKey()
        assertEquals("0".repeat(32), key.toString(Charsets.US_ASCII))
        val plain = "hello 台服 protocol".toByteArray(Charsets.UTF_8)
        val encrypted = crypto.encryptRequest(plain, key, iv)

        assertTrue(encrypted.size % 16 == 0)
        assertArrayEquals(key, encrypted.copyOfRange(encrypted.size - 32, encrypted.size))
        assertArrayEquals(plain, crypto.decryptRequestForTest(encrypted, iv))
        assertTrue(crypto.createDeviceId().length == 32)
    }

    @Test
    fun `viewer id is encrypted and base64 encoded with trailing key`() {
        val key = crypto.createKey()
        val encoded = crypto.encryptViewerId("1234567890", key, iv)

        assertEquals("1234567890", crypto.decryptViewerIdForTest(encoded, iv))
        assertNotEquals("1234567890", encoded)
    }

    @Test
    fun `response decryption tolerates whitespace and rejects wrong iv`() {
        val key = "11111111111111111111111111111111".toByteArray(Charsets.US_ASCII)
        val body = crypto.encryptResponseForTest("payload".toByteArray(Charsets.UTF_8), key, iv)
        val wrapped = body.toString(Charsets.US_ASCII).chunked(8).joinToString("\r\n").toByteArray(Charsets.US_ASCII)

        assertArrayEquals("payload".toByteArray(Charsets.UTF_8), crypto.decryptResponse(wrapped, iv))

        val wrongIv = crypto.ivFor("99999999-8888-4777-8666-555555555555")
        val failed = runCatching { crypto.decryptResponse(body, wrongIv) }.exceptionOrNull()
        assertTrue(failed is IllegalArgumentException)
    }

    @Test
    fun `short udid encoding follows the protocol layout`() {
        val encoded = crypto.encodeShortUdid("1234567890")

        assertEquals("000a", encoded.substring(0, 4))
        assertEquals(4 + 10 * 4 + 32, encoded.length)
        val digits = "1234567890"
        val body = encoded.substring(4, 4 + 40)
        for (i in 0 until 40) {
            val ch = body[i]
            if (i % 4 == 2) assertEquals((digits[i / 4].code + 10).toChar(), ch)
            else assertTrue(ch in '0'..'9')
        }
        val suffix = encoded.substring(44)
        assertTrue(suffix.length == 32 && suffix.all { it in '0'..'9' })
    }

    @Test
    fun `udid header encoding uses the same expansion layout as short udid`() {
        val encoded = crypto.encodeUdid(udid)

        assertEquals("0024", encoded.substring(0, 4))
        assertEquals(4 + 36 * 4 + 32, encoded.length)
        val body = encoded.substring(4, 4 + 36 * 4)
        for (i in body.indices) {
            val ch = body[i]
            if (i % 4 == 2) assertEquals((udid[i / 4].code + 10).toChar(), ch)
            else assertEquals('0', ch)
        }
        val suffix = encoded.substring(4 + 36 * 4)
        assertTrue(suffix.length == 32 && suffix.all { it in '0'..'9' })
        assertNotEquals(crypto.encodeShortUdid("1234567890").substring(0, 4), encoded.substring(0, 4))
        assertTrue(runCatching { crypto.encodeUdid("  ") }.exceptionOrNull() is IllegalArgumentException)
    }

    private class FixedSecureRandom : SecureRandom() {
        override fun nextInt(bound: Int): Int = 0
    }
}
