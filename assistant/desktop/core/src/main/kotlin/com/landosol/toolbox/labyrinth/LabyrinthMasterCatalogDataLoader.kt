package com.landosol.toolbox.labyrinth

import com.landosol.toolbox.core.AppContext
import com.landosol.toolbox.gamedata.ResourcePacks

class LabyrinthMasterCatalogDataLoader(
    private val context: AppContext,
) {
    fun load(): LabyrinthMasterCatalogDataResult = runCatching {
        context.assets.open(ASSET_PATH).bufferedReader().use { it.readText() }
    }.fold(
        onSuccess = LabyrinthMasterCatalogDataParser::parse,
        onFailure = { failure ->
            LabyrinthMasterCatalogDataResult.Unavailable(
                "未加载台服 master 目录资料 $ASSET_PATH：${failure.message ?: "文件不存在"}",
            )
        },
    )

    companion object {
        val ASSET_PATH: String get() = ResourcePacks.asset("labyrinth-master-catalog.json")
    }
}
