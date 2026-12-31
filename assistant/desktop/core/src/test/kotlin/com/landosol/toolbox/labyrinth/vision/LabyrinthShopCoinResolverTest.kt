package com.landosol.toolbox.labyrinth.vision

import com.landosol.toolbox.vision.NativeBitmap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LabyrinthShopCoinResolverTest {
    private fun shopFrame() = LabyrinthEntryFrameResult(
        LabyrinthEntryPageObservation(
            LabyrinthEntryPageState.SHOP, 0.95,
            mapOf(LabyrinthEntryPageState.SHOP to 0.95), LabyrinthAnchorScores(emptyMap()),
        ),
        emptyList(),
        elapsedMillis = 1L,
        shopObservation = LabyrinthShopObservation(emptyList()),
    )

    /**
     * 2026-12-31 area 5 shop: the tightened primary crop reads 「7,743」 while the padded
     * cross-check crops read the thousands comma as a period (「7.743」). Rejecting the period
     * left the balance unconfirmed forever and the run stopped on shop_coins_timeout.
     */
    @Test
    fun `padded crops reading the thousands comma as a period still confirm the balance`() {
        val bitmap = NativeBitmap.create(1920, 1080)
        val widths = mutableListOf<Int>()
        var now = 1_000L
        val resolver = LabyrinthShopCoinResolver(
            submitTextRead = { crop, callback ->
                widths += crop.width
                callback(if (crop.width == 210) "7,743" else "7.743")
            },
            clock = { now },
        )
        try {
            val reads = List(12) {
                now += 800L
                requireNotNull(resolver.resolve(bitmap, shopFrame()).shopObservation)
            }
            assertFalse(reads.first().coinBalanceConfirmed)
            val confirmed = reads.last()
            assertTrue(confirmed.coinBalanceConfirmed)
            assertEquals(7_743, confirmed.coinBalance)
            assertTrue("primary crop never read", widths.contains(210))
            assertTrue("padded cross-check never read", widths.contains(214))
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun `full-width period separator also confirms but non-numeric glyphs still fail`() {
        fun run(secondary: String): LabyrinthShopObservation? {
            val bitmap = NativeBitmap.create(1920, 1080)
            var now = 1_000L
            val resolver = LabyrinthShopCoinResolver(
                submitTextRead = { crop, callback ->
                    callback(if (crop.width == 210) "7,743" else secondary)
                },
                clock = { now },
            )
            try {
                var last: LabyrinthShopObservation? = null
                repeat(12) {
                    now += 800L
                    last = requireNotNull(resolver.resolve(bitmap, shopFrame()).shopObservation)
                }
                return last
            } finally {
                bitmap.recycle()
            }
        }
        val fullWidth = requireNotNull(run("7\uFF0E743"))
        assertTrue(fullWidth.coinBalanceConfirmed)
        assertEquals(7_743, fullWidth.coinBalance)

        val garbled = requireNotNull(run("7.7A3"))
        assertFalse(garbled.coinBalanceConfirmed)
    }
}
