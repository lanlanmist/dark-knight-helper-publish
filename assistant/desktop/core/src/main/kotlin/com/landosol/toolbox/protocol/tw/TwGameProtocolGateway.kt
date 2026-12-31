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
import java.util.UUID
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
 * - 账号引继登录：新 udid 游客注册（/tool/check_agreement → /tool/signup）→ /account/get_by_transition_code
 *   → /account/chain_by_transition_code → 目标账号重新登录校验，输出可保存的三要素；
 * - `/load/index` 回包 viewer_id 与候选不一致或 result_code=501 → 凭证不匹配；
 * - 响应解密/解包失败 → 典型 udid / short_udid 不匹配信号，按拒绝处理；
 * - 请求头 SID / PARAM / SHORT-UDID 每请求按协议算法更新，非白名单诊断日志绝不包含三要素、密码或玩家 ID。
 */
class TwGameProtocolGateway(
    private val client: OkHttpClient,
    private val apiRoot: HttpUrl,
    private val profile: GameProtocolProfile,
    private val codec: MessagePackCodec = MessagePackCodec(),
    private val crypto: TwGameProtocolCrypto = TwGameProtocolCrypto(),
    private val udidGenerator: () -> String = { UUID.randomUUID().toString() },
) : TwGameGateway, TwAccountLoginGateway {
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
        val state = newState(udid, iv, viewerId, shortUdid, LOGIN_RES_VER)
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
            val detail = failure.message.orEmpty().replace('\n', ' ').take(MAX_NETWORK_DETAIL_LENGTH)
            GameLoginResult.NetworkFailure(
                if (detail.isBlank()) "台服服务器网络请求失败" else "台服服务器网络请求失败：$detail",
            )
        } catch (failure: Throwable) {
            if (failure is CancellationException || failure is Error) throw failure
            GameLoginResult.ProtocolFailure(
                failure.message.orEmpty().ifBlank { "台服服务器响应无法解析" }.take(MAX_MESSAGE_LENGTH),
            )
        }
    }

    override suspend fun loginWithAccount(input: TwAccountLoginInput): TwAccountLoginResult = withContext(Dispatchers.IO) {
        val targetViewerId = input.viewerId.trim()
        val password = input.password
        if (!VIEWER_ID_PATTERN.matches(targetViewerId) || (targetViewerId.toLongOrNull() ?: 0L) <= 0L) {
            return@withContext TwAccountLoginResult.Rejected("玩家 ID 应为 6-12 位数字")
        }
        if (password.isEmpty()) return@withContext TwAccountLoginResult.Rejected("请输入引继密码")
        if (password.length > MAX_PASSWORD_LENGTH) return@withContext TwAccountLoginResult.Rejected("引继密码长度超出限制")
        val udid = normalizeUdidOrNull(udidGenerator())
            ?: return@withContext TwAccountLoginResult.ProtocolFailure("台服 udid 生成失败")
        val iv = try {
            crypto.ivFor(udid)
        } catch (failure: IllegalArgumentException) {
            return@withContext TwAccountLoginResult.ProtocolFailure("台服 udid 格式不正确")
        }
        try {
            // 1) 新 udid 游客注册：/tool/* 是匿名接口，PARAM 不带 viewer_id，并需要 UDID 头。
            val guest = newState(udid, iv, "0", "0", GUEST_RES_VER)
            val toolAgreement = callApi(
                guest,
                "/tool/check_agreement",
                Stage.TOOL_CHECK_AGREEMENT,
                linkedMapOf("tw_server_id" to "1"),
                anonymous = true,
            )
            requireLoginSuccess(toolAgreement, Stage.TOOL_CHECK_AGREEMENT, "/tool/check_agreement")
            val agreementData = toolAgreement.data ?: emptyMap()
            val agreementVer = agreementData.long("agreement_ver") ?: DEFAULT_AGREEMENT_VER
            val policyVer = agreementData.long("policy_ver") ?: DEFAULT_POLICY_VER
            val signup = callApi(
                guest,
                "/tool/signup",
                Stage.TOOL_SIGNUP,
                linkedMapOf(
                    "carrier" to "HUAWEI",
                    "agreement_ver" to agreementVer,
                    "policy_ver" to policyVer,
                    "tw_server_id" to "1",
                ),
                anonymous = true,
            )
            requireLoginSuccess(signup, Stage.TOOL_SIGNUP, "/tool/signup")
            if (guest.viewerId == "0" || guest.shortUdid == "0") {
                throw GameApiFailure(Stage.TOOL_SIGNUP, "台服游客注册未返回有效凭据")
            }
            val guestViewerId = guest.viewerId
            val guestShortUdid = guest.shortUdid
            val guestGameStart = callApi(guest, "/check/game_start", Stage.GAME_START, linkedMapOf("tw_server_id" to "1"))
            requireLoginSuccess(guestGameStart, Stage.GAME_START, "/check/game_start")
            val guestLoad = callApi(
                guest,
                "/load/index",
                Stage.LOAD_INDEX,
                linkedMapOf("carrier" to "Android", "tw_server_id" to "1"),
            )
            requireLoginSuccess(guestLoad, Stage.LOAD_INDEX, "/load/index")
            // 2) 游客新会话：初始 SID 重新按 md5(viewer_id + udid + SALT) 计算，RES-VER 用当前版本。
            val guestSession = freshSession(guest, guestViewerId, guestShortUdid)
            val guestAgreement = callApi(guestSession, "/check/check_agreement", Stage.CHECK_AGREEMENT, linkedMapOf("tw_server_id" to "1"))
            requireLoginSuccess(guestAgreement, Stage.CHECK_AGREEMENT, "/check/check_agreement")
            val guestGameStartAgain = callApi(guestSession, "/check/game_start", Stage.GAME_START, linkedMapOf("tw_server_id" to "1"))
            requireLoginSuccess(guestGameStartAgain, Stage.GAME_START, "/check/game_start")
            // 3) 引继目标账号：密码字段是 md5(明文密码 + SALT)。
            val transitionFields = linkedMapOf<String, Any?>(
                "input_viewer_id" to targetViewerId.toLong(),
                "password" to md5Hex(password + SALT),
            )
            val query = callApi(
                guestSession,
                "/account/get_by_transition_code",
                Stage.ACCOUNT_GET_TRANSITION,
                LinkedHashMap(transitionFields).apply { put("tw_server_id", "1") },
            )
            requireLoginSuccess(query, Stage.ACCOUNT_GET_TRANSITION, "/account/get_by_transition_code")
            val chain = callApi(
                guestSession,
                "/account/chain_by_transition_code",
                Stage.ACCOUNT_CHAIN_TRANSITION,
                LinkedHashMap<String, Any?>().apply {
                    putAll(transitionFields)
                    put("connect_type", 4L)
                    put("tw_server_id", "1")
                },
            )
            requireLoginSuccess(chain, Stage.ACCOUNT_CHAIN_TRANSITION, "/account/chain_by_transition_code")
            // 4) 目标账号重新登录校验：同 udid / short_udid，SID 按目标 viewer_id 重新初始化。
            val target = freshSession(guestSession, targetViewerId, guestShortUdid)
            val targetAgreement = callApi(target, "/check/check_agreement", Stage.CHECK_AGREEMENT, linkedMapOf("tw_server_id" to "1"))
            requireLoginSuccess(targetAgreement, Stage.CHECK_AGREEMENT, "/check/check_agreement")
            val targetGameStart = callApi(target, "/check/game_start", Stage.GAME_START, linkedMapOf("tw_server_id" to "1"))
            requireLoginSuccess(targetGameStart, Stage.GAME_START, "/check/game_start")
            val nowViewer = targetGameStart.data?.string("now_viewer_id")?.trim().orEmpty()
            if (nowViewer.isNotEmpty() && nowViewer != targetViewerId) {
                throw GameApiFailure(Stage.GAME_START, "引继后账号校验不一致")
            }
            val load = callApi(
                target,
                "/load/index",
                Stage.LOAD_INDEX,
                linkedMapOf("carrier" to "Android", "tw_server_id" to "1"),
            )
            requireLoginSuccess(load, Stage.LOAD_INDEX, "/load/index")
            val responseViewer = load.headers.string("viewer_id")?.trim().orEmpty()
            if (responseViewer.isNotEmpty() && responseViewer != targetViewerId) {
                throw GameApiFailure(Stage.LOAD_INDEX, "viewer_id 回包不一致")
            }
            val viewerNumeric = targetViewerId.toLongOrNull() ?: error("游戏 UID 缺失")
            val data = load.data ?: emptyMap()
            val user = data.map("user_info") ?: data
            val userName = user.string("user_name")?.takeIf { it.isNotBlank() } ?: "台服玩家"
            val teamLevel = (user.long("team_level") ?: 0L).toInt()
            val accountProfile = GameAccountProfile(viewerNumeric, userName, teamLevel, profile.appVersion)
            TwAccountLoginResult.Success(TwCredentials(udid, targetViewerId, target.shortUdid), accountProfile)
        } catch (failure: GameApiFailure) {
            val message = failure.message.orEmpty().ifBlank { "台服服务器拒绝请求" }.take(MAX_MESSAGE_LENGTH)
            if (message.contains("维护")) TwAccountLoginResult.Maintenance(message) else TwAccountLoginResult.Rejected(message)
        } catch (failure: IOException) {
            val detail = failure.message.orEmpty().replace('\n', ' ').take(MAX_NETWORK_DETAIL_LENGTH)
            TwAccountLoginResult.NetworkFailure(
                if (detail.isBlank()) "台服服务器网络请求失败" else "台服服务器网络请求失败：$detail",
            )
        } catch (failure: Throwable) {
            if (failure is CancellationException || failure is Error) throw failure
            TwAccountLoginResult.ProtocolFailure(
                failure.message.orEmpty().ifBlank { "台服服务器响应无法解析" }.take(MAX_MESSAGE_LENGTH),
            )
        }
    }

    private fun newState(
        udid: String,
        iv: ByteArray,
        viewerId: String,
        shortUdid: String,
        resVer: String,
    ): ClientState = ClientState(
        udid = udid,
        viewerId = viewerId,
        shortUdid = shortUdid,
        iv = iv,
        headers = profile.headers.toMutableMap().apply {
            remove("Content-Length")
            remove("SID")
            remove("PARAM")
            remove("SHORT-UDID")
            remove("UDID")
            put("DEVICE-ID", get("DEVICE-ID")?.takeIf { it.isNotBlank() } ?: crypto.createDeviceId())
            put("RES-VER", resVer)
        },
        sid = md5Hex(viewerId + udid + SALT),
    )

    private fun freshSession(template: ClientState, viewerId: String, shortUdid: String): ClientState = ClientState(
        udid = template.udid,
        viewerId = viewerId,
        shortUdid = shortUdid,
        iv = template.iv,
        headers = template.headers.toMutableMap().apply { put("RES-VER", LOGIN_RES_VER) },
        sid = md5Hex(viewerId + template.udid + SALT),
    )

    private fun requireLoginSuccess(response: TwResponse, stage: Stage, apiUrl: String) {
        val code = response.headers.long("result_code")
        if (code == 1L) return
        val message = when {
            stage == Stage.LOAD_INDEX && code == 501L -> "viewer_id 与 udid 不匹配（result_code=501）"
            stage == Stage.LOAD_INDEX && code == 209L -> "台服会话无效（result_code=209）"
            stage == Stage.TOOL_CHECK_AGREEMENT || stage == Stage.TOOL_SIGNUP ->
                "台服游客账号注册失败（$apiUrl result_code=${code ?: "缺失"}）"
            stage == Stage.ACCOUNT_GET_TRANSITION || stage == Stage.ACCOUNT_CHAIN_TRANSITION ->
                "玩家 ID 或引继密码不正确，或账号状态异常（result_code=${code ?: "缺失"}）"
            else -> "$apiUrl result_code=${code ?: "缺失"}（凭证组合或账号状态异常）"
        }
        throw GameApiFailure(stage, message)
    }

    private fun callApi(
        state: ClientState,
        apiUrl: String,
        stage: Stage,
        fields: LinkedHashMap<String, Any?>,
        anonymous: Boolean = false,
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
            sha1Hex(state.udid + apiUrl + Base64.getEncoder().encodeToString(packed) + if (anonymous) "" else state.viewerId),
        )
        builder.header("SHORT-UDID", crypto.encodeShortUdid(state.shortUdid))
        // 匿名 /tool/* 接口（游客注册）额外携带 UDID 头。
        if (anonymous) builder.header("UDID", crypto.encodeUdid(state.udid))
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
        updateState(state, sid, headers.string("viewer_id"), headers.string("required_res_ver"), headers.string("short_udid"))
        TwResponse(headers, root.map("data"))
    }

    private fun updateState(state: ClientState, sid: String?, viewerId: String?, requiredResVer: String?, shortUdid: String?) {
        sid?.takeIf(String::isNotBlank)?.let { state.sid = md5Hex(it + SALT) }
        viewerId?.trim()?.takeIf { it.isNotEmpty() && it.toLongOrNull() != 0L }?.let { state.viewerId = it }
        shortUdid?.trim()?.takeIf { it.isNotEmpty() && it != "0" }?.let { state.shortUdid = it }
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
            // 网络异常常见于代理/直连不通：记录异常类型与简述便于定位，绝不记录请求体或凭据。
            val errorDetail = failure.message.orEmpty().replace('\n', ' ').take(MAX_DIAGNOSTIC_ERROR_LENGTH)
            AppLogger.w("TwGameProtocol", buildString {
                append("endpoint=$endpoint stage=$stage")
                diagnostic.httpStatus?.let { append(" http_status=$it") }
                diagnostic.resultCode?.let { append(" result_code=$it") }
                append(" sid_sent=${diagnostic.sidSent} sid_received=${diagnostic.sidReceived}")
                append(" error=${failure.javaClass.simpleName}")
                if (errorDetail.isNotBlank()) append(":$errorDetail")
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
        var shortUdid: String,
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
        TOOL_CHECK_AGREEMENT,
        TOOL_SIGNUP,
        CHECK_AGREEMENT,
        GAME_START,
        LOAD_INDEX,
        ACCOUNT_GET_TRANSITION,
        ACCOUNT_CHAIN_TRANSITION,
        SESSION_REQUEST,
    }

    private companion object {
        const val SALT = "r!I@nt8e5i="
        const val GUEST_RES_VER = "00620001"
        const val LOGIN_RES_VER = "00620027"
        const val DEFAULT_AGREEMENT_VER = 1004L
        const val DEFAULT_POLICY_VER = 2002L
        const val MAX_PASSWORD_LENGTH = 512
        val VIEWER_ID_PATTERN = Regex("\\d{6,12}")
        val LOGGED_ENDPOINTS = setOf(
            "tool/check_agreement",
            "tool/signup",
            "check/check_agreement",
            "check/game_start",
            "load/index",
            "account/get_by_transition_code",
            "account/chain_by_transition_code",
            "labyrinth/top",
            "labyrinth/enter",
            "labyrinth/resume",
            "labyrinth/retire",
        )
        val BINARY_MEDIA_TYPE = "application/octet-stream".toMediaType()
        const val MAX_MESSAGE_LENGTH = 200
        const val MAX_NETWORK_DETAIL_LENGTH = 80
        const val MAX_DIAGNOSTIC_ERROR_LENGTH = 160
    }
}

private fun sessionRejectionMessage(code: Long?): String = when (code) {
    209L -> "台服会话无效（result_code=209）"
    501L -> "viewer_id 与 udid 不匹配（result_code=501）"
    else -> "台服服务器拒绝请求（result_code=${code ?: "缺失"}）"
}

/** 把 32 位 hex 或带连字符的 UUID 统一成小写 36 位 UUID；格式不对返回 null。 */
private fun normalizeUdidOrNull(raw: String): String? {
    val compact = raw.trim().lowercase().replace("-", "")
    if (!UUID_COMPACT_PATTERN.matches(compact)) return null
    return "${compact.substring(0, 8)}-${compact.substring(8, 12)}-${compact.substring(12, 16)}-${compact.substring(16, 20)}-${compact.substring(20)}"
}

private val UUID_COMPACT_PATTERN = Regex("[0-9a-f]{32}")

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
