package com.landosol.toolbox.security

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.junit.Assert.assertEquals
import org.junit.Test

class CredentialCodecTest {
    @Test
    fun `TW three-factor credentials round-trip`() {
        val credentials = AccountCredentials("", "", "udid-1", "1234567890", "0987654321")

        assertEquals(credentials, decodeAccountCredentials(encodeAccountCredentials(credentials)))
    }

    @Test
    fun `legacy two-field records decode with empty TW factors`() {
        val legacy = ByteArrayOutputStream().use { buffer ->
            DataOutputStream(buffer).use { output ->
                output.writeUTF("legacy-login")
                output.writeUTF("legacy-password")
            }
            buffer.toByteArray()
        }

        val decoded = decodeAccountCredentials(legacy)

        assertEquals(AccountCredentials("legacy-login", "legacy-password"), decoded)
        assertEquals("", decoded.twUdid)
        assertEquals("", decoded.twViewerId)
        assertEquals("", decoded.twShortUdid)
    }
}
