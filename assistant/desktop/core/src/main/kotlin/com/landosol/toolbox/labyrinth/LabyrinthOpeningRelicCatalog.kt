package com.landosol.toolbox.labyrinth

import com.landosol.toolbox.gamedata.RelicResource
import com.landosol.toolbox.labyrinth.vision.EntryPixelRect
import com.landosol.toolbox.labyrinth.vision.LabyrinthRelicMatch
import com.landosol.toolbox.protocol.labyrinth.LabyrinthOpeningRelicState

/** Fixed grants from labyrinth_enter_guild and its type-26 labyrinth_enter_reward entries. */
class LabyrinthOpeningRelicCatalog(relics: List<RelicResource>) {
    private val byId = relics.associateBy(RelicResource::id)

    fun grants(state: LabyrinthOpeningRelicState?, frameRect: EntryPixelRect): LabyrinthOpeningRelicGrant {
        val pair = state?.let { FIXED_RELICS[it.guildId] } ?: return LabyrinthOpeningRelicGrant(emptyList(), false)
        val nodes = state.enhanceNodeIds?.takeIf { ids -> ids.all { it > 0 } }
        val ids = relicIds(state.guildId, nodes).map(Int::toString)
        val matches = ids.mapNotNull { id ->
            val relic = byId[id] ?: return@mapNotNull null
            val mark = LabyrinthRelicMark.fromLabel(relic.mark) ?: return@mapNotNull null
            val bonus = relic.markBonus.toIntOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
            if (relic.name.isBlank()) return@mapNotNull null
            LabyrinthRelicMatch(
                slotId = "opening:$id", relicId = id, displayName = relic.name,
                attribute = mark.label, attributeBonus = bonus.toString(), effect = relic.effect,
                confidence = 1.0, screenRect = frameRect, iconRect = frameRect,
                rarity = relic.rarity.toIntOrNull() ?: 0,
            )
        }
        // 第二件取得方式未確認的台服專屬公會：節點 31 下不能宣稱基線已知。
        val unknownSecond = pair.second == null && nodes?.contains(ADDITIONAL_RELIC_NODE_ID) == true
        return LabyrinthOpeningRelicGrant(matches, nodes != null && matches.size == ids.size && !unknownSecond)
    }

    companion object {
        const val ADDITIONAL_RELIC_NODE_ID = 31
        fun relicIds(guildId: Int, enhanceNodeIds: Set<Int>?): Set<Int> {
            val pair = FIXED_RELICS[guildId] ?: return emptySet()
            return setOfNotNull(pair.first.toInt(),
                pair.second?.toInt()?.takeIf { enhanceNodeIds?.contains(ADDITIONAL_RELIC_NODE_ID) == true })
        }

        private val FIXED_RELICS: Map<Int, Pair<String, String?>> = mapOf(
            1 to ("40001" to "50001"),
            2 to ("40002" to "50002"),
            3 to ("40003" to "50003"),
            4 to ("40004" to "50004"),
            5 to ("40005" to "50005"),
            6 to ("40006" to "50006"),
            7 to ("40007" to "50007"),
            8 to ("40008" to "50008"),
            9 to ("40009" to "50009"),
            10 to ("40010" to "50010"),
            // 11–14 是台服獨有公會：出發獎勵 4001x 已確認；5001x 是無系列遺物，取得途徑未實機確認，先不推定。
            11 to ("40011" to null),
            12 to ("40012" to null),
            13 to ("40013" to null),
            14 to ("40014" to null),
        )
    }
}

data class LabyrinthOpeningRelicGrant(val relics: List<LabyrinthRelicMatch>, val complete: Boolean)
