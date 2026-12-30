package com.landosol.toolbox.protocol.tw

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
