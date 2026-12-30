package com.landosol.toolbox.protocol.bilibili

import com.landosol.toolbox.protocol.tw.TwCredentials
import com.landosol.toolbox.protocol.tw.TwGameGateway
import com.landosol.toolbox.security.InMemorySdkSessionStore
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BilibiliNativeLoginCoordinatorTest {
    private val material = AccountLoginMaterial(7L, "credential-key", "login-id", "password", GameServer.CN_BILIBILI)

    @Test
    fun `expired cached SDK session is refreshed once`() = runTest {
        val store = InMemorySdkSessionStore().apply {
            save(material.credentialKey, SdkSession("old-uid", "old-access"))
        }
        val sdkGateway = FakeSdkGateway(
            loginResults = ArrayDeque(listOf(SdkLoginResult.Success(SdkSession("new-uid", "new-access")))),
        )
        val gameGateway = FakeGameGateway(
            results = ArrayDeque(
                listOf(
                    GameLoginResult.SessionRejected("会话已过期"),
                    success(123L, "玩家", 10),
                ),
            ),
        )
        val coordinator = BilibiliNativeLoginCoordinator(
            sdkCoordinatorProvider = { BilibiliLoginCoordinator(sdkGateway, store) },
            sdkGatewayProvider = { sdkGateway },
            sessionStore = store,
            gameGatewayFor = { gameGateway },
            gameSessionRegistry = InMemoryGameSessionRegistry(),
        )

        val result = coordinator.start(material)

        assertTrue(result is NativeLoginResult.Success)
        assertEquals("new-uid", store.read(material.credentialKey)?.uid)
        assertEquals(1, sdkGateway.loginCount)
        assertEquals(2, gameGateway.loginCount)
    }

    @Test
    fun `game risk uses human captcha proof and resumes login`() = runTest {
        val store = InMemorySdkSessionStore().apply {
            save(material.credentialKey, SdkSession("uid", "access"))
        }
        val challenge = CaptchaChallenge("gt", "challenge", "gt-user", "2")
        val sdkGateway = FakeSdkGateway(
            captchaResults = ArrayDeque(listOf(SdkCaptchaResult.Ready(challenge))),
        )
        val gameGateway = FakeGameGateway(
            results = ArrayDeque(
                listOf(
                    GameLoginResult.RiskRequired,
                    success(456L, "验证玩家", 20),
                ),
            ),
        )
        val coordinator = BilibiliNativeLoginCoordinator(
            sdkCoordinatorProvider = { BilibiliLoginCoordinator(sdkGateway, store) },
            sdkGatewayProvider = { sdkGateway },
            sessionStore = store,
            gameGatewayFor = { gameGateway },
            gameSessionRegistry = InMemoryGameSessionRegistry(),
        )

        val first = coordinator.start(material)
        val second = coordinator.completeCaptcha(
            material.accountId,
            CaptchaProof(validate = "human-validate", challenge = "risk-challenge", seccode = "human-validate|sec"),
        )

        assertEquals(NativeLoginResult.CaptchaRequired(challenge), first)
        assertTrue(second is NativeLoginResult.Success)
        assertEquals("human-validate", gameGateway.lastCaptcha?.validate)
        assertEquals("risk-challenge", gameGateway.lastCaptcha?.challenge)
        assertEquals("human-validate|sec", gameGateway.lastCaptcha?.seccode)
        assertEquals("2", gameGateway.lastCaptcha?.captchaType)
    }

    @Test
    fun `channel account logs in with its own gateway and never touches the Bilibili SDK`() = runTest {
        val channelMaterial = AccountLoginMaterial(8L, "channel-key", "12345678", "access-key", GameServer.CN_XIAOMI)
        val bilibiliGateway = FakeGameGateway(results = ArrayDeque())
        val channelGateway = FakeGameGateway(results = ArrayDeque(listOf(success(789L, "渠道玩家", 30))))
        val coordinator = BilibiliNativeLoginCoordinator(
            sdkCoordinatorProvider = { error("channel login must not create the Bilibili SDK coordinator") },
            sdkGatewayProvider = { error("channel login must not create the Bilibili SDK gateway") },
            sessionStore = InMemorySdkSessionStore(),
            gameGatewayFor = { server -> if (server.isChannelServer) channelGateway else bilibiliGateway },
            gameSessionRegistry = InMemoryGameSessionRegistry(),
        )

        val result = coordinator.start(channelMaterial)
        coordinator.cancel(channelMaterial.accountId)

        assertTrue(result is NativeLoginResult.Success)
        assertEquals(0, bilibiliGateway.loginCount)
        assertEquals(1, channelGateway.loginCount)
        assertEquals("12345678", channelGateway.lastSession?.uid)
        assertEquals("access-key", channelGateway.lastSession?.accessKey)
        assertEquals("12345678", channelGateway.lastDeviceSeed)
    }

    @Test
    fun `channel account risk check fails instead of starting a Bilibili captcha`() = runTest {
        val channelMaterial = AccountLoginMaterial(9L, "channel-key", "12345678", "access-key", GameServer.CN_HUAWEI)
        val coordinator = BilibiliNativeLoginCoordinator(
            sdkCoordinatorProvider = { error("unexpected SDK coordinator") },
            sdkGatewayProvider = { error("unexpected SDK gateway") },
            sessionStore = InMemorySdkSessionStore(),
            gameGatewayFor = { FakeGameGateway(results = ArrayDeque(listOf(GameLoginResult.RiskRequired))) },
            gameSessionRegistry = InMemoryGameSessionRegistry(),
        )

        val result = coordinator.start(channelMaterial)

        assertTrue(result is NativeLoginResult.Failure)
        assertEquals(LoginFailureKind.Rejected, (result as NativeLoginResult.Failure).kind)
    }

    @Test
    fun `game login failure redacts sdk accessKey even when distinct from password`() = runTest {
        val store = InMemorySdkSessionStore().apply {
            save(material.credentialKey, SdkSession("sdk-uid", "secret-sdk-access-key"))
        }
        val gameGateway = FakeGameGateway(
            results = ArrayDeque(
                listOf(GameLoginResult.Rejected("网关拒绝 secret-sdk-access-key for login-id with password")),
            ),
        )
        val coordinator = BilibiliNativeLoginCoordinator(
            sdkCoordinatorProvider = { BilibiliLoginCoordinator(FakeSdkGateway(), store) },
            sdkGatewayProvider = { FakeSdkGateway() },
            sessionStore = store,
            gameGatewayFor = { gameGateway },
            gameSessionRegistry = InMemoryGameSessionRegistry(),
        )

        val result = coordinator.start(material)

        assertTrue(result is NativeLoginResult.Failure)
        val message = (result as NativeLoginResult.Failure).message
        assertTrue(message.contains("<redacted>"))
        assertTrue(!message.contains("secret-sdk-access-key"))
        assertTrue(!message.contains("login-id"))
        assertTrue(!message.contains("password"))
    }

    @Test
    fun `tw account logs in with three elements and saves the protocol session`() = runTest {
        val twMaterial = AccountLoginMaterial(
            accountId = 11L,
            credentialKey = "credential-key",
            loginId = "",
            password = "",
            server = GameServer.TW_SONET,
            twUdid = "11111111-2222-4333-8444-555555555555",
            twViewerId = "9876543210",
            twShortUdid = "1234509876",
        )
        val registry = InMemoryGameSessionRegistry()
        val twGateway = FakeTwGateway(listOf(success(9876543210L, "台服玩家", 60)))
        val coordinator = BilibiliNativeLoginCoordinator(
            sdkCoordinatorProvider = { error("tw login must not create the Bilibili SDK coordinator") },
            sdkGatewayProvider = { error("tw login must not create the Bilibili SDK gateway") },
            sessionStore = InMemorySdkSessionStore(),
            gameGatewayFor = { error("tw login must not create a CN game gateway") },
            gameSessionRegistry = registry,
            twGatewayProvider = { twGateway },
        )

        val result = coordinator.start(twMaterial)

        assertTrue(result is NativeLoginResult.Success)
        assertEquals(9876543210L, (result as NativeLoginResult.Success).profile.viewerId)
        assertEquals(1, twGateway.loginCount)
        assertEquals(twMaterial.twUdid, twGateway.lastCredentials?.udid)
        assertEquals(twMaterial.twViewerId, twGateway.lastCredentials?.viewerId)
        assertEquals(twMaterial.twShortUdid, twGateway.lastCredentials?.shortUdid)
        assertTrue(registry.read(11L) != null)
    }

    @Test
    fun `tw placeholder account without three elements fails without creating a gateway`() = runTest {
        val twMaterial = AccountLoginMaterial(12L, "credential-key", "", "", GameServer.TW_SONET)
        val coordinator = BilibiliNativeLoginCoordinator(
            sdkCoordinatorProvider = { error("unexpected SDK coordinator") },
            sdkGatewayProvider = { error("unexpected SDK gateway") },
            sessionStore = InMemorySdkSessionStore(),
            gameGatewayFor = { error("unexpected CN game gateway") },
            gameSessionRegistry = InMemoryGameSessionRegistry(),
            twGatewayProvider = { error("placeholder account must not create a tw gateway") },
        )

        val result = coordinator.start(twMaterial)

        assertTrue(result is NativeLoginResult.Failure)
        val failure = result as NativeLoginResult.Failure
        assertEquals(LoginFailureKind.Rejected, failure.kind)
        assertTrue(failure.message.contains("台服账号尚未配置三要素"))
    }

    @Test
    fun `tw login failure redacts three elements`() = runTest {
        val twMaterial = AccountLoginMaterial(
            accountId = 13L,
            credentialKey = "credential-key",
            loginId = "",
            password = "",
            server = GameServer.TW_SONET,
            twUdid = "11111111-2222-4333-8444-555555555555",
            twViewerId = "9876543210",
            twShortUdid = "1234509876",
        )
        val coordinator = BilibiliNativeLoginCoordinator(
            sdkCoordinatorProvider = { error("unexpected SDK coordinator") },
            sdkGatewayProvider = { error("unexpected SDK gateway") },
            sessionStore = InMemorySdkSessionStore(),
            gameGatewayFor = { error("unexpected CN game gateway") },
            gameSessionRegistry = InMemoryGameSessionRegistry(),
            twGatewayProvider = {
                FakeTwGateway(
                    listOf(
                        GameLoginResult.Rejected(
                            "拒绝 ${twMaterial.twUdid} / ${twMaterial.twViewerId} / ${twMaterial.twShortUdid}",
                        ),
                    ),
                )
            },
        )

        val result = coordinator.start(twMaterial)

        assertTrue(result is NativeLoginResult.Failure)
        val message = (result as NativeLoginResult.Failure).message
        assertEquals("拒绝 <redacted> / <redacted> / <redacted>", message)
        assertTrue(!message.contains(twMaterial.twUdid))
        assertTrue(!message.contains(twMaterial.twViewerId))
        assertTrue(!message.contains(twMaterial.twShortUdid))
    }

    private class FakeTwGateway(
        results: List<GameLoginResult>,
    ) : TwGameGateway {
        private val pending = results.toMutableList()
        var loginCount = 0
        var lastCredentials: TwCredentials? = null

        override suspend fun loginAndLoadProfile(credentials: TwCredentials): GameLoginResult {
            loginCount++
            lastCredentials = credentials
            return pending.removeAt(0)
        }
    }

    private class FakeSdkGateway(
        private val loginResults: ArrayDeque<SdkLoginResult> = ArrayDeque(),
        private val captchaResults: ArrayDeque<SdkCaptchaResult> = ArrayDeque(),
    ) : BilibiliSdkGateway {
        var loginCount = 0

        override suspend fun login(credentials: SdkLoginCredentials, captcha: CaptchaSolution?): SdkLoginResult {
            loginCount++
            return loginResults.removeFirstOrNull() ?: SdkLoginResult.Rejected(1, "unexpected SDK login")
        }

        override suspend fun startCaptcha(): SdkCaptchaResult =
            captchaResults.removeFirstOrNull() ?: SdkCaptchaResult.Rejected(1, "unexpected captcha")
    }

    private class FakeGameGateway(
        private val results: ArrayDeque<GameLoginResult>,
    ) : BilibiliGameGateway {
        var loginCount = 0
        var lastCaptcha: CaptchaSolution? = null
        var lastSession: SdkSession? = null
        var lastDeviceSeed: String? = null

        override suspend fun loginAndLoadProfile(
            sdkSession: SdkSession,
            deviceSeed: String,
            captcha: CaptchaSolution?,
        ): GameLoginResult {
            loginCount++
            lastCaptcha = captcha
            lastSession = sdkSession
            lastDeviceSeed = deviceSeed
            return results.removeFirst()
        }
    }

    private companion object {
        fun success(viewerId: Long, name: String, level: Int): GameLoginResult.Success {
            val profile = GameAccountProfile(viewerId, name, level, "11.4.0")
            return GameLoginResult.Success(profile, FakeGameSession(profile))
        }
    }

    private class FakeGameSession(
        override val profile: GameAccountProfile,
    ) : BilibiliGameSession {
        override suspend fun request(
            path: String,
            fields: LinkedHashMap<String, Any?>,
        ): GameSessionResult = GameSessionResult.ProtocolFailure("not used")
    }
}
