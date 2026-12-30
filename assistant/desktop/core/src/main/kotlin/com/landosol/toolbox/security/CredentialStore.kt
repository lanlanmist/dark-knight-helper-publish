package com.landosol.toolbox.security

class AccountCredentials(
    val loginId: String,
    val password: String,
    /** 台服三要素（udid / viewer_id / short_udid），与国服登录账号 / 密码互斥使用。 */
    val twUdid: String = "",
    val twViewerId: String = "",
    val twShortUdid: String = "",
) {
    val hasTwCredentials: Boolean
        get() = twUdid.isNotEmpty() || twViewerId.isNotEmpty() || twShortUdid.isNotEmpty()

    override fun equals(other: Any?): Boolean =
        other is AccountCredentials && loginId == other.loginId && password == other.password &&
            twUdid == other.twUdid && twViewerId == other.twViewerId && twShortUdid == other.twShortUdid

    override fun hashCode(): Int {
        var result = loginId.hashCode()
        result = 31 * result + password.hashCode()
        result = 31 * result + twUdid.hashCode()
        result = 31 * result + twViewerId.hashCode()
        result = 31 * result + twShortUdid.hashCode()
        return result
    }

    override fun toString(): String = "AccountCredentials(REDACTED)"
}

interface CredentialStore {
    suspend fun save(key: String, credentials: AccountCredentials)
    suspend fun read(key: String): AccountCredentials?
    suspend fun delete(key: String)
}

class InMemoryCredentialStore : CredentialStore {
    private val values = mutableMapOf<String, AccountCredentials>()

    override suspend fun save(key: String, credentials: AccountCredentials) {
        values[key] = AccountCredentials(
            credentials.loginId, credentials.password,
            credentials.twUdid, credentials.twViewerId, credentials.twShortUdid,
        )
    }

    override suspend fun read(key: String): AccountCredentials? = values[key]?.let {
        AccountCredentials(it.loginId, it.password, it.twUdid, it.twViewerId, it.twShortUdid)
    }

    override suspend fun delete(key: String) {
        values.remove(key)
    }
}
