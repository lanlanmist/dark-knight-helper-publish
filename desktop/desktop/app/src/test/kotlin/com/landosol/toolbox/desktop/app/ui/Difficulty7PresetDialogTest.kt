package com.landosol.toolbox.desktop.app.ui

import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.landosol.toolbox.account.NormalizedAccountInput
import com.landosol.toolbox.desktop.app.DesktopAppGraph
import com.landosol.toolbox.desktop.app.control.ControlOps
import com.landosol.toolbox.desktop.app.control.ControlSessionUi
import com.landosol.toolbox.desktop.app.ux.LocalGraphControlPort
import com.landosol.toolbox.desktop.app.ux.UiTestNoIoDevice
import com.landosol.toolbox.gamedata.ResourcePacks
import com.landosol.toolbox.labyrinth.LabyrinthRerollSettings
import com.landosol.toolbox.labyrinth.preset.Difficulty7Guild1Preset
import com.landosol.toolbox.labyrinth.rerollSettings
import com.landosol.toolbox.protocol.bilibili.GameServer
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 「开局与路线设置」弹窗中的难度 7 · 美食殿堂预设入口：
 * 用离线设备跑真实 Graph + 真实控制端口，只在界面点击「套用预设」「保存」，验证状态落盘。
 */
@OptIn(ExperimentalTestApi::class)
class Difficulty7PresetDialogTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val directory = TemporaryFolder()
    private var previousPack = ResourcePacks.activeId

    @Before fun useTwPack() {
        previousPack = ResourcePacks.activeId
        ResourcePacks.activeId = ResourcePacks.TW_SONET
    }

    @After fun restorePack() {
        ResourcePacks.activeId = previousPack
    }

    @Test fun `difficulty 7 guild 1 preset applies in reroll dialog and persists after save`() = runBlocking {
        val data = directory.root.toPath()
        val device = UiTestNoIoDevice()
        val graph = DesktopAppGraph(data, suppliedDevice = device, startupUpdates = false)
        var control: LocalGraphControlPort? = null
        var view: ControlSessionUi? = null
        val expected: LabyrinthRerollSettings
        try {
            graph.settings.update { it.copy(wizardCompleted = true) }
            val accountId = graph.accountRepository.create(
                NormalizedAccountInput("离线示例", "unused-offline-login", "unused-offline-password", null, GameServer.CN_BILIBILI),
            )
            val initial = withTimeout(10_000) { graph.labyrinthController.uiState.first { it.settingsReady && it.selectedAccount != null } }
            withTimeout(10_000) { graph.ux.credentials.first { it[accountId] == true } }
            expected = Difficulty7Guild1Preset.rerollFor(initial.rerollSettings())
            val port = LocalGraphControlPort.create(graph, verifiedForUi = true); control = port
            val ui = ControlSessionUi(port); view = ui

            compose.setContent { DesktopApp(ui) }
            compose.waitUntil(5_000) { compose.onAllNodesWithText("开局与路线").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("开局与路线").performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithText("开局与路线设置").fetchSemanticsNodes().isNotEmpty() }

            // 预设行与折扣说明完整展示，未套用前与当前账号配置同步。
            compose.onNodeWithText("预设：${Difficulty7Guild1Preset.NAME}").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("默认已拿到局外商店折扣强化（区域 4 四星遗物按 7,499 计价，原价 9,999）", substring = true)
                .performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("已与当前账号配置同步").assertIsDisplayed()
            compose.onNodeWithText("保存").assertIsNotEnabled()

            // 套用预设后 draft 变化，保存按钮启用。
            compose.onNodeWithText("套用预设").performScrollTo().performClick()
            compose.onNodeWithText("有未保存的更改").assertIsDisplayed()
            compose.onNodeWithText("保存").assertIsEnabled()
            compose.onNodeWithText("预设：${Difficulty7Guild1Preset.NAME}").performScrollTo()
            screenshot("build/reports/difficulty7-preset-dialog.png")
            compose.onNode(hasText("难度 7") and hasClickAction()).performScrollTo().assertIsSelected()

            // 保存后弹窗关闭，控制器状态与重新打开的落盘一致。
            compose.onNodeWithText("保存").performClick()
            compose.waitUntil(5_000) { graph.labyrinthController.uiState.value.rerollSettings() == expected }
            compose.waitUntil(5_000) { compose.onAllNodesWithText("开局与路线设置").fetchSemanticsNodes().isEmpty() }
            assertFalse(ControlOps.START in port.requests)
            assertNull(port.error.value)
        } finally {
            view?.close()
            if (control != null) control.shutdown() else graph.shutdown()
        }
        assertEquals(0, device.attemptedIo.get())

        val reopenedDevice = UiTestNoIoDevice()
        val reopened = DesktopAppGraph(data, suppliedDevice = reopenedDevice, startupUpdates = false)
        try {
            val state = withTimeout(10_000) { reopened.labyrinthController.uiState.first { it.settingsReady && it.selectedAccount != null } }
            assertEquals(expected, state.rerollSettings())
            assertEquals(1, state.selectedGuildId)
            assertEquals(7, state.selectedDifficulty)
            assertEquals(Difficulty7Guild1Preset.area3BossIds, state.selectedArea3BossIds)
            assertEquals(Difficulty7Guild1Preset.area5BossIds, state.selectedArea5BossIds)
        } finally {
            reopened.shutdown()
        }
        assertEquals(0, reopenedDevice.attemptedIo.get())
    }

    private fun screenshot(path: String) {
        val pixels = compose.onRoot().captureToImage().toPixelMap()
        val image = BufferedImage(pixels.width, pixels.height, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until pixels.height) for (x in 0 until pixels.width) image.setRGB(x, y, pixels[x, y].toArgb())
        val target = Path.of(path)
        Files.createDirectories(target.parent)
        ImageIO.write(image, "png", target.toFile())
    }
}
