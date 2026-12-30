package com.landosol.toolbox.account

import com.landosol.toolbox.core.AppContext
import com.landosol.toolbox.data.local.AccountEntity
import com.landosol.toolbox.data.local.AppDatabase
import com.landosol.toolbox.protocol.bilibili.GameServer
import com.landosol.toolbox.protocol.bilibili.InMemoryGameSessionRegistry
import com.landosol.toolbox.security.AccountCredentials
import com.landosol.toolbox.security.InMemoryCredentialStore
import com.landosol.toolbox.security.InMemorySdkSessionStore
import java.nio.file.Files
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountRepositoryTwCredentialsTest {
    private val udidA = "11111111-2222-4333-8444-555555555555"
    private val udidB = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee"

    private fun twInput(alias: String, udid: String, viewerId: String, shortUdid: String) = NormalizedAccountInput(
        alias = alias,
        loginId = "",
        password = "",
        gameUid = null,
        server = GameServer.TW_SONET,
        twUdid = udid,
        twViewerId = viewerId,
        twShortUdid = shortUdid,
    )

    private suspend fun withRepository(block: suspend (AccountRepository, InMemoryCredentialStore, AppDatabase) -> Unit) {
        val dir = Files.createTempDirectory("tw-account-repo").toFile()
        val db = AppDatabase.create(AppContext(dir))
        try {
            val store = InMemoryCredentialStore()
            val repository = AccountRepository(db, store, InMemorySdkSessionStore(), InMemoryGameSessionRegistry())
            block(repository, store, db)
        } finally {
            db.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun `TW accounts keep their own three-factor credentials and switch as current account`() = runBlocking {
        withRepository { repository, _, _ ->
            val first = repository.create(twInput("台服甲", udidA, "1234567890", "0987654321"))
            val second = repository.create(twInput("台服乙", udidB, "2234567890", "1987654321"))

            // 第一个账号默认选中；切换只改助手账号库的当前账号，不触碰已保存的凭据。
            assertTrue(repository.observeAccounts().first().first { it.id == first }.isSelected)
            repository.select(second)
            val rows = repository.observeAccounts().first()
            assertFalse(rows.first { it.id == first }.isSelected)
            assertTrue(rows.first { it.id == second }.isSelected)

            val material = repository.loadLoginMaterial(first)
            assertEquals("", material.loginId)
            assertEquals("", material.password)
            assertEquals(udidA, material.twUdid)
            assertEquals("1234567890", material.twViewerId)
            assertEquals("0987654321", material.twShortUdid)
            assertTrue(repository.loadEditor(first).hasTwCredentials)
            assertEquals(udidB, repository.loadLoginMaterial(second).twUdid)
        }
    }

    @Test
    fun `editing a TW account keeps stored factors when left blank and replaces them when all three are given`() = runBlocking {
        withRepository { repository, _, _ ->
            val id = repository.create(twInput("台服甲", udidA, "1234567890", "0987654321"))

            repository.update(id, twInput("台服甲改名", "", "", "").copy(gameUid = "900001"))
            val kept = repository.loadLoginMaterial(id)
            assertEquals(udidA, kept.twUdid)
            assertEquals("1234567890", kept.twViewerId)
            assertEquals("0987654321", kept.twShortUdid)
            assertEquals("900001", repository.loadEditor(id).gameUid)

            repository.update(id, twInput("台服甲改名", udidB, "2234567890", "1987654321"))
            val replaced = repository.loadLoginMaterial(id)
            assertEquals(udidB, replaced.twUdid)
            assertEquals("2234567890", replaced.twViewerId)
            assertEquals("1987654321", replaced.twShortUdid)
        }
    }

    @Test
    fun `switching server between CN and TW drops the other server's credentials`() = runBlocking {
        withRepository { repository, store, _ ->
            val id = repository.create(
                NormalizedAccountInput("跨服", "cn-login", "cn-password", null, GameServer.CN_BILIBILI),
            )
            val cnKey = store.read(credentialKeyOf(repository, id))!!

            // 换入台服：不保留国服登录账号 / 密码。
            repository.update(id, twInput("跨服", udidA, "1234567890", "0987654321"))
            val tw = repository.loadLoginMaterial(id)
            assertEquals("", tw.loginId)
            assertEquals("", tw.password)
            assertEquals(udidA, tw.twUdid)
            assertFalse(tw.password == cnKey.password)

            // 换出国服：台服三要素清空，需重新填写密码。
            repository.update(
                id,
                NormalizedAccountInput("跨服", "new-cn-login", "new-cn-password", null, GameServer.CN_BILIBILI),
            )
            val cn = repository.loadLoginMaterial(id)
            assertEquals("new-cn-login", cn.loginId)
            assertEquals("new-cn-password", cn.password)
            assertEquals("", cn.twUdid)
            assertEquals("", cn.twViewerId)
            assertEquals("", cn.twShortUdid)
            assertFalse(repository.loadEditor(id).hasTwCredentials)
        }
    }

    @Test
    fun `legacy TW placeholder without a credential record still loads and can be upgraded`() = runBlocking {
        withRepository { repository, store, db ->
            val accountId = db.accountDao().insert(
                AccountEntity(
                    alias = "旧占位",
                    serverId = GameServer.TW_SONET.storageId,
                    gameUid = null,
                    credentialKey = "synthetic-unused",
                    isSelected = true,
                    createdAt = 1L,
                    updatedAt = 1L,
                ),
            )

            val placeholder = repository.loadLoginMaterial(accountId)
            assertEquals("", placeholder.twUdid)
            assertFalse(placeholder.hasTwCredentials)
            assertFalse(repository.loadEditor(accountId).hasTwCredentials)

            repository.update(accountId, twInput("旧占位", udidA, "1234567890", "0987654321"))
            val upgraded = repository.loadLoginMaterial(accountId)
            assertEquals(AccountCredentials("", "", udidA, "1234567890", "0987654321"),
                store.read(credentialKeyOf(repository, accountId)))
            assertEquals(udidA, upgraded.twUdid)

            // 再次编辑留空保存不会把已升级的凭据清掉。
            repository.update(accountId, twInput("旧占位改名", "", "", ""))
            assertEquals(udidA, repository.loadLoginMaterial(accountId).twUdid)
        }
    }

    private suspend fun credentialKeyOf(repository: AccountRepository, id: Long): String {
        // 测试内仅通过 loadLoginMaterial 拿到 credentialKey，避免直接暴露 DAO。
        return repository.loadLoginMaterial(id).credentialKey
    }
}
