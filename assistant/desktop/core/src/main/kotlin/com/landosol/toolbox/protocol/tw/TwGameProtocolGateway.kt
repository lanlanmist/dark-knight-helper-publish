package com.landosol.toolbox.protocol.tw

import com.landosol.toolbox.core.logging.AppLogger
import com.landosol.toolbox.protocol.bilibili.BilibiliGameSession
import com.landosol.toolbox.protocol.bilibili.GameAccountProfile
import com.landosol.toolbox.protocol.bilibili.GameLoginResult
import com.landosol.toolbox.protocol.bilibili.GameProtocolProfile
import com.landosol.toolbox.protocol.bilibili.GameSessionResult
import com.landosol.toolbox.protocol.bilibili.MessagePackCodec
import java.io.IOException
import java.security.MessageDigest
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * 台服（So-net）协议网关，移植自 docs/tw-credential-extraction-guide.md 的 verify_cred.py：
 * - 登录序列：`/check/check_agreement` → `/check/game_start` → `/load/index`，三条均要求 result_code=1；
 * - `/load/index` 回包 viewer_id 与候选不一致或 result_code=501 → 凭证不匹配；
 * - 响应解密/解包失败 → 典型 udid / short_udid 不匹配信号，按拒绝处理；
 * - 请求头 SID / PARAM / SHORT-UDID 每请求按协议算法更新，非白名单诊断日志绝不包含三要素。
 */
class TwGameProtocolGateway(
    private val client: OkHttpClient,
    private val apiRoot: HttpUrl,
    private val profile: GameProtocolProfile,
    private val codec: MessagePackCodec = MessagePackCodec(),
    private val crypto: TwGameProtocolCrypto = TwGameProtocolCrypto(),
) : TwGameGateway {
    override suspend fun loginAndLoadProfile(credentials: TwCredentials): GameLoginResult = withContext(Dispatchers.IO) {
        val udid = credentials.udid.trim().lowercase()
        val viewerId = credentials.viewerId.trim()
        val shortUdid = credentials.shortUdid.trim()
        if (udid.isEmpty() || viewerId.isEmpty() || shortUdid.isEmpty()) {
            return@withContext GameLoginResult.Rejected("台服三要素不完整")
        }
        val iv = try {
            crypto.ivFor(udid)
        } catch (failure: IllegalArgumentException) {
            return@withContext GameLoginResult.Rejected("台服 udid 格式不正确")
        }
        val state = ClientState(
            udid = udid,
            viewerId = viewerId,
            shortUdid = shortUdid,
            iv = iv,
            headers = profile.headers.toMutableMap().apply {
                remove("Content-Length")
                remove("SID")
                remove("PARAM")
                remove("SHORT-UDID")
                put("DEVICE-ID", get("DEVICE-ID")?.takeIf { it.isNotBlank() } ?: crypto.createDeviceId())
            },
            sid = md5Hex(viewerId + udid + SALT),
        )
        try {
            val agreement = callApi(state, "/check/check_agreement", Stage.CHECK_AGREEMENT, linkedMapOf("tw_server_id" to "1"))
            requireLoginSuccess(agreement, Stage.CHECK_AGREEMENT, "/check/check_agreement")
            val gameStart = callApi(state, "/check/game_start", Stage.GAME_START, linkedMapOf("tw_server_id" to "1"))
            requireLoginSuccess(gameStart, Stage.GAME_START, "/check/game_start")
            val load = callApi(
                state,
                "/load/index",
                Stage.LOAD_INDEX,
                linkedMapOf("carrier" to "Android", "tw_server_id" to "1"),
            )
            requireLoginSuccess(load, Stage.LOAD_INDEX, "/load/index")
            val responseViewer = load.headers.string("viewer_id")?.trim().orEmpty()
            if (responseViewer.isNotEmpty() && responseViewer != viewerId) {
                throw GameApiFailure(Stage.LOAD_INDEX, "viewer_id 回包不一致")
            }
            val viewerNumeric = viewerId.toLongOrNull() ?: error("游戏 UID 缺失")
            val data = load.data ?: emptyMap()
            val user = data.map("user_info") ?: data
            val userName = user.string("user_name")?.takeIf { it.isNotBlank() } ?: "台服玩家"
            val teamLevel = (user.long("team_level") ?: 0L).toInt()
            val accountProfile = GameAccountProfile(viewerNumeric, userName, teamLevel, profile.appVersion)
            GameLoginResult.Success(accountProfile, TwSession(state, accountProfile))
        } catch (failure: GameApiFailure) {
            val message = failure.message.orEmpty().ifBlank { "台服服务器拒绝请求" }.take(MAX_MESSAGE_LENGTH)
            if (message.contains("维护")) GameLoginResult.Maintenance(message) else GameLoginResult.Rejected(message)
        } catch (failure: IOException) {
            GameLoginResult.NetworkFailure("台服服务器网络请求失败")
        } catch (failure: Throwable) {
            if (failure is CancellationException || failure is Error) throw failure
            GameLoginResult.ProtocolFailure(
                failure.message.orEmpty().ifBlank { "台服服务器响应无法解析" }.take(MAX_MESSAGE_LENGTH),
            )
        }
    }

    private fun requireLoginSuccess(response: TwResponse, stage: Stage, apiUrl: String) {
        val code = response.headers.long("result_code")
        if (code == 1L) return
        val message = when {
            stage == Stage.LOAD_INDEX && code == 501L -> "viewer_id 与 udid 不匹配（result_code=501）"
            stage == Stage.LOAD_INDEX && code == 209L -> "台服会话无效（result_code=209）"
            else -> "$apiUrl result_code=${code ?: "缺失"}（凭证组合或账号状态异常）"
        }
        throw GameApiFailure(stage, message)
    }

    private fun callApi(
        state: ClientState,
        apiUrl: String,
        stage: Stage,
        fields: LinkedHashMap<String, Any?>,
    ): TwResponse = withRequestDiagnostics(apiUrl, stage) { diagnostic ->
        val key = crypto.createKey()
        val requestMap = LinkedHashMap<String, Any?>(fields.size + 1).apply {
            putAll(fields)
            put("viewer_id", crypto.encryptViewerId(state.viewerId, key, state.iv))
        }
        val packed = codec.encode(requestMap)
        val crypted = crypto.encryptRequest(packed, key, state.iv)
        val url = apiRoot.resolve(apiUrl) ?: error("无效的台服服务器地址")
        val builder = Request.Builder().url(url).post(crypted.toRequestBody(BINARY_MEDIA_TYPE))
        state.headers.forEach { (name, value) ->
            // 与 Bilibili 网关一致：交给 OkHttp 透明处理 gzip 解压。
            if (!name.equals("Accept-Encoding", ignoreCase = true)) builder.header(name, value)
        }
        builder.header("SID", state.sid)
        builder.header(
            "PARAM",
            sha1Hex(state.udid + apiUrl + Base64.getEncoder().encodeToString(packed) + state.viewerId),
        )
        builder.header("SHORT-UDID", crypto.encodeShortUdid(state.shortUdid))
        val request = builder.build()
        diagnostic.sidSent = request.header("SID") != null
        val responseBytes: ByteArray
        client.newCall(request).execute().use { response ->
            diagnostic.httpStatus = response.code
            if (response.code != 200) {
                throw GameApiFailure(stage, "台服服务器返回 HTTP ${response.code}")
            }
            responseBytes = response.body?.bytes() ?: throw IOException("Empty response")
        }
        val root = try {
            codec.decode(crypto.decryptResponse(responseBytes, state.iv)).asMap()
        } catch (failure: Exception) {
            // udid 或 short_udid 与账号不匹配的典型信号：响应解不开。
            throw GameApiFailure(stage, "响应解密失败（udid/short_udid 不匹配）")
        }
        val headers = root.map("data_headers") ?: emptyMap()
        diagnostic.resultCode = headers.long("result_code")
        val sid = headers.string("sid")
        diagnostic.sidReceived = diagnostic.sidReceived || !sid.isNullOrBlank()
        updateState(state, sid, headers.string("viewer_id"), headers.string("required_res_ver"))
        TwResponse(headers, root.map("data"))
    }

    private fun updateState(state: ClientState, sid: String?, viewerId: String?, requiredResVer: String?) {
        sid?.takeIf(String::isNotBlank)?.let { state.sid = md5Hex(it + SALT) }
        viewerId?.trim()?.takeIf { it.isNotEmpty() && it.toLongOrNull() != 0L }?.let { state.viewerId = it }
        requiredResVer?.takeIf(String::isNotBlank)?.let { state.headers["RES-VER"] = it }
    }

    private inline fun <T> withRequestDiagnostics(
        apiUrl: String,
        stage: Stage,
        request: (RequestDiagnostic) -> T,
    ): T {
        val diagnostic = RequestDiagnostic()
        try {
            return request(diagnostic)
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            val endpoint = apiUrl.trimStart('/').substringBefore('?').takeIf { it in LOGGED_ENDPOINTS } ?: "<unknown>"
            AppLogger.w("TwGameProtocol", buildString {
                append("endpoint=$endpoint stage=$stage")
                diagnostic.httpStatus?.let { append(" http_status=$it") }
                diagnostic.resultCode?.let { append(" result_code=$it") }
                append(" sid_sent=${diagnostic.sidSent} sid_received=${diagnostic.sidReceived}")
            })
            throw failure
        }
    }

    private inner class TwSession(
        private val state: ClientState,
        override val profile: GameAccountProfile,
    ) : BilibiliGameSession {
        private val mutex = Mutex()

        override suspend fun request(
            path: String,
            fields: LinkedHashMap<String, Any?>,
        ): GameSessionResult = withContext(Dispatchers.IO) {
            mutex.withLock {
                try {
                    val payload = LinkedHashMap<String, Any?>().apply {
                        putAll(fields)
                        // 台服业务请求同样需要 tw_server_id，缺失时补默认值。
                        if (!containsKey("tw_server_id")) put("tw_server_id", "1")
                    }
                    val apiUrl = "/" + path.trimStart('/')
                    val response = callApi(state, apiUrl, Stage.SESSION_REQUEST, payload)
                    val code = response.headers.long("result_code")
                    if (code != 1L) {
                        throw GameApiFailure(Stage.SESSION_REQUEST, sessionRejectionMessage(code))
                    }
                    val data = response.data ?: emptyMap()
                    GameSessionResult.Success(
                        data.entries.mapNotNull { (key, value) -> (key as? String)?.let { it to value } }.toMap(),
                    )
                } catch (failure: GameApiFailure) {
                    GameSessionResult.Rejected(
                        failure.message.orEmpty().ifBlank { "游戏服务器拒绝请求" }.take(MAX_MESSAGE_LENGTH),
                    )
                } catch (failure: IOException) {
                    val detail = failure.message.orEmpty().take(MAX_NETWORK_DETAIL_LENGTH)
                    GameSessionResult.NetworkFailure(
                        if (detail.isBlank()) "台服服务器网络请求失败" else "台服服务器网络请求失败：$detail",
                    )
                } catch (failure: Throwable) {
                    if (failure is CancellationException || failure is Error) throw failure
                    GameSessionResult.ProtocolFailure(
                        failure.message.orEmpty().ifBlank { "台服服务器响应无法解析" }.take(MAX_MESSAGE_LENGTH),
                    )
                }
            }
        }
    }

    private data class ClientState(
        val udid: String,
        var viewerId: String,
        val shortUdid: String,
        val iv: ByteArray,
        val headers: MutableMap<String, String>,
        var sid: String,
    )

    private class TwResponse(
        val headers: Map<Any?, Any?>,
        val data: Map<Any?, Any?>?,
    )

    private class RequestDiagnostic {
        var httpStatus: Int? = null
        var resultCode: Long? = null
        var sidSent = false
        var sidReceived = false
    }

    private class GameApiFailure(
        val stage: Stage,
        message: String,
    ) : RuntimeException(message)

    private enum class Stage {
        CHECK_AGREEMENT,
        GAME_START,
        LOAD_INDEX,
        SESSION_REQUEST,
    }

    private companion object {
        const val SALT = "r!I@nt8e5i="
        val LOGGED_ENDPOINTS = setOf(
            "check/check_agreement",
            "check/game_start",
            "load/index",
            "labyrinth/top",
            "labyrinth/enter",
            "labyrinth/resume",
            "labyrinth/retire",
        )
        val BINARY_MEDIA_TYPE = "application/octet-stream".toMediaType()
        const val MAX_MESSAGE_LENGTH = 200
        const val MAX_NETWORK_DETAIL_LENGTH = 80
    }
}

private fun sessionRejectionMessage(code: Long?): String = when (code) {
    209L -> "台服会话无效（result_code=209）"
    501L -> "viewer_id 与 udid 不匹配（result_code=501）"
    else -> "台服服务器拒绝请求（result_code=${code ?: "缺失"}）"
}

private fun md5Hex(value: String): String = MessageDigest.getInstance("MD5")
    .digest(value.toByteArray(Charsets.UTF_8))
    .joinToString("") { byte -> "%02x".format(byte) }

private fun sha1Hex(value: String): String = MessageDigest.getInstance("SHA-1")
    .digest(value.toByteArray(Charsets.UTF_8))
    .joinToString("") { byte -> "%02x".format(byte) }

@Suppress("UNCHECKED_CAST")
private fun Any?.asMap(): Map<Any?, Any?> = this as? Map<Any?, Any?> ?: error("Expected MessagePack map")

@Suppress("UNCHECKED_CAST")
private fun Map<Any?, Any?>.map(key: String): Map<Any?, Any?>? = this[key] as? Map<Any?, Any?>

private fun Map<Any?, Any?>.string(key: String): String? = when (val value = this[key]) {
    is String -> value
    is Number -> value.toString()
    else -> null
}

private fun Map<Any?, Any?>.long(key: String): Long? = when (val value = this[key]) {
    is Number -> value.toLong()
    is String -> value.toLongOrNull()
    else -> null
}
