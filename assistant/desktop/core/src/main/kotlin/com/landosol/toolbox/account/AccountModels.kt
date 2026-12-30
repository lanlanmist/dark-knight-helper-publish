package com.landosol.toolbox.account

import com.landosol.toolbox.protocol.bilibili.GameServer

data class NormalizedAccountInput(
    val alias: String,
    val loginId: String,
    val password: String,
    val gameUid: String?,
    val server: GameServer,
    val twUdid: String = "",
    val twViewerId: String = "",
    val twShortUdid: String = "",
)

/**
 * 台服（So-net）账号库凭据：udid / viewer_id / short_udid 三要素。
 * 它不参与国服 SDK 登录，只保存在账号库供台服流程使用，不会改模拟器游戏里的登录账号。
 */
val GameServer.usesTwCredentials: Boolean
    get() = this == GameServer.TW_SONET

private val TW_UDID_COMPACT = Regex("[0-9a-f]{32}")
private val TW_NUMERIC_ID = Regex("\\d{6,12}")

/** 把 32 位 hex 或带连字符的 UUID 统一成小写 36 位 UUID；格式不对返回 null。 */
internal fun normalizeTwUdid(raw: String): String? {
    val compact = raw.trim().lowercase().replace("-", "")
    if (!TW_UDID_COMPACT.matches(compact)) return null
    return "${compact.substring(0, 8)}-${compact.substring(8, 12)}-${compact.substring(12, 16)}-${compact.substring(16, 20)}-${compact.substring(20)}"
}

/**
 * 账号的凭据含义随服务器而变（B 服密码 / 渠道服 access_key），所以换服务器必须重填密码。
 * 台服占位账号不需要国服登录凭据，换入台服时无需重填密码。
 * [savedStorageId] 是账号表里原样存着的值（可能是读不懂的旧值），新建账号时为 null。
 * 编辑界面和仓库写入都用这一个判定，避免两处各写一遍。
 */
fun accountServerChangeRequiresPassword(savedStorageId: String?, selected: GameServer): Boolean =
    selected.requiresGameCredentials && savedStorageId != null && savedStorageId != selected.storageId

/**
 * 账号列表项只带服务器显示名，按显示名反查服务器是否需要登录凭据。
 * 读不懂的显示名按需要凭据处理，避免把旧账号误判为免凭据占位账号。
 */
val AccountListItem.requiresGameCredentials: Boolean
    get() = GameServer.entries.firstOrNull { it.displayName == serverName }?.requiresGameCredentials ?: true

/**
 * 该账号能否执行协议任务（刷开局 / 批量 / 读取开局）。
 * 国服账号用登录凭据；台服账号必须有完整三要素，未配置三要素的占位账号只能使用抓包导入与入口流程。
 */
val AccountListItem.supportsProtocolTasks: Boolean
    get() {
        val server = GameServer.entries.firstOrNull { it.displayName == serverName } ?: return true
        return server.requiresGameCredentials || (server.usesTwCredentials && twCredentialsConfigured)
    }

sealed interface AccountValidationResult {
    data class Valid(val value: NormalizedAccountInput) : AccountValidationResult
    data class Invalid(val message: String) : AccountValidationResult
}

object AccountInputValidator {
    fun validate(
        alias: String,
        loginId: String,
        password: String,
        gameUid: String,
        passwordRequired: Boolean,
        server: GameServer,
        twUdid: String = "",
        twViewerId: String = "",
        twShortUdid: String = "",
    ): AccountValidationResult {
        val normalizedAlias = alias.trim()
        val usesTw = server.usesTwCredentials
        // 台服账号只保存三要素，不混存国服登录账号 / 密码；国服账号不混存台服三要素。
        val normalizedLoginId = if (usesTw) "" else loginId.trim()
        val normalizedUid = gameUid.trim().ifEmpty { null }
        // 渠道服的密码是 access_key，不含空白；粘贴时混入的首尾空白会让游戏服拒绝会话。
        // B 服密码保持原样，不替用户改动。
        val normalizedPassword = when {
            usesTw -> ""
            server.isChannelServer -> password.trim()
            else -> password
        }

        val rawTwUdid = twUdid.trim()
        val rawTwViewerId = twViewerId.trim()
        val rawTwShortUdid = twShortUdid.trim()
        val hasTwInput = rawTwUdid.isNotEmpty() || rawTwViewerId.isNotEmpty() || rawTwShortUdid.isNotEmpty()
        val normalizedTwUdid = if (usesTw) normalizeTwUdid(rawTwUdid).orEmpty() else ""
        val normalizedTwViewerId = if (usesTw) rawTwViewerId else ""
        val normalizedTwShortUdid = if (usesTw) rawTwShortUdid else ""

        val credentialsRequired = server.requiresGameCredentials
        return when {
            normalizedAlias.isEmpty() -> AccountValidationResult.Invalid("请输入账号名称")
            normalizedAlias.length > 40 -> AccountValidationResult.Invalid("账号名称不能超过 40 个字符")
            normalizedAlias.any(Char::isISOControl) -> AccountValidationResult.Invalid("账号名称包含不可用字符")
            credentialsRequired && normalizedLoginId.isEmpty() -> AccountValidationResult.Invalid("请输入登录账号")
            normalizedLoginId.length > 128 -> AccountValidationResult.Invalid("登录账号不能超过 128 个字符")
            normalizedLoginId.any(Char::isISOControl) -> AccountValidationResult.Invalid("登录账号包含不可用字符")
            credentialsRequired && passwordRequired && normalizedPassword.isEmpty() -> AccountValidationResult.Invalid("请输入密码")
            normalizedPassword.length > 512 -> AccountValidationResult.Invalid("密码长度超出限制")
            usesTw && hasTwInput && (rawTwUdid.isEmpty() || rawTwViewerId.isEmpty() || rawTwShortUdid.isEmpty()) ->
                AccountValidationResult.Invalid("台服 udid、viewer_id、short_udid 需同时填写")
            usesTw && hasTwInput && normalizedTwUdid.isEmpty() ->
                AccountValidationResult.Invalid("台服 udid 格式不正确，应为 36 位 UUID")
            usesTw && hasTwInput && !TW_NUMERIC_ID.matches(normalizedTwViewerId) ->
                AccountValidationResult.Invalid("viewer_id 应为 6-12 位数字")
            usesTw && hasTwInput && !TW_NUMERIC_ID.matches(normalizedTwShortUdid) ->
                AccountValidationResult.Invalid("short_udid 应为 6-12 位数字")
            normalizedUid != null && normalizedUid.length > 64 -> AccountValidationResult.Invalid("游戏 UID 不能超过 64 个字符")
            normalizedUid?.any(Char::isISOControl) == true -> AccountValidationResult.Invalid("游戏 UID 包含不可用字符")
            else -> AccountValidationResult.Valid(
                NormalizedAccountInput(
                    alias = normalizedAlias,
                    loginId = normalizedLoginId,
                    password = normalizedPassword,
                    gameUid = normalizedUid,
                    server = server,
                    twUdid = normalizedTwUdid,
                    twViewerId = normalizedTwViewerId,
                    twShortUdid = normalizedTwShortUdid,
                ),
            )
        }
    }
}
