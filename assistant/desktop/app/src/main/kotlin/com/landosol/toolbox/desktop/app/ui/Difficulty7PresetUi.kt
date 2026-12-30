package com.landosol.toolbox.desktop.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.landosol.toolbox.desktop.app.control.ControlSessionUi
import com.landosol.toolbox.desktop.app.ui.theme.DesktopCorners
import com.landosol.toolbox.labyrinth.config.StrategyLibrary
import com.landosol.toolbox.labyrinth.kernel.planning.ShopPolicyPreset
import com.landosol.toolbox.labyrinth.preset.Difficulty7Guild1Preset

/** 「开局与路线设置」里的难度 7 · 美食殿堂预设入口；只改当前 draft，用户点保存后生效。 */
@Composable
internal fun Difficulty7Guild1RerollPreset(enabled: Boolean, onApply: () -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("预设：${Difficulty7Guild1Preset.NAME}", style = MaterialTheme.typography.labelLarge)
            Text(
                "公会设为美食殿堂、难度 7；3 层只接受厄勒克特拉夫人 / 冰霜獵犬 / 碎裂魔像 / 猛毒火蠑螈（排除闇黑石像鬼），" +
                    "5 层只接受狂怒綠龍 / 賈巴沃克 / 究極守護獸 / 哥布林領主（排除奇美拉）；" +
                    "默认已拿到局外商店折扣强化（区域 4 四星遗物按 7,499 计价，原价 9,999）。" +
                    "保留当前尝试次数与刷分目标等个人设置，保存后生效。",
                style = MaterialTheme.typography.bodySmall,
                color = Muted,
            )
        }
        OutlinedButton(
            onClick = onApply,
            enabled = enabled,
            shape = MaterialTheme.shapes.small,
        ) { Text("套用预设") }
    }
}

/** 策略页普通规则分区的难度 7 · 美食殿堂预设入口；只新增/启用普通规则，不改全局规则。 */
@Composable
internal fun Difficulty7Guild1StrategyPresetCard(
    graph: ControlSessionUi,
    actions: UiActions,
    library: StrategyLibrary,
) {
    val existing = library.profiles.firstOrNull { it.name == Difficulty7Guild1Preset.NAME }
    Surface(
        Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        shape = DesktopCorners.lg,
        border = BorderStroke(1.dp, Line),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("预设：${Difficulty7Guild1Preset.NAME}", style = MaterialTheme.typography.titleMedium)
            Text(
                "依据难度 7 攻略：遗物以弱体 15 为主线（加速/守备 4 门槛），开局与路线请到「开局与路线」套用同名预设。" +
                    "默认已拿到局外商店折扣强化（区域 4 四星遗物按 7,499 计价，原价 9,999）。",
                style = MaterialTheme.typography.bodySmall,
                color = Muted,
            )
            Text(
                "商店自动联动「D7 商店预设」：区域 1–3 预留 4,500 卢币、不买印记不刷新（可花上限 = 余额 − 4,500）；" +
                    "区域 4 只买 7,499 四星遗物（弱体 15 优先，满 15 后 守備 > 加速 > 會心 > 強化）；区域 5 花完余额并允许刷新。" +
                    "官方分最大化商店预设保留给其他用途，等待国服进度追上后再接入适配。",
                style = MaterialTheme.typography.bodySmall,
                color = Muted,
            )
            Text(
                "只写入普通规则（不改全局规则与其他策略）；同名策略已存在时不会覆盖你的其他修改，仅补齐 D7 商店预设联动。",
                style = MaterialTheme.typography.bodySmall,
                color = Muted,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        actions.run {
                            if (existing != null) {
                                val needsPreset = existing.settings.shopPolicyPreset != ShopPolicyPreset.D7
                                if (needsPreset) {
                                    graph.labyrinthStrategySettings.edit(
                                        existing,
                                        existing.settings.copy(shopPolicyPreset = ShopPolicyPreset.D7),
                                    )
                                }
                                graph.labyrinthStrategySettings.activate(existing.id)
                                actions.message = if (needsPreset) {
                                    "已启用「${Difficulty7Guild1Preset.NAME}」普通规则，并同步为 D7 商店预设。"
                                } else {
                                    "已启用「${Difficulty7Guild1Preset.NAME}」普通规则。"
                                }
                            } else {
                                val id = graph.labyrinthStrategySettings.add(
                                    Difficulty7Guild1Preset.NAME,
                                    Difficulty7Guild1Preset.NOTE,
                                    Difficulty7Guild1Preset.strategy,
                                )
                                graph.labyrinthStrategySettings.activate(id)
                                actions.message = "已创建并启用「${Difficulty7Guild1Preset.NAME}」普通规则（已联动 D7 商店预设）；开局与路线请在「开局与路线」套用同名预设。"
                            }
                        }
                    },
                    enabled = !actions.working,
                    shape = MaterialTheme.shapes.small,
                ) { Text(if (existing != null) "启用预设策略" else "创建并启用预设策略") }
            }
        }
    }
}
