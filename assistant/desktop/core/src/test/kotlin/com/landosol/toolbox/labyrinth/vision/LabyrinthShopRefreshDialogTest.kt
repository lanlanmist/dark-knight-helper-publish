package com.landosol.toolbox.labyrinth.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LabyrinthShopRefreshDialogTest {
    @Test
    fun `disconnect 6002 keywords flag error prompt and never authorize shop refresh`() {
        for (text in listOf("错误码 ６００２", "连接中断", "回到标题界面")) {
            val dialog = LabyrinthShopRefreshDialogText.parseRegions("更新确认 $text", 2, "300", 2)
            assertTrue(text, dialog.isErrorPrompt)
            assertFalse(dialog.authorizesRefresh(300))
        }
        assertFalse(LabyrinthShopRefreshDialogText.parse("余额 160020").isErrorPrompt)
    }

    @Test
    fun `taiwan dialog wording parses as the same refresh exit and error kinds`() {
        // Exit modal wording observed at 273_area5_shop_exit.png.
        val exit = LabyrinthShopRefreshDialogText.parse("商店確認 將會退出商店。確定要這麼做嗎？ 一旦退出後將無法再次進入。", 2)
        assertEquals(LabyrinthShopRefreshDialogKind.EXIT, exit.kind)
        assertTrue(exit.confirmed)
        assertFalse(exit.isErrorPrompt)
        val exitLeave = LabyrinthShopRefreshDialogText.parse("離開商店", 2)
        assertEquals(LabyrinthShopRefreshDialogKind.EXIT, exitLeave.kind)
        // Refresh modal: TW bottom bar reads 「以300更新」.
        val refresh = LabyrinthShopRefreshDialogText.parseRegions("更新確認 將消耗300始源盧幣更新商品。確定嗎？", 2, "300", 2)
        assertEquals(LabyrinthShopRefreshDialogKind.REFRESH, refresh.kind)
        assertEquals(300, refresh.fee)
        assertTrue(refresh.authorizesRefresh(300))
        // TW error / disconnect prompts must never authorize a refresh.
        for (text in listOf("通訊錯誤", "重新連線", "連線中斷", "網路連線錯誤 1-2-0", "返回標題", "回到標題畫面", "錯誤提示")) {
            val dialog = LabyrinthShopRefreshDialogText.parseRegions("更新確認 $text", 2, "300", 2)
            assertTrue(text, dialog.isErrorPrompt)
            assertFalse(text, dialog.authorizesRefresh(300))
        }
        assertTrue(LabyrinthShopRefreshDialogText.parse("日期變更").isDateChangePrompt)
    }
}
