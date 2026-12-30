package com.landosol.toolbox.labyrinth.vision

import com.landosol.toolbox.desktop.shared.OcrRecognizedBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LabyrinthEntryRedundancyRecognitionTest {
    private fun box(
        text: String,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        confidence: Float = 0.95f,
    ) = OcrRecognizedBox(left, top, right, bottom, text, confidence)

    @Test
    fun `typed SMS form keeps manual verification after input placeholders disappear`() {
        for (label in listOf("验证码登录", "获取验证码", "重新获取", "短信验证码", "手机登录", "账号登录")) {
            val result = LabyrinthEntryRedundancyAnalyzer.analyze(
                boxes = listOf(
                    box(label, 860, 265, 1060, 315),
                    box("13800138000", 680, 390, 1240, 445),
                    box("492817", 680, 510, 1240, 565),
                    box("关闭", 610, 710, 860, 780),
                    box("确认", 1060, 710, 1310, 780),
                ),
                frameWidth = 1920, frameHeight = 1080, capturedAtMillis = 1_000L, evidenceId = 1L,
            )
            assertEquals(label, LabyrinthEntryRedundancyKind.MANUAL_VERIFICATION, result.kind)
            assertNull(result.ocrSummary)
            assertNull(result.targetRect)
        }
    }

    @Test
    fun `download prompt prioritizes no-voice option and retains secondary confirm button`() {
        val result = LabyrinthEntryRedundancyAnalyzer.analyze(
            boxes = listOf(
                box("数据下载", 860, 265, 1060, 315),
                box("需要下载约 185.2 MB 的数据，建议使用 Wi-Fi", 610, 390, 1310, 445),
                box("有语音", 640, 520, 820, 580),
                box("无语音", 1100, 520, 1280, 580),
                box("取消", 610, 710, 860, 780),
                box("确认", 1060, 710, 1310, 780),
            ),
            frameWidth = 1920,
            frameHeight = 1080,
            capturedAtMillis = 1_000L,
            evidenceId = 1L,
        )

        assertEquals(LabyrinthEntryRedundancyKind.DOWNLOAD_PROMPT, result.kind)
        assertEquals("无语音", result.targetText)
        assertEquals(1100, result.targetRect?.left)
        assertEquals("确认", result.secondaryTargetText)
        assertEquals(1060, result.secondaryTargetRect?.left)
    }

    @Test
    fun `download prompt falls back to confirm or download and never picks cancel or decline`() {
        val result = LabyrinthEntryRedundancyAnalyzer.analyze(
            boxes = listOf(
                box("数据更新", 860, 265, 1060, 315),
                box("发现新数据 42.3MB，是否下载？", 660, 420, 1260, 470),
                box("不下载", 610, 710, 860, 780),
                box("下载", 1060, 710, 1310, 780),
            ),
            frameWidth = 1920,
            frameHeight = 1080,
        )

        assertEquals(LabyrinthEntryRedundancyKind.DOWNLOAD_PROMPT, result.kind)
        assertEquals("下载", result.targetText)
        assertNull(result.secondaryTargetRect)
    }

    @Test
    fun `app store client update prompt requires manual update and never clicks`() {
        val result = LabyrinthEntryRedundancyAnalyzer.analyze(
            boxes = listOf(
                box("发现新版本，请前往应用商店更新客户端", 560, 410, 1360, 470),
                box("取消", 610, 710, 860, 780),
                box("确认", 1060, 710, 1310, 780),
            ),
            frameWidth = 1920,
            frameHeight = 1080,
        )

        assertEquals(LabyrinthEntryRedundancyKind.APK_UPDATE_REQUIRED, result.kind)
        assertTrue(result.label.contains("人工更新"))
        assertNull(result.targetRect)

        // Strong store-update keyword without a matching action button still falls back to hard veto.
        val keywordOnly = LabyrinthEntryRedundancyAnalyzer.analyze(
            boxes = listOf(box("请前往应用商店更新客户端", 560, 410, 1360, 470)),
            frameWidth = 1920,
            frameHeight = 1080,
        )
        assertEquals(LabyrinthEntryRedundancyKind.BLOCKED_DANGEROUS, keywordOnly.kind)
        assertNull(keywordOnly.targetRect)
    }

    @Test
    fun `download progress screen extracts progress text without emitting a click target`() {
        val result = LabyrinthEntryRedundancyAnalyzer.analyze(
            boxes = listOf(
                box("正在下载数据，请稍候", 700, 920, 1220, 965),
                box("42.5% 85.0MB/200.0MB", 760, 990, 1160, 1030),
            ),
            frameWidth = 1920,
            frameHeight = 1080,
        )

        assertEquals(LabyrinthEntryRedundancyKind.DOWNLOAD_IN_PROGRESS, result.kind)
        assertNull(result.targetRect)
        assertEquals("42.5% 85.0MB/200.0MB", result.progressText)
    }

    @Test
    fun `download retry prompt clicks retry while return-to-title yields to session recovery`() {
        val retry = LabyrinthEntryRedundancyAnalyzer.analyze(
            boxes = listOf(
                box("错误提示", 860, 265, 1060, 315),
                box("数据下载失败，请检查网络后重试", 640, 440, 1280, 495),
                box("重试", 820, 705, 1100, 775),
            ),
            frameWidth = 1920,
            frameHeight = 1080,
        )
        assertEquals(LabyrinthEntryRedundancyKind.DOWNLOAD_RETRY_PROMPT, retry.kind)
        assertEquals("重试", retry.targetText)

        val returnTitle = LabyrinthEntryRedundancyAnalyzer.analyze(
            boxes = listOf(
                box("错误提示", 860, 265, 1060, 315),
                box("连接失败，请返回标题画面", 660, 440, 1260, 495),
                box("返回标题", 760, 695, 1160, 780),
            ),
            frameWidth = 1920,
            frameHeight = 1080,
        )
        assertEquals(LabyrinthEntryRedundancyKind.NO_ACTIONABLE_BUTTON, returnTitle.kind)
        assertNull(returnTitle.targetRect)
    }

    @Test
    fun `tw network error popup maps the redirect-to-title button box`() {
        val result = LabyrinthEntryRedundancyAnalyzer.analyze(
            boxes = listOf(
                box("錯誤", 860, 265, 1060, 315),
                box("發生了網路連線上的錯誤。", 560, 390, 1360, 445),
                box("錯誤代碼：1-2-0", 700, 470, 1220, 525),
                box("前往標題", 760, 692, 1160, 786),
            ),
            frameWidth = 1920,
            frameHeight = 1080,
            capturedAtMillis = 1_000L,
            evidenceId = 7L,
        )

        assertEquals(LabyrinthEntryRedundancyKind.NETWORK_ERROR_PROMPT, result.kind)
        assertEquals("前往標題", result.targetText)
        assertEquals(760, result.targetRect?.left)
        assertEquals(692, result.targetRect?.top)
        assertEquals(400, result.targetRect?.width)
        assertEquals(94, result.targetRect?.height)
        assertTrue(result.label.contains("前往標題"))
    }

    @Test
    fun `tw network error text still blocks route actions when the button box is missed`() {
        val result = LabyrinthEntryRedundancyAnalyzer.analyze(
            boxes = listOf(
                box("錯誤", 860, 265, 1060, 315),
                box("發生了網路連線上的錯誤。", 560, 390, 1360, 445),
                box("錯誤代碼：1-2-0", 700, 470, 1220, 525),
            ),
            frameWidth = 1920,
            frameHeight = 1080,
        )

        assertEquals(LabyrinthEntryRedundancyKind.NETWORK_ERROR_PROMPT, result.kind)
        assertNull(result.targetRect)
        assertTrue(
            LabyrinthEntryRedundancyAnalyzer.isLabyrinthNetworkErrorText(
                "錯誤\n發生了網路連線上的錯誤。\n錯誤代碼：1-2-0\n前往標題\nMT",
            ),
        )
        assertTrue(
            LabyrinthEntryRedundancyAnalyzer.isLabyrinthNetworkErrorText(
                "錯誤\n發生了網路連線上的錯誤。\n錯誤代碼：1-2-0",
            ),
        )
        assertFalse(LabyrinthEntryRedundancyAnalyzer.isLabyrinthNetworkErrorText("事件的標題\n選項一\n選項二"))
    }

    @Test
    fun `redirect-to-title button without network context is not a network error prompt`() {
        val result = LabyrinthEntryRedundancyAnalyzer.analyze(
            boxes = listOf(
                box("活動公告", 820, 265, 1100, 315),
                box("前往標題", 760, 692, 1160, 786),
            ),
            frameWidth = 1920,
            frameHeight = 1080,
        )

        assertTrue(result.kind != LabyrinthEntryRedundancyKind.NETWORK_ERROR_PROMPT)
    }

    @Test
    fun `story cutscene handles top-right menu, direct skip, and skip confirmation dialog`() {
        val menu = LabyrinthEntryRedundancyAnalyzer.analyze(
            boxes = listOf(box("菜单", 1740, 25, 1880, 85)),
            frameWidth = 1920,
            frameHeight = 1080,
        )
        assertEquals(LabyrinthEntryRedundancyKind.STORY_SKIP_ACTION, menu.kind)
        assertEquals("菜单", menu.targetText)
        assertTrue(menu.requiresPreLabyrinthContext)

        // Battle in-progress menu anchor must veto top-right menu.
        val battleVeto = LabyrinthEntryRedundancyAnalyzer.analyze(
            boxes = listOf(box("菜单", 1740, 25, 1880, 85)),
            frameWidth = 1920,
            frameHeight = 1080,
            anchorScores = LabyrinthAnchorScores(mapOf(EntryAnchorId.BATTLE_IN_PROGRESS_MENU_BUTTON to 0.88)),
        )
        assertEquals(LabyrinthEntryRedundancyKind.NO_ACTIONABLE_BUTTON, battleVeto.kind)

        val skip = LabyrinthEntryRedundancyAnalyzer.analyze(
            boxes = listOf(
                box("菜单", 1740, 25, 1880, 85),
                box("跳过", 1540, 25, 1680, 85),
            ),
            frameWidth = 1920,
            frameHeight = 1080,
        )
        assertEquals(LabyrinthEntryRedundancyKind.STORY_SKIP_ACTION, skip.kind)
        assertEquals("跳过", skip.targetText)
        assertFalse(skip.requiresPreLabyrinthContext)

        val confirm = LabyrinthEntryRedundancyAnalyzer.analyze(
            boxes = listOf(
                box("跳过剧情", 850, 265, 1070, 315),
                box("是否跳过当前剧情？", 720, 420, 1200, 470),
                box("取消", 610, 710, 860, 780),
                box("跳过", 1060, 710, 1310, 780),
            ),
            frameWidth = 1920,
            frameHeight = 1080,
        )
        assertEquals(LabyrinthEntryRedundancyKind.STORY_SKIP_CONFIRM, confirm.kind)
        assertEquals("跳过", confirm.targetText)
        assertEquals(1060, confirm.targetRect?.left)
    }

    @Test
    fun `landosol cup picks contestant on selection page and skips or closes afterward`() {
        val pick = LabyrinthEntryRedundancyAnalyzer.analyze(
            boxes = listOf(
                box("兰德索尔杯", 780, 70, 1140, 130),
                box("请选择参赛角色", 740, 180, 1180, 230),
            ),
            frameWidth = 1920,
            frameHeight = 1080,
        )
        assertEquals(LabyrinthEntryRedundancyKind.LANDOSOL_CUP, pick.kind)
        assertNotNull(pick.targetRect)

        val close = LabyrinthEntryRedundancyAnalyzer.analyze(
            boxes = listOf(
                box("兰德索尔杯", 780, 70, 1140, 130),
                box("第1名奖励", 760, 420, 1160, 470),
                box("关闭", 820, 880, 1100, 955),
            ),
            frameWidth = 1920,
            frameHeight = 1080,
        )
        assertEquals(LabyrinthEntryRedundancyKind.LANDOSOL_CUP, close.kind)
        assertEquals("关闭", close.targetText)
    }

    @Test
    fun `safety guards allow close on promo banners but block retreat, spending, and redirect confirms`() {
        // Gacha/pack promo banner with 前往 + 关闭 -> safely clicks 关闭.
        val promo = LabyrinthEntryRedundancyAnalyzer.analyze(
            boxes = listOf(
                box("新角色扭蛋与宝石礼包发售中！", 540, 240, 1380, 310),
                box("今日不再提示", 700, 840, 920, 885),
                box("前往扭蛋", 1120, 910, 1360, 985),
                box("关闭", 820, 910, 1100, 985),
            ),
            frameWidth = 1920,
            frameHeight = 1080,
        )
        assertEquals(LabyrinthEntryRedundancyKind.SAFE_DIALOG_DISMISS, promo.kind)
        assertEquals("关闭", promo.targetText)

        // Spending confirmation with 取消 + 确认 -> blocked!
        val spending = LabyrinthEntryRedundancyAnalyzer.analyze(
            boxes = listOf(
                box("购买确认", 860, 265, 1060, 315),
                box("是否消耗 1500 宝石购买礼包？", 640, 430, 1280, 485),
                box("取消", 610, 710, 860, 780),
                box("确认", 1060, 710, 1310, 780),
            ),
            frameWidth = 1920,
            frameHeight = 1080,
        )
        assertEquals(LabyrinthEntryRedundancyKind.BLOCKED_DANGEROUS, spending.kind)
        assertNull(spending.targetRect)

        // Leftover labyrinth retreat confirmation -> hard veto!
        val retreat = LabyrinthEntryRedundancyAnalyzer.analyze(
            boxes = listOf(
                box("结束确认", 860, 265, 1060, 315),
                box("撤退（无报酬）", 700, 430, 1220, 485),
                box("取消", 610, 710, 860, 780),
                box("确认", 1060, 710, 1310, 780),
            ),
            frameWidth = 1920,
            frameHeight = 1080,
        )
        assertEquals(LabyrinthEntryRedundancyKind.BLOCKED_DANGEROUS, retreat.kind)

        // Redirect prompt "是否前往礼物箱" -> blocked!
        val redirect = LabyrinthEntryRedundancyAnalyzer.analyze(
            boxes = listOf(
                box("提示", 880, 265, 1040, 315),
                box("有未领取礼物，是否前往礼物箱？", 620, 430, 1300, 485),
                box("取消", 610, 710, 860, 780),
                box("确认", 1060, 710, 1310, 780),
            ),
            frameWidth = 1920,
            frameHeight = 1080,
        )
        assertEquals(LabyrinthEntryRedundancyKind.BLOCKED_DANGEROUS, redirect.kind)
    }

    @Test
    fun `unknown two-button dialog never guesses confirm while centered single-button notice requires pre-labyrinth context`() {
        val unknownTwoButton = LabyrinthEntryRedundancyAnalyzer.analyze(
            boxes = listOf(
                box("某个未识别说明", 760, 420, 1160, 470),
                box("取消", 610, 710, 860, 780),
                box("确认", 1060, 710, 1310, 780),
            ),
            frameWidth = 1920,
            frameHeight = 1080,
        )
        assertEquals(LabyrinthEntryRedundancyKind.NO_ACTIONABLE_BUTTON, unknownTwoButton.kind)

        val singleCentered = LabyrinthEntryRedundancyAnalyzer.analyze(
            boxes = listOf(
                box("请阅读以下说明", 760, 420, 1160, 470),
                box("确认", 820, 710, 1100, 780),
            ),
            frameWidth = 1920,
            frameHeight = 1080,
        )
        assertEquals(LabyrinthEntryRedundancyKind.SAFE_DIALOG_DISMISS, singleCentered.kind)
        assertTrue(singleCentered.requiresPreLabyrinthContext)
    }

    @Test
    fun `bottom navigation adventure recovery works at 720p and requires companion tabs`() {
        val recovered720p = LabyrinthEntryRedundancyAnalyzer.analyze(
            boxes = listOf(
                box("我的主页", 40, 650, 160, 705),
                box("角色", 230, 650, 330, 705),
                box("剧情", 420, 650, 520, 705),
                box("冒险", 665, 650, 765, 705),
                box("菜单", 1120, 650, 1220, 705),
            ),
            frameWidth = 1280,
            frameHeight = 720,
        )
        assertEquals(LabyrinthEntryRedundancyKind.BOTTOM_NAV_ADVENTURE, recovered720p.kind)
        assertEquals("冒险", recovered720p.targetText)
        assertEquals(665, recovered720p.targetRect?.left)

        // Lone "冒险" without companion bottom nav tabs must not fire.
        val loneWord = LabyrinthEntryRedundancyAnalyzer.analyze(
            boxes = listOf(box("冒险", 665, 650, 765, 705)),
            frameWidth = 1280,
            frameHeight = 720,
        )
        assertEquals(LabyrinthEntryRedundancyKind.NO_ACTIONABLE_BUTTON, loneWord.kind)
    }

    @Test
    fun `taiwan account bind prompt taps later and never binds, missing later blocks for manual help`() {
        val bound = LabyrinthEntryRedundancyAnalyzer.analyze(
            boxes = listOf(
                box("帳號綁定設定", 753, 282, 1167, 345),
                box("設定帳號綁定後", 620, 400, 1300, 450),
                box("即使更換裝置", 700, 470, 1220, 520),
                box("仍可以復原既有的遊戲進度", 520, 560, 1400, 610),
                box("稍後", 693, 711, 789, 770),
                box("帳號綁定", 1093, 710, 1269, 769),
            ),
            frameWidth = 1920,
            frameHeight = 1080,
        )
        assertEquals(LabyrinthEntryRedundancyKind.ACCOUNT_BIND_PROMPT, bound.kind)
        assertEquals("稍後", bound.targetText)
        assertEquals(693, bound.targetRect?.left)
        assertTrue(bound.requiresPreLabyrinthContext)

        val noDecline = LabyrinthEntryRedundancyAnalyzer.analyze(
            boxes = listOf(
                box("帳號綁定設定", 753, 282, 1167, 345),
                box("設定帳號綁定後", 620, 400, 1300, 450),
                box("帳號綁定", 1093, 710, 1269, 769),
            ),
            frameWidth = 1920,
            frameHeight = 1080,
        )
        assertEquals(LabyrinthEntryRedundancyKind.BLOCKED_DANGEROUS, noDecline.kind)
        assertNull(noDecline.targetRect)
    }

    @Test
    fun `taiwan apk update prompt requires manual update while announcement news mentioning new version still closes`() {
        val apk = LabyrinthEntryRedundancyAnalyzer.analyze(
            boxes = listOf(
                box("已推出新版本", 760, 400, 1160, 450),
                box("請更新至最新版本後再進行遊戲", 560, 470, 1360, 520),
                box("稍後", 693, 711, 789, 770),
                box("前往更新", 1060, 710, 1310, 780),
            ),
            frameWidth = 1920,
            frameHeight = 1080,
        )
        assertEquals(LabyrinthEntryRedundancyKind.APK_UPDATE_REQUIRED, apk.kind)
        assertTrue(apk.label.contains("人工更新"))
        assertNull(apk.targetRect)

        val announcement = LabyrinthEntryRedundancyAnalyzer.analyze(
            boxes = listOf(
                box("公告", 917, 53, 1019, 118),
                box("更新情報", 600, 139, 760, 189),
                box("新版本更新活動舉辦中", 560, 420, 1360, 470),
                box("關閉", 910, 929, 1004, 983),
            ),
            frameWidth = 1920,
            frameHeight = 1080,
        )
        assertEquals(LabyrinthEntryRedundancyKind.SAFE_DIALOG_DISMISS, announcement.kind)
        assertEquals("關閉", announcement.targetText)
    }

    @Test
    fun `taiwan download prompt prefers no voice and confirms or retries with traditional labels`() {
        val prompt = LabyrinthEntryRedundancyAnalyzer.analyze(
            boxes = listOf(
                box("下載新資料", 840, 265, 1080, 315),
                box("發現新資料 185.2 MB，是否下載？", 560, 400, 1360, 460),
                box("有語音", 640, 520, 820, 580),
                box("無語音", 1100, 520, 1280, 580),
                box("取消", 610, 710, 860, 780),
                box("確認", 1060, 710, 1310, 780),
            ),
            frameWidth = 1920,
            frameHeight = 1080,
        )
        assertEquals(LabyrinthEntryRedundancyKind.DOWNLOAD_PROMPT, prompt.kind)
        assertEquals("無語音", prompt.targetText)
        assertEquals("確認", prompt.secondaryTargetText)
        assertEquals(1060, prompt.secondaryTargetRect?.left)

        val confirmOnly = LabyrinthEntryRedundancyAnalyzer.analyze(
            boxes = listOf(
                box("下載確認", 840, 265, 1080, 315),
                box("需要下載 42.3MB 的資料", 560, 400, 1360, 460),
                box("暫不下載", 610, 710, 860, 780),
                box("下載", 1060, 710, 1310, 780),
            ),
            frameWidth = 1920,
            frameHeight = 1080,
        )
        assertEquals(LabyrinthEntryRedundancyKind.DOWNLOAD_PROMPT, confirmOnly.kind)
        assertEquals("下載", confirmOnly.targetText)
        assertNull(confirmOnly.secondaryTargetRect)

        val progress = LabyrinthEntryRedundancyAnalyzer.analyze(
            boxes = listOf(
                box("正在下載資料，請稍候", 700, 920, 1220, 965),
                box("42.5% 85.0MB/200.0MB", 760, 990, 1160, 1030),
            ),
            frameWidth = 1920,
            frameHeight = 1080,
        )
        assertEquals(LabyrinthEntryRedundancyKind.DOWNLOAD_IN_PROGRESS, progress.kind)
        assertEquals("42.5% 85.0MB/200.0MB", progress.progressText)

        val retry = LabyrinthEntryRedundancyAnalyzer.analyze(
            boxes = listOf(
                box("資料下載失敗", 860, 265, 1060, 315),
                box("資料下載失敗，請檢查網路後重試", 560, 440, 1360, 495),
                box("重試", 820, 705, 1100, 775),
            ),
            frameWidth = 1920,
            frameHeight = 1080,
        )
        assertEquals(LabyrinthEntryRedundancyKind.DOWNLOAD_RETRY_PROMPT, retry.kind)
        assertEquals("重試", retry.targetText)
    }

    @Test
    fun `taiwan bottom nav advertises adventure and title and loading screens stay non-actionable`() {
        val bottomNav = LabyrinthEntryRedundancyAnalyzer.analyze(
            boxes = listOf(
                box("主頁", 40, 995, 170, 1050),
                box("角色", 270, 995, 400, 1050),
                box("強化", 500, 995, 630, 1050),
                box("劇情", 730, 995, 860, 1050),
                box("冒險", 1013, 995, 1142, 1050),
                box("公會小屋", 1180, 995, 1380, 1050),
                box("轉蛋", 1450, 995, 1580, 1050),
                box("選單", 1680, 995, 1840, 1050),
            ),
            frameWidth = 1920,
            frameHeight = 1080,
        )
        assertEquals(LabyrinthEntryRedundancyKind.BOTTOM_NAV_ADVENTURE, bottomNav.kind)
        assertEquals("冒險", bottomNav.targetText)
        assertEquals(1013, bottomNav.targetRect?.left)

        val title = LabyrinthEntryRedundancyAnalyzer.analyze(
            boxes = listOf(
                box("選單", 50, 40, 180, 95),
                box("資料連動", 220, 40, 420, 95),
                box("登出", 480, 40, 600, 95),
                box("Touch To Start", 774, 987, 1164, 1040),
                box("Ver:6.0.1", 1620, 960, 1760, 1000),
                box("伺服器 美食殿堂", 1500, 1010, 1820, 1055),
            ),
            frameWidth = 1920,
            frameHeight = 1080,
        )
        assertEquals(LabyrinthEntryRedundancyKind.NO_ACTIONABLE_BUTTON, title.kind)

        val launchLoading = LabyrinthEntryRedundancyAnalyzer.analyze(
            boxes = listOf(
                box("遊戲啟動中", 813, 993, 967, 1032),
                box("12.50%", 975, 994, 1107, 1031),
            ),
            frameWidth = 1920,
            frameHeight = 1080,
        )
        assertEquals(LabyrinthEntryRedundancyKind.NO_ACTIONABLE_BUTTON, launchLoading.kind)

        val nowLoading = LabyrinthEntryRedundancyAnalyzer.analyze(
            boxes = listOf(
                box("CONNECTING", 1500, 45, 1830, 90),
                box("您的裝置運作正常", 1500, 880, 1860, 930),
                box("Now Loading...", 1530, 960, 1859, 1010),
            ),
            frameWidth = 1920,
            frameHeight = 1080,
        )
        assertEquals(LabyrinthEntryRedundancyKind.NO_ACTIONABLE_BUTTON, nowLoading.kind)
    }
}
