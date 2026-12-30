package com.landosol.toolbox.desktop.app.control

import com.landosol.toolbox.account.AccountUiState
import com.landosol.toolbox.desktop.app.ui.RunConsoleState
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ControlSessionTwExtractTest {
    @Test fun accountsViewFillsThreeElementsFromExtractReplyAndSurfacesFailure() = runBlocking<Unit> {
        val port = TwExtractPort()
        val ui = withContext(Dispatchers.Main) { ControlSessionUi(port) }
        try {
            assertFalse(ui.dataOnly)
            val accounts = ui.accounts
            withContext(Dispatchers.Main) {
                accounts.openNewAccount()
                accounts.extractTwCredentials()
            }
            withTimeout(5_000) { accounts.uiState.first { it.editor?.twUdid == UDID && !it.isWorking } }
            assertEquals(VIEWER, accounts.uiState.value.editor?.twViewerId)
            assertEquals(SHORT, accounts.uiState.value.editor?.twShortUdid)
            assertTrue(accounts.dirty)
            assertEquals("提取完成，已填入草稿", accounts.extractionNotice.value)
            assertEquals(listOf(ControlOps.ACCOUNT_TW_EXTRACT), port.requests)

            // 关闭草稿会清空提取提示。
            withContext(Dispatchers.Main) { accounts.dismissEditor() }
            assertNull(accounts.extractionNotice.value)

            // 失败时只显示错误信息，不保留旧提示也不修改草稿。
            withContext(Dispatchers.Main) {
                accounts.openNewAccount()
                port.failure = "未找到有效的台服三要素"
                accounts.extractTwCredentials()
            }
            withTimeout(5_000) { accounts.uiState.first { it.message == "未找到有效的台服三要素" && !it.isWorking } }
            assertNull(accounts.extractionNotice.value)
            assertEquals("", accounts.uiState.value.editor?.twUdid)
            assertEquals("", accounts.uiState.value.editor?.twViewerId)
            assertEquals("", accounts.uiState.value.editor?.twShortUdid)
        } finally {
            withContext(Dispatchers.Main) { ui.close() }
        }
    }

    private class TwExtractPort : ControlSessionPort {
        override val instanceId = "tw-extract-ui"
        override val workerRunId = "synthetic-tw-extract"
        override val snapshots = MutableStateFlow(buildJsonObject {
            put("console", ControlModelCodec.encode(RunConsoleState()))
            put("accounts", ControlModelCodec.encode(AccountUiState()))
            put("dataOnly", JsonPrimitive(false))
        })
        override val connection = MutableStateFlow(WorkerConnectionStatus.CONNECTED)
        override val error = MutableStateFlow<String?>(null)
        val requests = mutableListOf<String>()
        var failure: String? = null
        override suspend fun request(op: String, args: JsonObject): JsonObject {
            requests += op
            if (op == ControlOps.ACCOUNT_TW_EXTRACT) {
                failure?.let { error(it) }
                return buildJsonObject {
                    put("twUdid", UDID)
                    put("twViewerId", VIEWER)
                    put("twShortUdid", SHORT)
                    put("attempts", 1)
                    put("scannedBytes", 1024L)
                    put("message", "提取完成，已填入草稿")
                }
            }
            return buildJsonObject { put("accepted", true) }
        }
        override fun setSelected(selected: Boolean) = Unit
        override suspend fun shutdown() = Unit
    }

    private companion object {
        const val UDID = "11111111-2222-4333-8444-555555555555"
        const val VIEWER = "9876543210"
        const val SHORT = "1234509876"
    }
}
