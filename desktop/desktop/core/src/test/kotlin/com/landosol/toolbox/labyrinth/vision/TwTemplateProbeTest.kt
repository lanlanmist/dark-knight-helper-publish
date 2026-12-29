package com.landosol.toolbox.labyrinth.vision

import com.landosol.toolbox.vision.PixelImage
import java.io.File
import java.util.Locale
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Temporary diagnostic: scores the bundled entry templates of one resource pack against real
 * device captures, so a server-specific gap list comes from the actual matcher instead of
 * guesswork. Not a regression test; it only writes `build/tw-probe-<packId>.txt`.
 *
 * Override the capture directory with `DK_TW_CAPTURE` and the frame list with
 * `DK_TW_FRAMES` (comma separated file names, or `*` for every capture in the directory).
 * When environment overrides are unavailable, `build/tw-frames.txt` is read instead and
 * accepts the same syntax.
 */
class TwTemplateProbeTest {
    private val repoRoot = generateSequence(File(".").canonicalFile, File::getParentFile).take(7)
        .firstOrNull { File(it, "docs/captures").isDirectory }
    private val packId = System.getProperty("dk.tw.pack") ?: System.getenv("DK_TW_PACK") ?: "tw-sonet"

    private val defaultFrames = listOf(
        "00_home.png", "01_adventure.png", "02_labyrinth_lobby.png", "03_guild_select.png",
        "10_difficulty_list.png", "18_d10_info.png", "21_guild_info_meishi.png",
        "34_retreat_confirm.png", "45_guild_d6.png", "46_depart_confirm_d6.png", "49_role_select.png",
        "50_role_3picked.png", "51_after_invite.png", "55_map_area1.png", "56_node_tap.png",
        "59_after_challenge.png", "61_team_built.png", "62_battle_a.png", "63_battle_b.png",
        "67_after_win.png", "75_pink_node_confirm.png", "81_event_confirm.png", "83_node2_confirm.png",
        "98_event_confirm.png", "99_event_a.png", "100_event_chosen.png", "103_cube_confirm2.png",
        "104_relic_a.png", "105_relic_picked.png", "106_return_reward_confirm.png",
        "108_return_reward_dialog.png", "109_after_cancel_return.png", "110_retreat_dialog.png",
        "111_after_retreat.png",
    )

    @Test
    fun `probe entry anchors on device captures`() {
        val root = repoRoot
        assumeTrue("device captures are missing", root != null)
        val captureDir = System.getenv("DK_TW_CAPTURE")?.let(::File)
            ?: File(root, "docs/captures/2026-12-25")
        val framesFile = File("build/tw-frames.txt").takeIf { it.isFile }
        val frameOverride = System.getenv("DK_TW_FRAMES")?.trim()?.takeIf(String::isNotEmpty)
            ?: framesFile?.readText()?.trim()?.takeIf(String::isNotEmpty)
        val frames = when {
            frameOverride == "*" -> captureDir.listFiles { file -> file.isFile && file.name.endsWith(".png") }
                ?.map { it.name }?.sorted().orEmpty()
            !frameOverride.isNullOrEmpty() -> frameOverride.split(',').map(String::trim).filter(String::isNotEmpty)
            else -> defaultFrames.filter { File(captureDir, it).isFile }
        }
        val templates = loadTemplates(packId)
        val processor = LabyrinthEntryFrameProcessor(
            templates = templates,
            nodeScanRequested = { false },
        )
        val out = File("build/tw-probe-$packId.txt")
        out.parentFile.mkdirs()
        out.writeText("")
        out.appendText("pack=$packId frames=${frames.size}\n")
        for (name in frames) {
            val file = File(captureDir, name)
            if (!file.isFile) {
                out.appendText("$name MISSING\n")
                continue
            }
            val result = try {
                processor.process(readImage(file))
            } catch (error: Throwable) {
                out.appendText("$name ERROR ${error.message}\n")
                continue
            }
            val observation = result.observation
            val topStates = observation.stateScores.entries.sortedByDescending { it.value }.take(4)
                .joinToString(" ") { "${it.key.name}=${fmt(it.value)}" }
            val anchors = observation.anchorScores.values.entries
                .filter { it.value >= 0.35 }
                .sortedByDescending { it.value }
                .take(10)
                .joinToString(" ") { "${it.key}=${fmt(it.value)}" }
            val dialog = result.nodeMoveConfirmation?.let { m ->
                "${m.variant.name} conf=${fmt(m.confidence)} confirm=${m.confirmButtonRect} cancel=${m.cancelButtonRect}"
            } ?: "null"
            out.appendText(
                "$name state=${observation.state.name} conf=${fmt(observation.confidence)} " +
                    "ms=${result.elapsedMillis}\n  states: $topStates\n  anchors: $anchors\n" +
                    "  nodeMove: $dialog\n" +
                    "  battleEnd: ${result.battleEndConfirmation?.stage?.name ?: "null"}\n",
            )
        }
    }

    private fun loadTemplates(packId: String): LabyrinthEntryTemplateSet {
        val assets = File("src/main/resources/assets/resource-packs/$packId")
        val all = LabyrinthEntryTemplateLoader.TEMPLATE_PATHS + LabyrinthEntryTemplateLoader.OPTIONAL_TEMPLATE_PATHS
        val prefix = "resource-packs/"
        val values = all.mapNotNull { (id, path) ->
            val relative = path.removePrefix(prefix).substringAfter('/')
            val file = File(assets, relative)
            if (file.isFile) id to readImage(file) else null
        }.toMap()
        return LabyrinthEntryTemplateSet(values)
    }

    private fun fmt(value: Double): String = String.format(Locale.ROOT, "%.3f", value)

    private fun readImage(file: File): PixelImage {
        val imageIo = Class.forName("javax.imageio.ImageIO")
        val image = requireNotNull(imageIo.getMethod("read", File::class.java).invoke(null, file)) {
            "Cannot decode ${file.name}"
        }
        val width = image.javaClass.getMethod("getWidth").invoke(image) as Int
        val height = image.javaClass.getMethod("getHeight").invoke(image) as Int
        val pixels = IntArray(width * height)
        image.javaClass.getMethod(
            "getRGB",
            Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType, IntArray::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
        ).invoke(image, 0, 0, width, height, pixels, 0, width)
        return PixelImage(width, height, pixels)
    }
}
