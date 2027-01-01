"""Crop server-specific entry/vision templates from real captures into a resource pack.

Each crop must match the template's ROI rectangle one-to-one: GradientTemplateMatcher maps the
template onto the frame ROI, so a template cropped at the same width and height as the ROI
avoids any resampling blur. Dimensions and sha256 in the pack's vision.json are refreshed for
every rewritten file that is tracked there.
"""

import hashlib
import json
import os
import sys

from PIL import Image

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CAPTURES_ROOT = os.path.join(ROOT, "docs", "captures")
DEFAULT_CAPTURE = os.path.join(CAPTURES_ROOT, "2026-12-25")
DEFAULT_PACK = os.path.join(
    ROOT, "assistant", "desktop", "core", "src", "main", "resources",
    "assets", "resource-packs", "tw-sonet",
)

# (capture file, (left, top, width, height), template path relative to <pack>/)
CROPS = [
    ("01_adventure.png", (0, 0, 294, 110), "vision/entry_adventure_header_standard.bmp"),
    ("51_after_invite.png", (855, 145, 210, 55), "vision/entry_joined_header_standard.bmp"),
    ("51_after_invite.png", (900, 840, 120, 60), "vision/entry_joined_close_standard.bmp"),
    ("99_event_a.png", (720, 35, 480, 120), "vision/event_single_choice_trigger_title.png"),
    ("104_relic_a.png", (635, 40, 650, 110), "vision/link_choice/link_choice_title.png"),
    ("104_relic_a.png", (650, 135, 620, 90), "vision/relic_choice/relic_choice_instruction.png"),
    ("105_relic_picked.png", (760, 50, 400, 75), "vision/item_reward/item_reward_title.png"),
    ("105_relic_picked.png", (800, 130, 360, 70), "vision/item_reward/item_reward_instruction.png"),
    ("63_battle_b.png", (1700, 36, 192, 50), "vision/battle_in_progress/battle_menu_button.png"),
    # TW adventure page places the 黎明界迷宮 label mid-right instead of CN's card position.
    ("01_adventure.png", (1673, 645, 164, 40), "vision/entry_labyrinth_entry.bmp"),
    # Second batch: TW artwork for anchors whose CN templates only scored 0.6-0.9.
    ("00_home.png", (1013, 940, 129, 134), "vision/adventure.bmp"),
    ("02_labyrinth_lobby.png", (1118, 578, 130, 58), "vision/entry_dawn_start_standard.bmp"),
    ("02_labyrinth_lobby.png", (989, 655, 266, 45), "vision/entry_dawn_ticket_label_standard.bmp"),
    ("49_role_select.png", (50, 55, 1820, 65), "vision/entry_selection_header_standard.bmp"),
    ("49_role_select.png", (1534, 137, 321, 50), "vision/entry_selection_count_none_standard.bmp"),
    ("50_role_3picked.png", (1534, 137, 321, 50), "vision/entry_selection_count_complete_standard.bmp"),
    ("49_role_select.png", (1427, 899, 415, 95), "vision/entry_invite_disabled_standard.bmp"),
    ("50_role_3picked.png", (1427, 899, 415, 95), "vision/entry_invite_enabled_standard.bmp"),
    ("55_map_area1.png", (37, 927, 115, 126), "vision/entry_node_characters_standard.bmp"),
    ("55_map_area1.png", (170, 927, 135, 126), "vision/entry_node_relics_standard.bmp"),
    ("55_map_area1.png", (1200, 928, 323, 95), "vision/entry_node_retreat_standard.bmp"),
    ("55_map_area1.png", (1550, 928, 320, 95), "vision/entry_node_return_standard.bmp"),
    ("59_after_challenge.png", (40, 35, 1840, 90), "vision/battle_team_selection/battle_team_selection_header.png"),
    ("59_after_challenge.png", (70, 140, 1040, 80), "vision/battle_team_selection/battle_team_selection_filter_bar.png"),
    ("61_team_built.png", (1180, 858, 97, 97), "vision/special_equipment/special_equipment_battle_team_button.png"),
    ("61_team_built.png", (1285, 850, 270, 110), "vision/battle_team_selection/battle_team_selection_cancel_button.png"),
    ("67_after_win.png", (1412, 966, 414, 92), "vision/battle_result/battle_result_next_button.png"),
    ("67_after_win.png", (700, 270, 540, 82), "vision/battle_result/battle_result_reward_banner.png"),
    ("99_event_a.png", (545, 805, 295, 145), "vision/event_single_choice_select_button.png"),
    ("104_relic_a.png", (845, 210, 230, 70), "vision/link_choice/link_choice_remaining.png"),
    ("105_relic_picked.png", (745, 895, 430, 140), "vision/item_reward/item_reward_close.png"),
    # Third batch: the TW character-join reward page (70/93), link-mark choice page (76/77)
    # and the battle challenge preview button (57/84) replaced CN-only artwork.
    ("76_mark_1.png", (650, 135, 620, 90), "vision/link_choice/link_choice_instruction.png"),
    ("70_after_step2.png", (680, 35, 580, 120), "vision/initial_role_reward/initial_role_reward_title.png"),
    ("70_after_step2.png", (680, 150, 570, 75), "vision/initial_role_reward/initial_role_reward_instruction.png"),
    ("70_after_step2.png", (260, 810, 290, 155), "vision/initial_role_reward/initial_role_reward_select_button.png"),
    ("57_after_move_ok.png", (1420, 850, 440, 125), "vision/battle_challenge/battle_challenge_button.png"),
    # Fourth batch: shop (list / purchase / exit confirmation) and special-equipment (EX gear)
    # dialogs, cropped from the D6 run under docs/captures/2026-12-26/ (dated prefix, see
    # resolve_capture). Every rectangle equals the 1920x1080 ROI in
    # LabyrinthEntryFrameProcessor.DEFINITIONS. The purchase-confirmation title is taken from
    # the y=133 candidate (the TW client renders it 8 px lower than the y=125 legacy slot) and
    # the OK button from the exit confirmation at y=706 (the purchase confirmation sits at the
    # y=832 candidate; both buttons are the same artwork, ncc 0.985).
    ("2026-12-26/265_area5_shop_page.png", (850, 50, 220, 75), "vision/shop/shop_title.png"),
    ("2026-12-26/265_area5_shop_page.png", (700, 130, 520, 75), "vision/shop/shop_instruction.png"),
    ("2026-12-26/265_area5_shop_page.png", (1420, 900, 430, 115), "vision/shop/shop_close_button.png"),
    ("2026-12-26/265_area5_shop_page.png", (350, 480, 290, 90), "vision/shop/shop_buy_button.png"),
    ("2026-12-26/265_area5_shop_page.png", (500, 930, 350, 85), "vision/shop/shop_refresh_button.png"),
    ("2026-12-26/267_area5_shop_buy_confirm.png", (750, 133, 420, 75),
     "vision/shop/shop_purchase_confirmation_title.png"),
    ("2026-12-26/268_area5_shop_bought.png", (750, 258, 420, 75),
     "vision/shop/shop_purchase_complete_title.png"),
    ("2026-12-26/273_area5_shop_exit.png", (750, 240, 420, 75),
     "vision/shop/shop_exit_confirmation_title.png"),
    ("2026-12-26/273_area5_shop_exit.png", (980, 706, 400, 80),
     "vision/shop/shop_exit_confirm_button.png"),
    ("2026-12-26/15_ex_equip.png", (46, 42, 50, 58),
     "vision/special_equipment/special_equipment_dialog_anchor.png"),
    ("2026-12-26/15_ex_equip.png", (835, 59, 264, 54),
     "vision/special_equipment/special_equipment_dialog_title.png"),
    ("2026-12-26/15_ex_equip.png", (995, 922, 387, 71),
     "vision/special_equipment/special_equipment_auto_button.png"),
    # 15 shows 確定裝備 dimmed (disabled) right after 自動裝備; 17 shows it enabled.
    ("2026-12-26/17_ex_auto_done.png", (1428, 917, 396, 81),
     "vision/special_equipment/special_equipment_equip_confirm_enabled.png"),
    ("2026-12-26/15_ex_equip.png", (1428, 917, 396, 81),
     "vision/special_equipment/special_equipment_equip_confirm_disabled.png"),
    ("2026-12-26/16_ex_auto.png", (760, 56, 400, 58),
     "vision/special_equipment/special_equipment_auto_dialog_anchor.png"),
    ("2026-12-26/16_ex_auto.png", (982, 917, 396, 91),
     "vision/special_equipment/special_equipment_auto_dialog_confirm_button.png"),
    # Fifth batch: TW cold-start screens (title / launch loading / Now Loading / home level /
    # announcement), cropped from docs/captures/2026-12-26/cold_*.png. The six new-ROI rects
    # equal the TW 1920x1080 candidates added to LabyrinthEntryFrameProcessor.DEFINITIONS; the
    # announcement pair matches the mapped wide geometry (39,52,1843,150)/(766,905,406,113).
    ("2026-12-26/cold_title.png", (445, 640, 1030, 315), "vision/entry_title_logo.bmp"),
    # 标题页每局随机换背景场景；Touch To Start 模板取中性暖色场景（cold_title_scene2.png）
    # 并收紧到文字本身，使亮/暗场景的梯度与亮度相关性都保持为正（实测 0.70/0.98）。
    ("2026-12-26/cold_title_scene2.png", (764, 980, 392, 54), "vision/entry_tap_prompt.bmp"),
    ("2026-12-26/cold_loading.png", (808, 990, 164, 42), "vision/entry_loading_notice_standard.bmp"),
    ("2026-12-26/cold_loading.png", (534, 1030, 64, 28), "vision/entry_loading_progress.bmp"),
    ("2026-12-26/cold_now_loading.png", (1495, 42, 380, 64), "vision/entry_data_connecting.bmp"),
    ("2026-12-26/cold_now_loading.png", (1524, 956, 302, 64), "vision/entry_loading_indicator.bmp"),
    ("2026-12-26/cold_home.png", (40, 53, 99, 35), "vision/entry_home_level.bmp"),
    ("2026-12-26/cold_announcement.png", (39, 52, 1843, 150), "vision/entry_announcement_header.bmp"),
    ("2026-12-26/cold_announcement.png", (766, 905, 406, 113), "vision/entry_announcement_close.bmp"),
    # 第六批：墨丘利財團公会开局遗物「高貴紫藤」的「迷宮遺物效果」弹窗（2027-01-01 实机）。
    # 台服标题与固定第二行「獲得以下的道具。」字形与国服不同，替换掉 tw-sonet 沿用的
    # 简体模板；两枚矩形仍等于 DEFINITIONS 中对应锚点的 1920x1080 ROI。
    ("2027-01-01/mercury_relic_effect.png", (760, 50, 400, 75),
     "vision/item_reward/relic_effect_title.png"),
    ("2027-01-01/mercury_relic_effect.png", (819, 186, 264, 36),
     "vision/item_reward/relic_effect_instruction.png"),
]

# Taiwan-only entry pages (guild selection, difficulty panel, departure confirmation) have no
# mainland counterpart. These templates are created on the first run and registered in
# vision.json; main() also appends them to manifest.json so the pack loader resolves them.
NEW_TEMPLATES = {
    "vision/tw_entry/tw_guild_guide.png": ("entry.tw_guild.guide", "guild_select"),
    "vision/tw_entry/tw_guild_difficulty_switch.png": (
        "entry.tw_guild.difficulty_switch", "guild_select"
    ),
    "vision/tw_entry/tw_guild_difficulty_six.png": (
        "entry.tw_guild.difficulty_six", "guild_select"
    ),
    "vision/tw_entry/tw_guild_difficulty_seven.png": (
        "entry.tw_guild.difficulty_seven", "guild_select"
    ),
    "vision/tw_entry/tw_guild_difficulty_nine.png": (
        "entry.tw_guild.difficulty_nine", "guild_select"
    ),
    "vision/tw_entry/tw_guild_gourmet_name.png": (
        "entry.tw_guild.gourmet_name", "guild_select"
    ),
    "vision/tw_entry/tw_guild_select_button.png": (
        "entry.tw_guild.select_button", "guild_select"
    ),
    # 停靠位 2（破曉之星）：名牌是两行字，与停靠位 1 的美食殿堂单行名牌几何不同；
    # 按钮与停靠位 1 同一美术，但位置右移 540px，因此使用独立 ROI/模板避免同 id 取 max。
    "vision/tw_entry/tw_guild_dawnstar_name.png": (
        "entry.tw_guild.dawnstar_name", "guild_select"
    ),
    "vision/tw_entry/tw_guild_select_button_dawnstar.png": (
        "entry.tw_guild.select_button_dawnstar", "guild_select"
    ),
    "vision/tw_entry/tw_difficulty_title.png": ("entry.tw_difficulty.title", "difficulty_select"),
    "vision/tw_entry/tw_difficulty_cancel.png": (
        "entry.tw_difficulty.cancel", "difficulty_select"
    ),
    "vision/tw_entry/tw_depart_title.png": ("entry.tw_depart.title", "depart_confirm"),
    "vision/tw_entry/tw_depart_cancel.png": ("entry.tw_depart.cancel", "depart_confirm"),
    "vision/tw_entry/tw_depart_difficulty_six.png": (
        "entry.tw_depart.difficulty_six", "depart_confirm"
    ),
    "vision/tw_entry/tw_depart_difficulty_seven.png": (
        "entry.tw_depart.difficulty_seven", "depart_confirm"
    ),
    "vision/tw_entry/tw_depart_difficulty_nine.png": (
        "entry.tw_depart.difficulty_nine", "depart_confirm"
    ),
    "vision/tw_entry/tw_depart_go.png": ("entry.tw_depart.go", "depart_confirm"),
    "vision/tw_entry/tw_depart_reward_title.png": (
        "entry.tw_depart_reward.title", "depart_reward"
    ),
}

NEW_CROPS = [
    # Guild selection page (45_guild_d6.png shows difficulty 6; 03_guild_select.png shows 9).
    # The difficulty digit ROI is cropped tight to the glyph: the surrounding shield icon is
    # identical for every digit and used to push the 6-vs-9 score above 0.85.
    ("45_guild_d6.png", (776, 150, 420, 54), "vision/tw_entry/tw_guild_guide.png"),
    ("45_guild_d6.png", (1618, 116, 134, 38), "vision/tw_entry/tw_guild_difficulty_switch.png"),
    ("45_guild_d6.png", (1676, 64, 28, 36), "vision/tw_entry/tw_guild_difficulty_six.png"),
    # Digit 9 is the realistic wrong value; its score against the 6 template stays ~0.83
    # because curved glyphs correlate, so the planner compares both anchors.
    ("03_guild_select.png", (1676, 64, 28, 36), "vision/tw_entry/tw_guild_difficulty_nine.png"),
    ("45_guild_d6.png", (196, 675, 188, 54), "vision/tw_entry/tw_guild_gourmet_name.png"),
    ("45_guild_d6.png", (150, 772, 274, 142), "vision/tw_entry/tw_guild_select_button.png"),
    # 停靠位 2「破曉之星」：285_after_change.png（与实机 run10 003 帧像素一致）实测按钮模板
    # 最佳匹配 (690,772) ncc 0.9979（dock3 在 +540），名牌两行墨迹 bbox x765..882/y656..749，
    # 四周按 gourmet ROI 的内边距（左 8 右 9 上 8 下 8）扩为 (757,648,134,109)。
    ("2026-12-26/285_after_change.png", (757, 648, 134, 109),
     "vision/tw_entry/tw_guild_dawnstar_name.png"),
    ("2026-12-26/285_after_change.png", (690, 772, 274, 142),
     "vision/tw_entry/tw_guild_select_button_dawnstar.png"),
    # Difficulty panel (難度 rows; 變更 is disabled on 41 and enabled on 44, so only the
    # always-stable title and cancel button identify the panel).
    ("41_diff_top.png", (840, 58, 244, 54), "vision/tw_entry/tw_difficulty_title.png"),
    ("41_diff_top.png", (544, 911, 398, 96), "vision/tw_entry/tw_difficulty_cancel.png"),
    # Departure confirmation (46_depart_confirm_d6.png shows difficulty 6; 23 shows 9).
    ("46_depart_confirm_d6.png", (836, 58, 262, 54), "vision/tw_entry/tw_depart_title.png"),
    ("46_depart_confirm_d6.png", (307, 901, 408, 96), "vision/tw_entry/tw_depart_cancel.png"),
    ("46_depart_confirm_d6.png", (811, 939, 25, 28), "vision/tw_entry/tw_depart_difficulty_six.png"),
    ("23_depart_confirm.png", (811, 939, 25, 28), "vision/tw_entry/tw_depart_difficulty_nine.png"),
    ("46_depart_confirm_d6.png", (1199, 902, 422, 98), "vision/tw_entry/tw_depart_go.png"),
    # 出發獎勵 popup shown right after departing; same modal shell as 取得道具 but a different
    # title, so the title text alone tells the two apart.
    ("25_after_depart_7s.png", (872, 62, 176, 44), "vision/tw_entry/tw_depart_reward_title.png"),
    # 2026-12-26 实验把测试难度统一切到 7（docs/d7-playbook.md §1）。285 是切换后的公会
    # 选择页（首站 美食殿堂、右上 難度 7），334 是慈樂之音的 D7 出发确认框；数字 ROI 与
    # 6/9 模板完全一致。
    ("2026-12-26/285_after_change.png", (1676, 64, 28, 36),
     "vision/tw_entry/tw_guild_difficulty_seven.png"),
    ("2026-12-26/334_confirm.png", (811, 939, 25, 28),
     "vision/tw_entry/tw_depart_difficulty_seven.png"),
]


def sha256_file(path):
    digest = hashlib.sha256()
    with open(path, "rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def resolve_capture(capture_dir, source_name):
    """Return the capture path: the explicit directory first, then docs/captures/<source_name>
    for entries that carry a dated prefix (for example `2026-12-26/265_area5_shop_page.png`)."""
    candidate = os.path.join(capture_dir, source_name)
    if os.path.isfile(candidate):
        return candidate
    dated = os.path.join(CAPTURES_ROOT, source_name)
    if os.path.isfile(dated):
        return dated
    raise SystemExit("missing capture: " + candidate)


def main():
    capture_dir = sys.argv[1] if len(sys.argv) > 1 else DEFAULT_CAPTURE
    pack_dir = sys.argv[2] if len(sys.argv) > 2 else DEFAULT_PACK
    manifest_path = os.path.join(pack_dir, "vision.json")
    with open(manifest_path, encoding="utf-8", newline="") as stream:
        original = stream.read()
    manifest = json.loads(original)
    newline = "\r\n" if "\r\n" in original else "\n"
    by_file = {asset["file"]: asset for asset in manifest["assets"]}

    added_files = []
    for source_name, (left, top, width, height), relative in CROPS + NEW_CROPS:
        source_path = resolve_capture(capture_dir, source_name)
        target_path = os.path.join(pack_dir, *relative.split("/"))
        created = not os.path.isfile(target_path)
        if created:
            spec = NEW_TEMPLATES.get(relative)
            if spec is None:
                raise SystemExit("missing template: " + target_path)
            os.makedirs(os.path.dirname(target_path), exist_ok=True)
            mode = "RGB"
        else:
            with Image.open(target_path) as old:
                mode = old.mode
        with Image.open(source_path) as source:
            frame = source.convert("RGB")
            if left < 0 or top < 0 or left + width > frame.width or top + height > frame.height:
                raise SystemExit("crop outside frame: %s %s" % (source_name, (left, top, width, height)))
            crop = frame.crop((left, top, left + width, top + height))
        if mode == "RGBA":
            crop = crop.convert("RGBA")
        elif mode != "RGB":
            raise SystemExit("unsupported template mode %s: %s" % (mode, target_path))
        crop.save(target_path)
        asset = by_file.get(relative)
        if asset is not None:
            asset["width"] = width
            asset["height"] = height
            asset["sha256"] = sha256_file(target_path)
            tracked = "updated " + asset["id"]
        elif created:
            asset_id, anchor = NEW_TEMPLATES[relative]
            manifest["assets"].append({
                "id": asset_id,
                "file": relative,
                "kind": "template",
                "width": width,
                "height": height,
                "sha256": sha256_file(target_path),
                "anchor": anchor,
            })
            by_file[relative] = manifest["assets"][-1]
            added_files.append(relative)
            tracked = "created " + asset_id
        else:
            tracked = "not tracked in vision.json"
        print("%-62s %4dx%3d <- %s %s (%s)" % (relative, width, height, source_name, (left, top), tracked))

    text = (json.dumps(manifest, ensure_ascii=False, indent=2) + "\n").replace("\n", newline)
    with open(manifest_path, "w", encoding="utf-8", newline="") as stream:
        stream.write(text)
    print("rewrote", manifest_path)

    if added_files:
        pack_manifest_path = os.path.join(pack_dir, "manifest.json")
        with open(pack_manifest_path, encoding="utf-8", newline="") as stream:
            pack_original = stream.read()
        pack_manifest = json.loads(pack_original)
        pack_newline = "\r\n" if "\r\n" in pack_original else "\n"
        files = pack_manifest["files"]
        for relative in added_files:
            if relative not in files:
                files.append(relative)
        pack_text = (json.dumps(pack_manifest, ensure_ascii=False, indent=2) + "\n").replace("\n", pack_newline)
        with open(pack_manifest_path, "w", encoding="utf-8", newline="") as stream:
            stream.write(pack_text)
        print("registered %d new files in %s" % (len(added_files), pack_manifest_path))


if __name__ == "__main__":
    main()
