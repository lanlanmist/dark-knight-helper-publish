package com.landosol.toolbox.gamedata

import java.io.File
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ResourcePacksTest {
    @Test
    fun `defaults to the bundled mainland pack`() {
        assertEquals("cn-bilibili", ResourcePacks.CN_BILIBILI)
        assertEquals("tw-sonet", ResourcePacks.TW_SONET)
        assertEquals(ResourcePacks.CN_BILIBILI, ResourcePacks.DEFAULT_ID)
        assertEquals("cn-bilibili", ResourcePacks.activeId)
        assertEquals("resource-packs/cn-bilibili", ResourcePacks.root())
        assertEquals("resource-packs/cn-bilibili/icons.json", ResourcePacks.asset("icons.json"))
    }

    @Test
    fun `resolves explicit pack ids without touching the active pack`() {
        assertEquals("resource-packs/tw-sonet", ResourcePacks.root(ResourcePacks.TW_SONET))
        assertEquals(
            "resource-packs/tw-sonet/vision/node_event_active.png",
            ResourcePacks.asset("vision/node_event_active.png", ResourcePacks.TW_SONET),
        )
        assertEquals(
            "resource-packs/tw-sonet/vision/node_event_active.png",
            ResourcePacks.asset("/vision/node_event_active.png", ResourcePacks.TW_SONET),
        )
        assertEquals(ResourcePacks.DEFAULT_ID, ResourcePacks.activeId)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects blank pack id`() {
        ResourcePacks.root("  ")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects blank relative path`() {
        ResourcePacks.asset("/")
    }

    @Test
    fun `loads the bundled tw-sonet pack`() {
        val bundled = bundledPack(ResourcePacks.TW_SONET)
        assertTrue("bundled tw-sonet pack is missing", bundled != null)

        val result = ResourcePackLoader().load(bundled!!)

        assertTrue("tw-sonet pack failed: $result", result is ResourcePackLoadResult.Success)
        val loaded = result as ResourcePackLoadResult.Success
        assertEquals(ResourcePacks.TW_SONET, loaded.data.manifest.packId)
        assertNotEquals("", loaded.data.manifest.version)
        assertTrue(loaded.data.characters.isNotEmpty())
        assertTrue(loaded.data.relics.isNotEmpty())
        assertTrue(loaded.data.workbook != null)
        assertTrue(loaded.data.eventOcr != null)
        assertTrue(loaded.data.icons != null)
    }

    @Test
    fun `tw-sonet bootstrap extends the mainland file inventory`() {
        val cn = bundledPack(ResourcePacks.CN_BILIBILI)!!
        val tw = bundledPack(ResourcePacks.TW_SONET)!!

        val cnFiles = cn.resolve("manifest.json").readText().normalizedFileList()
        val twFiles = tw.resolve("manifest.json").readText().normalizedFileList()

        assertTrue("tw-sonet manifest dropped mainland files", twFiles.containsAll(cnFiles))
        val cnOnDisk = cn.onDiskFiles()
        val twOnDisk = tw.onDiskFiles()
        assertTrue("tw-sonet is missing mainland files on disk", twOnDisk.containsAll(cnOnDisk))
        assertTrue("cn-bilibili manifest points at missing files", cnOnDisk.containsAll(cnFiles))
        assertTrue("tw-sonet manifest points at missing files", twOnDisk.containsAll(twFiles))
        // tw-sonet adds Taiwan-only assets on top of the mainland baseline (for example
        // vision/tw_entry/*.png); the extra manifest entries must match the extra files on disk.
        assertEquals(
            "tw-sonet extra files on disk differ from its extra manifest entries",
            twOnDisk - cnOnDisk,
            twFiles.toSet() - cnFiles.toSet(),
        )
    }

    @Test
    fun `resolves the startup pack override and falls back on unknown values`() {
        assertEquals("DK_RESOURCE_PACK", ResourcePacks.PACK_ENV)
        assertEquals(listOf("cn-bilibili", "tw-sonet"), ResourcePacks.KNOWN_IDS)
        assertEquals(ResourcePacks.DEFAULT_ID, ResourcePacks.resolveId(null))
        assertEquals(ResourcePacks.DEFAULT_ID, ResourcePacks.resolveId("  "))
        assertEquals(ResourcePacks.DEFAULT_ID, ResourcePacks.resolveId("tw-unknown"))
        assertEquals(ResourcePacks.TW_SONET, ResourcePacks.resolveId("tw-sonet"))
        assertEquals(ResourcePacks.TW_SONET, ResourcePacks.resolveId(" tw-sonet "))
        assertEquals(ResourcePacks.CN_BILIBILI, ResourcePacks.resolveId("cn-bilibili"))
        assertEquals(ResourcePacks.DEFAULT_ID, ResourcePacks.activeId)
    }

    private fun bundledPack(packId: String): File? = listOf(
        File("src/main/resources/assets/resource-packs/$packId"),
        File("desktop/core/src/main/resources/assets/resource-packs/$packId"),
    ).firstOrNull(File::isDirectory)

    private fun String.normalizedFileList(): List<String> = MANIFEST_JSON
        .decodeFromString(ResourcePackDocument.serializer(), this)
        .files

    private fun File.onDiskFiles(): Set<String> = walkTopDown()
        .filter(File::isFile)
        .map { it.relativeTo(this).invariantSeparatorsPath }
        .filter { it != "manifest.json" }
        .toSet()
}

private val MANIFEST_JSON = Json { ignoreUnknownKeys = true }
