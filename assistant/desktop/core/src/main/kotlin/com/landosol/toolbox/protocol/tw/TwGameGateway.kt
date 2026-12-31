package com.landosol.toolbox.protocol.tw

import com.landosol.toolbox.protocol.bilibili.GameAccountProfile
import com.landosol.toolbox.protocol.bilibili.GameLoginResult

/** 台服三要素（udid / viewer_id / short_udid）。组合起来等同免密登录凭据，toString 必须脱敏。 */
data class TwCredentials(
    val udid: String,
    val viewerId: String,
    val shortUdid: String,
) {
    val isComplete: Boolean
        get() = udid.isNotBlank() && viewerId.isNotBlank() && shortUdid.isNotBlank()

    override fun toString(): String = "TwCredentials(REDACTED)"
}

/** 台服（So-net）游戏服网关：用三要素完成登录序列并产出可复用的协议会话。 */
interface TwGameGateway {
    suspend fun loginAndLoadProfile(credentials: TwCredentials): GameLoginResult
}

/** 台服引继登录输入（玩家 ID + 引继密码）。明文密码等同账号凭据，toString 必须脱敏。 */
data class TwAccountLoginInput(
    val viewerId: String,
    val password: String,
) {
    override fun toString(): String = "TwAccountLoginInput(REDACTED)"
}

/** 台服引继登录结果：成功时返回新生成的三要素与账号资料，不包含密码。 */
sealed interface TwAccountLoginResult {
    data class Success(val credentials: TwCredentials, val profile: GameAccountProfile) : TwAccountLoginResult
    data class Rejected(val message: String) : TwAccountLoginResult
    data class Maintenance(val message: String) : TwAccountLoginResult
    data class NetworkFailure(val message: String) : TwAccountLoginResult
    data class ProtocolFailure(val message: String) : TwAccountLoginResult
}

/** 台服账号引继登录：游客注册新 udid → 引继目标账号 → 重新登录校验，产出可保存的三要素。 */
interface TwAccountLoginGateway {
    suspend fun loginWithAccount(input: TwAccountLoginInput): TwAccountLoginResult
}
