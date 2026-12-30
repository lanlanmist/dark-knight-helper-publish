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
            "endpoint=load/index stage=LOAD_INDEX http_status=200 sid_sent=true sid_received=false",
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
        assertEquals(GameLoginResult.NetworkFailure("台服服务器网络请求失败"), networkResult)
    }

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
