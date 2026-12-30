package com.landosol.toolbox.account

import com.landosol.toolbox.protocol.bilibili.GameServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountInputValidatorTest {
    @Test
    fun `normalizes valid account input`() {
        val result = AccountInputValidator.validate(
            alias = "  主账号  ",
            loginId = "  test@example.com ",
            password = "secret",
            gameUid = " 123456 ",
            passwordRequired = true,
            server = GameServer.CN_BILIBILI,
        )

        assertTrue(result is AccountValidationResult.Valid)
        result as AccountValidationResult.Valid
        assertEquals("主账号", result.value.alias)
        assertEquals("test@example.com", result.value.loginId)
        assertEquals("123456", result.value.gameUid)
    }

    @Test
    fun `requires password for a new account`() {
        val result = AccountInputValidator.validate(
            alias = "账号",
            loginId = "tester",
            password = "",
            gameUid = "",
            passwordRequired = true,
            server = GameServer.CN_BILIBILI,
        )

        assertEquals(AccountValidationResult.Invalid("请输入密码"), result)
    }

    @Test
    fun `sql control text remains ordinary bound data`() {
        val result = AccountInputValidator.validate(
            alias = "'; DROP TABLE accounts; --",
            loginId = "tester",
            password = "secret",
            gameUid = "",
            passwordRequired = true,
            server = GameServer.CN_BILIBILI,
        )

        assertTrue(result is AccountValidationResult.Valid)
    }

    @Test
    fun `channel access key is trimmed but a Bilibili password is kept verbatim`() {
        val channel = AccountInputValidator.validate(
            alias = "渠道号",
            loginId = " 12345678 ",
            password = " access-key\n",
            gameUid = "",
            passwordRequired = true,
            server = GameServer.CN_XIAOMI,
        ) as AccountValidationResult.Valid
        val bilibili = AccountInputValidator.validate(
            alias = "B 服号",
            loginId = "tester",
            password = " pass word ",
            gameUid = "",
            passwordRequired = true,
            server = GameServer.CN_BILIBILI,
        ) as AccountValidationResult.Valid

        assertEquals("12345678", channel.value.loginId)
        assertEquals("access-key", channel.value.password)
        assertEquals(GameServer.CN_XIAOMI, channel.value.server)
        assertEquals(" pass word ", bilibili.value.password)
        assertEquals(GameServer.CN_BILIBILI, bilibili.value.server)
    }

    @Test
    fun `changing the server requires a new password, including away from an unreadable stored value`() {
        assertTrue(accountServerChangeRequiresPassword("cn-bilibili", GameServer.CN_XIAOMI))
        assertTrue(accountServerChangeRequiresPassword("cn-from-a-newer-build", GameServer.CN_BILIBILI))
        assertEquals(false, accountServerChangeRequiresPassword("cn-xiaomi", GameServer.CN_XIAOMI))
        assertEquals(false, accountServerChangeRequiresPassword(null, GameServer.CN_XIAOMI))
    }

    @Test
    fun `tw placeholder account needs no login credentials`() {
        val result = AccountInputValidator.validate(
            alias = "台服账号",
            loginId = "",
            password = "",
            gameUid = "",
            passwordRequired = true,
            server = GameServer.TW_SONET,
        )
        val valid = result as AccountValidationResult.Valid
        assertEquals("台服账号", valid.value.alias)
        assertEquals("", valid.value.loginId)
        assertEquals("", valid.value.password)
        assertEquals(GameServer.TW_SONET, valid.value.server)
    }

    @Test
    fun `switching to the TW placeholder never requires a password but leaving it does`() {
        assertEquals(false, accountServerChangeRequiresPassword("cn-bilibili", GameServer.TW_SONET))
        assertEquals(false, accountServerChangeRequiresPassword(null, GameServer.TW_SONET))
        assertEquals(false, accountServerChangeRequiresPassword("tw-sonet", GameServer.TW_SONET))
        assertTrue(accountServerChangeRequiresPassword("tw-sonet", GameServer.CN_BILIBILI))
    }

    @Test
    fun `TW account stores only the three-factor bundle and never mixes CN login fields`() {
        val valid = AccountInputValidator.validate(
            alias = " 台服主号 ",
            loginId = "cn-login",
            password = "cn-password",
            gameUid = "",
            passwordRequired = true,
            server = GameServer.TW_SONET,
            twUdid = " 11111111-2222-4333-8444-555555555555 ",
            twViewerId = " 1234567890 ",
            twShortUdid = " 0987654321 ",
        ) as AccountValidationResult.Valid

        assertEquals("台服主号", valid.value.alias)
        assertEquals("", valid.value.loginId)
        assertEquals("", valid.value.password)
        assertEquals("11111111-2222-4333-8444-555555555555", valid.value.twUdid)
        assertEquals("1234567890", valid.value.twViewerId)
        assertEquals("0987654321", valid.value.twShortUdid)
    }

    @Test
    fun `TW three factors are either all blank or all valid`() {
        fun validate(udid: String, viewer: String, short: String) = AccountInputValidator.validate(
            alias = "台服",
            loginId = "",
            password = "",
            gameUid = "",
            passwordRequired = true,
            server = GameServer.TW_SONET,
            twUdid = udid,
            twViewerId = viewer,
            twShortUdid = short,
        )

        assertEquals(
            AccountValidationResult.Invalid("台服 udid、viewer_id、short_udid 需同时填写"),
            validate("11111111-2222-4333-8444-555555555555", "1234567890", ""),
        )
        assertEquals(
            AccountValidationResult.Invalid("台服 udid 格式不正确，应为 36 位 UUID"),
            validate("not-a-uuid", "1234567890", "0987654321"),
        )
        assertEquals(
            AccountValidationResult.Invalid("viewer_id 应为 6-12 位数字"),
            validate("11111111-2222-4333-8444-555555555555", "viewer", "0987654321"),
        )
        assertEquals(
            AccountValidationResult.Invalid("short_udid 应为 6-12 位数字"),
            validate("11111111-2222-4333-8444-555555555555", "1234567890", "12"),
        )
        val compact = validate("ABCDEF0123456789ABCDEF0123456789", "1234567890", "0987654321") as AccountValidationResult.Valid
        assertEquals("abcdef01-2345-6789-abcd-ef0123456789", compact.value.twUdid)
        // 三项全空仍是合法的占位台服账号（兼容现有账号与探针）。
        assertTrue(validate("", "", "") is AccountValidationResult.Valid)
    }

    @Test
    fun `CN accounts ignore stray TW factors`() {
        val valid = AccountInputValidator.validate(
            alias = "B 服",
            loginId = "tester",
            password = "password",
            gameUid = "",
            passwordRequired = true,
            server = GameServer.CN_BILIBILI,
            twUdid = "11111111-2222-4333-8444-555555555555",
            twViewerId = "1234567890",
            twShortUdid = "0987654321",
        ) as AccountValidationResult.Valid
        assertEquals("", valid.value.twUdid)
        assertEquals("", valid.value.twViewerId)
        assertEquals("", valid.value.twShortUdid)
    }
}
