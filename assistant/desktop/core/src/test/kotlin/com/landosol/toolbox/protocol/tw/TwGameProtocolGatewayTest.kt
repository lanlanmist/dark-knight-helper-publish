package com.landosol.toolbox.protocol.tw

import com.landosol.toolbox.core.logging.AppLogger
import com.landosol.toolbox.protocol.bilibili.GameLoginResult
import com.landosol.toolbox.protocol.bilibili.GameProtocolProfile
import com.landosol.toolbox.protocol.bilibili.MessagePackCodec
import com.landosol.toolbox.protocol.labyrinth.BilibiliLabyrinthApi
import com.landosol.toolbox.protocol.labyrinth.LabyrinthEnterRequest
import com.landosol.toolbox.protocol.labyrinth.LabyrinthOperationResult
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TwGameProtocolGatewayTest {
    private lateinit var server: MockWebServer
    private val codec = MessagePackCodec()
    private val crypto = TwGameProtocolCrypto(FixedSecureRandom())
    private val responseKey = "11111111111111111111111111111111".toByteArray(Charsets.US_ASCII)
    private val udid = "11111111-2222-4333-8444-555555555555"
    private val wrongUdid = "99999999-8888-4777-8666-555555555555"
    private val viewerId = "9876543210"
    private val shortUdid = "1234509876"
    private val newUdid = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee"
    private val freshIv get() = crypto.ivFor(newUdid)
    private val guestViewer = "1430000001"
    private val guestShort = "1400000001"
    private val targetViewer = "2222333344"
    private val accountPassword = "fixture-pass"
    private val iv get() = crypto.ivFor(udid)
    private val otherIv get() = crypto.ivFor(wrongUdid)

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `login sequence signs requests and decrypts profile`() = runTest {
        server.dispatcher = loginDispatcher()
        val result = gateway().loginAndLoadProfile(TwCredentials(udid, viewerId, shortUdid))

        assertTrue(result is GameLoginResult.Success)
        val success = result as GameLoginResult.Success
        assertEquals(9876543210L, success.profile.viewerId)
        assertEquals("台服玩家", success.profile.userName)
        assertEquals(60, success.profile.teamLevel)
        assertEquals("6.0.1", success.profile.appVersion)
        assertEquals(3, server.requestCount)

        val agreement = server.takeRequest()
        assertEquals("POST", agreement.method)
        assertEquals("/check/check_agreement", agreement.path)
        assertEquals("6.0.1", agreement.getHeader("APP-VER"))
        assertEquals("00620027", agreement.getHeader("RES-VER"))
        assertEquals("2", agreement.getHeader("DEVICE"))
        assertEquals("Android OS 15 / API-35 (V417IR/1500)", agreement.getHeader("PLATFORM-OS-VERSION"))
        assertEquals(md5Hex(viewerId + udid + SALT), agreement.getHeader("SID"))
        assertEquals(32, agreement.getHeader("DEVICE-ID")?.length)
        val shortHeader = checkNotNull(agreement.getHeader("SHORT-UDID"))
        assertEquals("000a", shortHeader.substring(0, 4))
        assertEquals(4 + shortUdid.length * 4 + 32, shortHeader.length)

        val body = agreement.body.readByteArray()
        val packed = crypto.decryptRequestForTest(body, iv)
        assertEquals(paramFor("/check/check_agreement", packed), agreement.getHeader("PARAM"))
        val payload = codec.decode(packed) as Map<*, *>
        assertEquals("1", payload["tw_server_id"])
        assertEquals(viewerId, crypto.decryptViewerIdForTest(payload["viewer_id"] as String, iv))

        val gameStart = server.takeRequest()
        assertEquals("/check/game_start", gameStart.path)
        val gameStartPayload = codec.decode(crypto.decryptRequestForTest(gameStart.body.readByteArray(), iv)) as Map<*, *>
        assertEquals("1", gameStartPayload["tw_server_id"])

        val load = server.takeRequest()
        assertEquals("/load/index", load.path)
        val loadPacked = crypto.decryptRequestForTest(load.body.readByteArray(), iv)
        val loadPayload = codec.decode(loadPacked) as Map<*, *>
        assertEquals("Android", loadPayload["carrier"])
        assertEquals("1", loadPayload["tw_server_id"])
        assertEquals(paramFor("/load/index", loadPacked), load.getHeader("PARAM"))
    }

    @Test
    fun `session requests inject tw_server_id and rotate SID from response headers`() = runTest {
        val topData = mapOf(
            "guild_id" to 1L,
            "difficulty" to 7L,
            "labyrinth_enhance_node_list" to listOf(1L, 31L),
            "guild_cleared_difficulty_list" to listOf(mapOf("guild_id" to 1L, "difficulty" to 2L)),
        )
        val enterData = mapOf(
            "enter_id" to 700L,
            "map_list" to listOf(
                mapOf("area" to 1L, "column" to 1L, "row" to 0L, "block_id" to 10L, "block_type" to 3L, "next_block_id_list" to listOf(20L)),
                mapOf("area" to 1L, "column" to 2L, "row" to 0L, "block_id" to 20L, "block_type" to 3L, "next_block_id_list" to listOf(30L)),
                mapOf("area" to 2L, "column" to 1L, "row" to 0L, "block_id" to 30L, "block_type" to 1L, "next_block_id_list" to emptyList<Long>()),
            ),
        )
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/check/check_agreement" -> encryptedResponse(
                    headers = linkedMapOf(
                        "result_code" to 1L,
                        "sid" to "fixture-sid-1",
                        "required_res_ver" to "00620028",
                        "viewer_id" to viewerId,
                    ),
                    data = mapOf("ok" to true),
                )
                "/check/game_start" -> encryptedResponse(data = mapOf("ok" to true))
                "/load/index" -> encryptedResponse(
                    headers = linkedMapOf("result_code" to 1L, "viewer_id" to viewerId, "short_udid" to shortUdid),
                    data = mapOf("user_name" to "台服玩家", "team_level" to 60L),
                )
                "/labyrinth/top" -> encryptedResponse(data = topData)
                "/labyrinth/enter" -> encryptedResponse(data = enterData)
                else -> MockResponse().setResponseCode(404)
            }
        }
        val success = gateway().loginAndLoadProfile(TwCredentials(udid, viewerId, shortUdid)) as GameLoginResult.Success
        val gatewayRequests = listOf(server.takeRequest(), server.takeRequest(), server.takeRequest())
        val rotatedSid = md5Hex("fixture-sid-1" + SALT)
        assertEquals(rotatedSid, gatewayRequests[1].getHeader("SID"))
        assertEquals("00620028", gatewayRequests[1].getHeader("RES-VER"))
        assertEquals(rotatedSid, gatewayRequests[2].getHeader("SID"))

        val api = BilibiliLabyrinthApi(success.session)
        val top = api.top()
        val enter = api.enter(LabyrinthEnterRequest(1, 7))

        assertTrue(top is LabyrinthOperationResult.Success)
        assertEquals(setOf(1, 31), (top as LabyrinthOperationResult.Success).value.enhanceNodeIds)
        assertTrue(enter is LabyrinthOperationResult.Success)
        val nodes = (enter as LabyrinthOperationResult.Success).value.map
        assertEquals(listOf(false, true, true), nodes.map { it.isAreaLastPoint })

        val topRequest = server.takeRequest()
        assertEquals("/labyrinth/top", topRequest.path)
        val topPacked = crypto.decryptRequestForTest(topRequest.body.readByteArray(), iv)
        assertEquals(paramFor("/labyrinth/top", topPacked), topRequest.getHeader("PARAM"))
        val topPayload = codec.decode(topPacked) as Map<*, *>
        assertEquals("1", topPayload["tw_server_id"])
        assertEquals(viewerId, crypto.decryptViewerIdForTest(topPayload["viewer_id"] as String, iv))

        val enterRequest = server.takeRequest()
        assertEquals("/labyrinth/enter", enterRequest.path)
        val enterPayload = codec.decode(crypto.decryptRequestForTest(enterRequest.body.readByteArray(), iv)) as Map<*, *>
        assertEquals("1", enterPayload["tw_server_id"])
        assertEquals(1L, enterPayload["guild_id"])
        assertEquals(7L, enterPayload["difficulty"])
        assertEquals(rotatedSid, enterRequest.getHeader("SID"))
        assertEquals("00620028", enterRequest.getHeader("RES-VER"))
    }

    @Test
    fun `load index 501 rejects mismatched viewer id`() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/check/check_agreement", "/check/game_start" -> encryptedResponse(data = mapOf("ok" to true))
                "/load/index" -> encryptedResponse(
                    headers = linkedMapOf("result_code" to 501L),
                    data = mapOf("ok" to false),
                )
                else -> MockResponse().setResponseCode(404)
            }
        }

        val result = gateway().loginAndLoadProfile(TwCredentials(udid, viewerId, shortUdid))

        assertEquals(GameLoginResult.Rejected("viewer_id 与 udid 不匹配（result_code=501）"), result)
    }

    @Test
    fun `load index viewer mismatch rejects`() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/check/check_agreement", "/check/game_start" -> encryptedResponse(data = mapOf("ok" to true))
                "/load/index" -> encryptedResponse(
                    headers = linkedMapOf("result_code" to 1L, "viewer_id" to "1111111111"),
                    data = mapOf("ok" to true),
                )
                else -> MockResponse().setResponseCode(404)
            }
        }

        val result = gateway().loginAndLoadProfile(TwCredentials(udid, viewerId, shortUdid))

        assertEquals(GameLoginResult.Rejected("viewer_id 回包不一致"), result)
    }

    @Test
    fun `wrong udid fails to decrypt response and logs no secrets`() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/check/check_agreement", "/check/game_start" -> encryptedResponse(data = mapOf("ok" to true))
                "/load/index" -> encryptedResponse(data = mapOf("ok" to true), iv = otherIv)
                else -> MockResponse().setResponseCode(404)
            }
        }

        val result = gateway().loginAndLoadProfile(TwCredentials(udid, viewerId, shortUdid))

        assertTrue(result is GameLoginResult.Rejected)
        assertEquals("响应解密失败（udid/short_udid 不匹配）", (result as GameLoginResult.Rejected).message)
        server.takeRequest()
        server.takeRequest()
        val load = server.takeRequest()
        val sentSid = checkNotNull(load.getHeader("SID"))
        val sentParam = checkNotNull(load.getHeader("PARAM"))
        val diagnostic = lastGatewayDiagnostic()
        assertEquals(
            "endpoint=load/index stage=LOAD_INDEX http_status=200 sid_sent=true sid_received=false " +
                "error=GameApiFailure:响应解密失败（udid/short_udid 不匹配）",
            diagnostic,
        )
        val log = AppLogger.snapshot().decodeToString()
        for (value in listOf(udid, viewerId, shortUdid, sentSid, sentParam)) {
            assertFalse("log leaked $value", log.contains(value))
        }
    }

    @Test
    fun `http error is rejected while transport failure is a network failure`() = runTest {
        server.enqueue(MockResponse().setResponseCode(503))
        val httpResult = gateway().loginAndLoadProfile(TwCredentials(udid, viewerId, shortUdid))
        assertEquals(GameLoginResult.Rejected("台服服务器返回 HTTP 503"), httpResult)

        val failingClient = OkHttpClient.Builder()
            .addInterceptor { throw IOException("offline") }
            .build()
        val networkResult = TwGameProtocolGateway(
            client = failingClient,
            apiRoot = server.url("/"),
            profile = profile(),
            codec = codec,
            crypto = crypto,
        ).loginAndLoadProfile(TwCredentials(udid, viewerId, shortUdid))
        assertEquals(GameLoginResult.NetworkFailure("台服服务器网络请求失败：offline"), networkResult)
        assertEquals(
            "endpoint=check/check_agreement stage=CHECK_AGREEMENT sid_sent=true sid_received=false error=IOException:offline",
            lastGatewayDiagnostic(),
        )
    }

    @Test
    fun `account login registers guest chains target and returns reusable credentials`() = runTest {
        val step = AtomicInteger()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (step.getAndIncrement()) {
                // /tool/check_agreement
                0 -> encryptedResponse(data = mapOf("agreement_ver" to 1004L, "policy_ver" to 2002L), iv = freshIv)
                // /tool/signup：返回新游客 viewer_id / short_udid / sid / required_res_ver
                1 -> encryptedResponse(
                    headers = linkedMapOf(
                        "result_code" to 1L,
                        "viewer_id" to guestViewer,
                        "short_udid" to guestShort,
                        "sid" to "signup-sid",
                        "udid" to newUdid,
                        "required_res_ver" to "00620027",
                    ),
                    data = mapOf("ok" to true),
                    iv = freshIv,
                )
                // 游客 /check/game_start
                2 -> encryptedResponse(data = mapOf("now_tutorial" to false), iv = freshIv)
                // 游客 /load/index
                3 -> encryptedResponse(
                    headers = linkedMapOf("result_code" to 1L, "viewer_id" to guestViewer),
                    data = mapOf("user_name" to "游客", "team_level" to 1L),
                    iv = freshIv,
                )
                // 游客新会话 /check/check_agreement → /check/game_start
                4 -> encryptedResponse(data = mapOf("agreement" to 1L), iv = freshIv)
                5 -> encryptedResponse(data = mapOf("now_tutorial" to false), iv = freshIv)
                // /account/get_by_transition_code
                6 -> encryptedResponse(data = mapOf("now_viewer_id" to guestViewer.toLong()), iv = freshIv)
                // /account/chain_by_transition_code
                7 -> encryptedResponse(
                    data = mapOf("overwritten_viewer_id" to guestViewer, "chained_viewer_id" to targetViewer),
                    iv = freshIv,
                )
                // 目标会话 /check/check_agreement → /check/game_start → /load/index
                8 -> encryptedResponse(data = mapOf("agreement" to 1L), iv = freshIv)
                9 -> encryptedResponse(data = mapOf("now_viewer_id" to targetViewer.toLong()), iv = freshIv)
                10 -> encryptedResponse(
                    headers = linkedMapOf("result_code" to 1L, "viewer_id" to targetViewer),
                    data = mapOf("user_name" to "台服玩家", "team_level" to 379L),
                    iv = freshIv,
                )
                else -> MockResponse().setResponseCode(404)
            }
        }

        val result = accountGateway().loginWithAccount(TwAccountLoginInput(targetViewer, accountPassword))

        assertTrue(result is TwAccountLoginResult.Success)
        val success = result as TwAccountLoginResult.Success
        assertEquals(newUdid, success.credentials.udid)
        assertEquals(targetViewer, success.credentials.viewerId)
        assertEquals(guestShort, success.credentials.shortUdid)
        assertEquals(2222333344L, success.profile.viewerId)
        assertEquals("台服玩家", success.profile.userName)
        assertEquals(379, success.profile.teamLevel)
        assertEquals("6.0.1", success.profile.appVersion)
        assertEquals(11, server.requestCount)

        val requests = List(11) { server.takeRequest() }
        val passwordHash = md5Hex(accountPassword + SALT)

        // 1) 匿名 /tool/check_agreement：PARAM 不带 viewer_id，额外带 UDID 头，RES-VER 为游客初始版本。
        val toolAgreement = requests[0]
        assertEquals("/tool/check_agreement", toolAgreement.path)
        assertEquals(md5Hex("0" + newUdid + SALT), toolAgreement.getHeader("SID"))
        assertEquals("00620001", toolAgreement.getHeader("RES-VER"))
        assertEquals(crypto.encodeUdid(newUdid), toolAgreement.getHeader("UDID"))
        assertEquals("0001", toolAgreement.getHeader("SHORT-UDID")?.substring(0, 4))
        val toolAgreementPacked = crypto.decryptRequestForTest(toolAgreement.body.readByteArray(), freshIv)
        assertEquals(
            paramFor(newUdid, "/tool/check_agreement", toolAgreementPacked, ""),
            toolAgreement.getHeader("PARAM"),
        )
        val toolAgreementPayload = codec.decode(toolAgreementPacked) as Map<*, *>
        assertEquals("1", toolAgreementPayload["tw_server_id"])
        assertEquals("0", crypto.decryptViewerIdForTest(toolAgreementPayload["viewer_id"] as String, freshIv))

        // 2) 匿名 /tool/signup：带 agreement_ver / policy_ver 与 carrier。
        val signup = requests[1]
        assertEquals("/tool/signup", signup.path)
        assertEquals(crypto.encodeUdid(newUdid), signup.getHeader("UDID"))
        val signupPacked = crypto.decryptRequestForTest(signup.body.readByteArray(), freshIv)
        assertEquals(paramFor(newUdid, "/tool/signup", signupPacked, ""), signup.getHeader("PARAM"))
        val signupPayload = codec.decode(signupPacked) as Map<*, *>
        assertEquals("HUAWEI", signupPayload["carrier"])
        assertEquals(1004L, signupPayload["agreement_ver"])
        assertEquals(2002L, signupPayload["policy_ver"])
        assertEquals("1", signupPayload["tw_server_id"])

        // 3) 游客 game_start / load_index 已切到 signup 返回的 signup-sid 与 00620027。
        val guestGameStart = requests[2]
        assertEquals("/check/game_start", guestGameStart.path)
        assertEquals(md5Hex("signup-sid" + SALT), guestGameStart.getHeader("SID"))
        assertEquals("00620027", guestGameStart.getHeader("RES-VER"))
        assertTrue(guestGameStart.getHeader("UDID") == null)
        val guestGameStartPayload = codec.decode(crypto.decryptRequestForTest(guestGameStart.body.readByteArray(), freshIv)) as Map<*, *>
        assertEquals(guestViewer, crypto.decryptViewerIdForTest(guestGameStartPayload["viewer_id"] as String, freshIv))
        val guestLoad = requests[3]
        assertEquals("/load/index", guestLoad.path)
        val guestLoadPayload = codec.decode(crypto.decryptRequestForTest(guestLoad.body.readByteArray(), freshIv)) as Map<*, *>
        assertEquals("Android", guestLoadPayload["carrier"])
        assertEquals(guestViewer, crypto.decryptViewerIdForTest(guestLoadPayload["viewer_id"] as String, freshIv))

        // 4) 游客新会话：SID 重新按 md5(viewer_id + udid + SALT) 初始化。
        val guestAgreement = requests[4]
        assertEquals("/check/check_agreement", guestAgreement.path)
        assertEquals(md5Hex(guestViewer + newUdid + SALT), guestAgreement.getHeader("SID"))
        assertEquals("00620027", guestAgreement.getHeader("RES-VER"))
        assertEquals("/check/game_start", requests[5].path)

        // 5) 引继：input_viewer_id 为数字，password 为 md5(明文 + SALT)，connect_type=4。
        val query = requests[6]
        assertEquals("/account/get_by_transition_code", query.path)
        assertEquals(md5Hex(guestViewer + newUdid + SALT), query.getHeader("SID"))
        val queryPacked = crypto.decryptRequestForTest(query.body.readByteArray(), freshIv)
        assertEquals(paramFor(newUdid, "/account/get_by_transition_code", queryPacked, guestViewer), query.getHeader("PARAM"))
        val queryPayload = codec.decode(queryPacked) as Map<*, *>
        assertEquals(2222333344L, queryPayload["input_viewer_id"])
        assertEquals(passwordHash, queryPayload["password"])
        assertEquals("1", queryPayload["tw_server_id"])
        assertEquals(guestViewer, crypto.decryptViewerIdForTest(queryPayload["viewer_id"] as String, freshIv))

        val chain = requests[7]
        assertEquals("/account/chain_by_transition_code", chain.path)
        val chainPacked = crypto.decryptRequestForTest(chain.body.readByteArray(), freshIv)
        val chainPayload = codec.decode(chainPacked) as Map<*, *>
        assertEquals(2222333344L, chainPayload["input_viewer_id"])
        assertEquals(passwordHash, chainPayload["password"])
        assertEquals(4L, chainPayload["connect_type"])
        assertEquals("1", chainPayload["tw_server_id"])

        // 6) 目标账号重新登录：SID 按目标 viewer_id 重新初始化，回包 viewer_id 必须与目标一致。
        val targetAgreement = requests[8]
        assertEquals("/check/check_agreement", targetAgreement.path)
        assertEquals(md5Hex(targetViewer + newUdid + SALT), targetAgreement.getHeader("SID"))
        assertEquals("00620027", targetAgreement.getHeader("RES-VER"))
        val targetAgreementPayload = codec.decode(crypto.decryptRequestForTest(targetAgreement.body.readByteArray(), freshIv)) as Map<*, *>
        assertEquals(targetViewer, crypto.decryptViewerIdForTest(targetAgreementPayload["viewer_id"] as String, freshIv))
        val targetGameStart = requests[9]
        assertEquals("/check/game_start", targetGameStart.path)
        assertEquals(md5Hex(targetViewer + newUdid + SALT), targetGameStart.getHeader("SID"))
        val targetLoad = requests[10]
        assertEquals("/load/index", targetLoad.path)
        val targetLoadPacked = crypto.decryptRequestForTest(targetLoad.body.readByteArray(), freshIv)
        assertEquals(paramFor(newUdid, "/load/index", targetLoadPacked, targetViewer), targetLoad.getHeader("PARAM"))

        // 日志不得出现三要素、玩家 ID、密码或其 hash。
        val log = AppLogger.snapshot().decodeToString()
        for (secret in listOf(newUdid, guestViewer, guestShort, targetViewer, accountPassword, passwordHash)) {
            assertFalse("log leaked $secret", log.contains(secret))
        }
    }

    @Test
    fun `account login reports wrong transition code without leaking secrets`() = runTest {
        val step = AtomicInteger()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (step.getAndIncrement()) {
                0 -> encryptedResponse(data = mapOf("agreement_ver" to 1004L, "policy_ver" to 2002L), iv = freshIv)
                1 -> encryptedResponse(
                    headers = linkedMapOf(
                        "result_code" to 1L,
                        "viewer_id" to guestViewer,
                        "short_udid" to guestShort,
                        "sid" to "signup-sid",
                        "required_res_ver" to "00620027",
                    ),
                    data = mapOf("ok" to true),
                    iv = freshIv,
                )
                2 -> encryptedResponse(data = mapOf("now_tutorial" to false), iv = freshIv)
                3 -> encryptedResponse(headers = linkedMapOf("result_code" to 1L, "viewer_id" to guestViewer), data = mapOf("ok" to true), iv = freshIv)
                4 -> encryptedResponse(data = mapOf("agreement" to 1L), iv = freshIv)
                5 -> encryptedResponse(data = mapOf("now_tutorial" to false), iv = freshIv)
                6 -> encryptedResponse(headers = linkedMapOf("result_code" to 205L), data = mapOf("ok" to false), iv = freshIv)
                else -> MockResponse().setResponseCode(404)
            }
        }

        val result = accountGateway().loginWithAccount(TwAccountLoginInput(targetViewer, accountPassword))

        assertEquals(
            TwAccountLoginResult.Rejected("玩家 ID 或引继密码不正确，或账号状态异常（result_code=205）"),
            result,
        )
        assertEquals(7, server.requestCount)
        val log = AppLogger.snapshot().decodeToString()
        for (secret in listOf(newUdid, accountPassword, md5Hex(accountPassword + SALT), targetViewer)) {
            assertFalse("log leaked $secret", log.contains(secret))
        }
        assertFalse(result.toString().contains(accountPassword))
    }

    @Test
    fun `account login validates viewer id and password before any request`() = runTest {
        assertEquals(
            TwAccountLoginResult.Rejected("玩家 ID 应为 6-12 位数字"),
            accountGateway().loginWithAccount(TwAccountLoginInput("abc", accountPassword)),
        )
        assertEquals(
            TwAccountLoginResult.Rejected("请输入引继密码"),
            accountGateway().loginWithAccount(TwAccountLoginInput(targetViewer, "")),
        )
        assertEquals(0, server.requestCount)
    }

    private fun accountGateway(): TwGameProtocolGateway = TwGameProtocolGateway(
        client = OkHttpClient.Builder().retryOnConnectionFailure(false).build(),
        apiRoot = server.url("/"),
        profile = profile(),
        codec = codec,
        crypto = crypto,
        udidGenerator = { newUdid },
    )

    private fun paramFor(targetUdid: String, apiUrl: String, packed: ByteArray, viewerPart: String): String =
        sha1Hex(targetUdid + apiUrl + Base64.getEncoder().encodeToString(packed) + viewerPart)

    private fun loginDispatcher() = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
            "/check/check_agreement" -> encryptedResponse(data = mapOf("agreement" to 1L))
            "/check/game_start" -> encryptedResponse(data = mapOf("now_tutorial" to false))
            "/load/index" -> encryptedResponse(
                headers = linkedMapOf("result_code" to 1L, "viewer_id" to viewerId, "short_udid" to shortUdid),
                data = mapOf("user_name" to "台服玩家", "team_level" to 60L),
            )
            else -> MockResponse().setResponseCode(404)
        }
    }

    private fun gateway(): TwGameProtocolGateway = TwGameProtocolGateway(
        client = OkHttpClient.Builder().retryOnConnectionFailure(false).build(),
        apiRoot = server.url("/"),
        profile = profile(),
        codec = codec,
        crypto = crypto,
    )

    private fun profile() = GameProtocolProfile(
        appVersion = "6.0.1",
        headers = TwGameGatewayFactory.REQUEST_HEADERS + ("DEVICE-ID" to "0".repeat(32)),
    )

    private fun encryptedResponse(
        data: Map<String, Any?>?,
        headers: Map<String, Any?> = linkedMapOf("result_code" to 1L),
        iv: ByteArray = this.iv,
    ): MockResponse {
        val envelope = linkedMapOf<String, Any?>("data_headers" to headers, "data" to data)
        val encrypted = crypto.encryptResponseForTest(codec.encode(envelope), responseKey, iv)
        return MockResponse().setBody(Buffer().write(encrypted))
    }

    private fun paramFor(apiUrl: String, packed: ByteArray): String = sha1Hex(
        udid + apiUrl + Base64.getEncoder().encodeToString(packed) + viewerId,
    )

    private fun lastGatewayDiagnostic(): String = AppLogger.snapshot().decodeToString().lineSequence()
        .last { " TwGameProtocol: " in it }
        .substringAfter(" TwGameProtocol: ")

    private fun md5Hex(value: String): String = MessageDigest.getInstance("MD5")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { byte -> "%02x".format(byte) }

    private fun sha1Hex(value: String): String = MessageDigest.getInstance("SHA-1")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { byte -> "%02x".format(byte) }

    private class FixedSecureRandom : SecureRandom() {
        override fun nextInt(bound: Int): Int = 0
    }

    private companion object {
        const val SALT = "r!I@nt8e5i="
    }
}
