package com.landosol.toolbox.labyrinth

import com.landosol.toolbox.core.AppContext
import com.landosol.toolbox.gamedata.ResourcePacks

class LabyrinthRoleDecisionDataLoader(
    private val context: AppContext,
) {
    fun load(): LabyrinthRoleDecisionDataResult = runCatching {
        context.assets.open(ASSET_PATH).bufferedReader().use { it.readText() }
    }.fold(
        onSuccess = LabyrinthRoleDecisionDataParser::parse,
        onFailure = { failure ->
            LabyrinthRoleDecisionDataResult.Unavailable(
                "未加载角色决策资料 $ASSET_PATH：${failure.message ?: "文件不存在"}",
            )
        },
    )

    companion object {
        val ASSET_PATH: String get() = ResourcePacks.asset("labyrinth-role-decision.json")
    }
}
