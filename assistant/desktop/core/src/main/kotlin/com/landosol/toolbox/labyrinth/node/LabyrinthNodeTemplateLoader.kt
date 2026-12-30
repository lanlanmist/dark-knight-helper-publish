package com.landosol.toolbox.labyrinth.node

import com.landosol.toolbox.core.AppContext
import com.landosol.toolbox.gamedata.ResourcePacks
import com.landosol.toolbox.vision.NativeBitmapCodec
import com.landosol.toolbox.vision.PixelImage
import java.lang.ref.SoftReference
import java.util.WeakHashMap

/** Loads node templates from the selected resource pack. */
class LabyrinthNodeTemplateLoader(
    private val context: AppContext,
) {
    fun load(): NodeTemplateSet {
        val key = context.assets.cacheKey
        synchronized(CACHE) {
            CACHE[key]?.get()?.let { return it }
        }
        val loaded = NodeTemplateSet(
            templates = TEMPLATE_PATHS.mapValues { (_, path) -> loadImage(path) },
            // Optional: only the Taiwan pack ships battle difficulty labels (NORMAL / EXTREME).
            battleLabelTemplates = LABEL_TEMPLATE_PATHS.mapNotNull { (blockType, path) ->
                runCatching { blockType to loadImage(path) }.getOrNull()
            }.toMap(),
        )
        synchronized(CACHE) {
            CACHE[key]?.get()?.let { return it }
            CACHE[key] = SoftReference(loaded)
        }
        return loaded
    }

    private fun loadImage(path: String): PixelImage {
        val bitmap = context.assets.open(path).use { input ->
            requireNotNull(NativeBitmapCodec.decodeStream(input)) { "Cannot decode node template: $path" }
        }
        return bitmap.copyToPixelImage().also { bitmap.recycle() }
    }

    internal companion object {
        private val CACHE = WeakHashMap<ClassLoader, SoftReference<NodeTemplateSet>>()
        val ROOT: String get() = ResourcePacks.asset("vision")
        val TEMPLATE_PATHS: Map<String, String>
            get() = mapOf(
            "node.normal_battle.active" to "$ROOT/node_normal_battle_active.png",
            "node.normal_battle.active.bottom" to "$ROOT/node_normal_battle_active_bottom.png",
            "node.normal_battle.inactive" to "$ROOT/node_normal_battle_inactive.png",
            "node.normal_battle.inactive.bottom" to "$ROOT/node_normal_battle_inactive_bottom.png",
            "node.normal_battle.inactive.video" to "$ROOT/node_normal_battle_inactive_video.png",
            "node.ex_battle.inactive" to "$ROOT/node_ex_battle_inactive.png",
            "node.boss.yellow" to "$ROOT/node_boss_yellow.png",
            "node.boss.dragon" to "$ROOT/node_boss_dragon.png",
            "node.boss.platform" to "$ROOT/node_boss_platform.png",
            "node.clear" to "$ROOT/node_clear.png",
            // Blue cube = 迷宫遗物.
            "node.relic.active" to "$ROOT/node_relic_active.png",
            "node.relic.inactive" to "$ROOT/node_relic_inactive.png",
            "node.relic.map" to "$ROOT/node_relic_map.png",
            "node.event.active" to "$ROOT/node_event_active.png",
            "node.event.active.bottom" to "$ROOT/node_event_active_bottom.png",
            "node.event.inactive" to "$ROOT/node_event_inactive.png",
            "node.event.inactive.bottom" to "$ROOT/node_event_inactive_bottom.png",
            // Pink 印记 statue = 连结.
            "node.link.active" to "$ROOT/node_link_active.png",
            "node.link.active.map" to "$ROOT/node_link_map.png",
            "node.link.inactive" to "$ROOT/node_link_inactive.png",
            "node.shop.active" to "$ROOT/node_shop_active.png",
        )
        /**
         * TW battle cards print an English difficulty capsule (NORMAL / EXTREME / HELL) below the
         * rewards. Only NORMAL and EXTREME ship crops: HELL must stay unrecognised so the planner
         * never steps onto it.
         */
        val LABEL_TEMPLATE_PATHS: Map<Int, String>
            get() = mapOf(
                LabyrinthNodeTypes.NORMAL_BATTLE to "$ROOT/node_label/node_label_normal.png",
                LabyrinthNodeTypes.EX_BATTLE to "$ROOT/node_label/node_label_extreme.png",
            )
    }
}
