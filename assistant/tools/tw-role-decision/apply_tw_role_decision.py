# -*- coding: utf-8 -*-
"""Fill the taiwan-sonet (tw-sonet) rule-based role-decision fallback profiles.

The tw-sonet resource pack starts as a copy of the CN database-v2 profiles.  Characters
that the CN combat model never covered stay on ``modelStatus = "unavailable"`` with an
empty userScore.  This script fills those rows from two Taiwan-side sources:

* ``gamewith-92923.json``: GameWith 全キャラ評価一覧 (0-10) snapshot, calibrated into
  the shared 0-100 ``userScore`` scale with the isotonic map measured against the CN
  workbook scores (``GAMEWITH_TO_USER_SCORE``).
* ``master.mdb`` (TW): the obfuscated unit / unit_skill / skill tables give attack type,
  position and traditional-Chinese skill text.  The text is parsed with the TW wording
  rules below to derive support/functions/potentials in the same shape that the CN
  generator uses for its skill-text fallback.

Only rows whose combat model is missing are touched:

* ``unavailable`` + null ``userScore`` + present in the TW master: derive a full
  skill-text fallback profile (``dataConfidence.support = "skill-text-fallback"``).
  A character without any skill text (4031) only receives its master facts and stays
  non-strict-ready (support confidence ``missing``).
* ``1403`` (媞雅) is missing from the bundled decision file: a new profile is inserted.
* ``1701`` collides with the mainland-only 环奈 in the CN roster, while TW master unit
  170101 is 吉塔 (the same character as 1057): its name, attribute and job come from the
  TW master/catalog and its GameWith score comes from ジータ.
* ``database-v2`` rows with a null ``userScore`` (only 1371) only receive the score.

The ``source``/``scoring``/``roleChoice``/``teamPlan`` blocks are preserved verbatim.
Output keeps the repository's CRLF formatting, two-space indentation and sorted ids.

Usage:
    python desktop/tools/tw-role-decision/apply_tw_role_decision.py --dry-run \
        --report .cache/tw-role-decision-report.txt
    python desktop/tools/tw-role-decision/apply_tw_role_decision.py
"""

import argparse
import json
import re
import sqlite3
import unicodedata
from pathlib import Path


HERE = Path(__file__).resolve().parent
ROOT = HERE.parent.parent
RESOURCE_PACKS = ROOT / "desktop/core/src/main/resources/assets/resource-packs"
TW_PACK = RESOURCE_PACKS / "tw-sonet"
DECISION_PATH = TW_PACK / "labyrinth-role-decision.json"
CATALOG_PATH = TW_PACK / "labyrinth-master-catalog.json"
ROSTER_PATH = TW_PACK / "characters.landosolroster.json"
GAMEWITH_PATH = HERE / "gamewith-92923.json"
DEFAULT_MASTER_PATH = ROOT.parent / ".cache" / "master_tw.mdb"

UNIT_ID_ANCHORS = {
    100101, 100301, 101101, 102301, 105901, 107501,
    108801, 108901, 109101, 117101, 122501, 124201,
}
SKILL_ID_RANGE = range(1_000_000, 100_000_000)

# A brand-new row must be listed explicitly so unseen catalog NPC entries never leak in.
NEW_CHARACTER_IDS = ("1403",)
# TW master unit 170101 is 吉塔 (a 1057 outfit); the CN-only 环奈 must not keep the id.
DISPLAY_NAME_OVERRIDES = {"1701": "吉塔"}
# Fallbacks when the CN roster entry does not exist or names a different character:
# 1403 媞雅 is not in characters.landosolroster.json (GameWith row ティア), and 1701
# resolves to the same Djeeta row as 1057 (roster alias ジータ).
GAMEWITH_NAME_OVERRIDES = {"1403": "ティア", "1701": "ジータ"}

ROLE_MULTIPLIER = {
    "攻击者": 1.00,
    "破防者": 0.82,
    "减益者": 0.68,
    "增幅者": 0.48,
    "增益者": 0.45,
    "掩护者": 0.32,
    "治疗者": 0.22,
}

# Pool-adjacent-violators calibration of GameWith 0-9.9 scores onto the CN userScore
# scale (308 matched pairs, MAE 11.76 vs 12.21 for the raw score anchors).  Keys are
# GameWith scores in tenths; values are rounded half-up to one decimal.
GAMEWITH_TO_USER_SCORE = {
    60: 43.3,
    65: 45.7, 70: 45.7, 75: 45.7,
    80: 46.1,
    81: 49.6, 82: 49.6, 83: 49.6, 84: 49.6, 85: 49.6,
    86: 56.3, 87: 56.3, 88: 56.3, 89: 56.3, 90: 56.3,
    91: 61.4, 92: 61.4,
    93: 63.3,
    94: 72.2,
    95: 86.7, 96: 86.7,
    97: 91.7,
    98: 93.4, 99: 93.4,
    100: 100.0,
}


# --------------------------------------------------------------------------- master.mdb


def quote_identifier(value: str) -> str:
    if not re.fullmatch(r"[A-Za-z0-9_]{1,128}", value):
        raise ValueError(f"unsafe sqlite identifier: {value}")
    return f'"{value}"'


def sqlite_schemas(connection: sqlite3.Connection) -> list[dict]:
    output = []
    table_names = [
        row[0]
        for row in connection.execute(
            "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' ORDER BY name"
        )
    ]
    for table_name in table_names:
        columns = []
        for row in connection.execute(f"PRAGMA table_info({quote_identifier(table_name)})"):
            columns.append({"name": row[1], "type": str(row[2] or "").upper(), "pk": int(row[5] or 0)})
        if columns:
            output.append({"name": table_name, "columns": columns})
    return output


def single_integer_pk(schema: dict) -> str | None:
    primary = sorted((column for column in schema["columns"] if column["pk"] > 0), key=lambda column: column["pk"])
    if len(primary) == 1 and primary[0]["type"] == "INTEGER":
        return primary[0]["name"]
    return None


def primary_key_hits(connection: sqlite3.Connection, schema: dict, values: set[int]) -> int:
    pk = single_integer_pk(schema)
    if not pk or not values:
        return 0
    table = quote_identifier(schema["name"])
    column = quote_identifier(pk)
    ordered = sorted(set(values))
    hits = 0
    for chunk_start in range(0, len(ordered), 300):
        chunk = ordered[chunk_start:chunk_start + 300]
        placeholders = ",".join("?" for _ in chunk)
        hits += len(connection.execute(
            f"SELECT DISTINCT {column} FROM {table} WHERE {column} IN ({placeholders})",
            chunk,
        ).fetchall())
    return hits


def resolve_unit_tables(connection: sqlite3.Connection) -> tuple[dict, dict, dict]:
    """Locate the obfuscated unit / unit_skill / skill tables by content, not by name."""
    schemas = sqlite_schemas(connection)

    def counts(schema: dict) -> tuple[int, int, int]:
        return (
            sum(column["type"] == "INTEGER" for column in schema["columns"]),
            sum(column["type"] == "TEXT" for column in schema["columns"]),
            sum(column["type"] == "REAL" for column in schema["columns"]),
        )

    unit_candidates = []
    for schema in schemas:
        integer_count, text_count, real_count = counts(schema)
        if (
            single_integer_pk(schema)
            and integer_count >= 10
            and 2 <= text_count <= 10
            and 15 <= len(schema["columns"]) <= 45
        ):
            hits = primary_key_hits(connection, schema, UNIT_ID_ANCHORS)
            if hits >= 8:
                unit_candidates.append((hits * 100 + integer_count + text_count * 2 + real_count, schema))
    if not unit_candidates:
        raise RuntimeError("cannot resolve obfuscated unit_data")
    unit_schema = max(unit_candidates, key=lambda item: item[0])[1]

    unit_skill_candidates = []
    for schema in schemas:
        integer_count, text_count, real_count = counts(schema)
        if single_integer_pk(schema) and integer_count >= 25 and text_count == 0 and real_count == 0:
            hits = primary_key_hits(connection, schema, UNIT_ID_ANCHORS)
            if hits >= 8:
                unit_skill_candidates.append((hits * 100 + min(integer_count, 50), schema))
    if not unit_skill_candidates:
        raise RuntimeError("cannot resolve obfuscated unit_skill_data")
    unit_skill_schema = max(unit_skill_candidates, key=lambda item: item[0])[1]

    unit_skill_pk = single_integer_pk(unit_skill_schema)
    skill_ids = set()
    integer_columns = [column["name"] for column in unit_skill_schema["columns"] if column["type"] == "INTEGER"]
    projection = ",".join(quote_identifier(column) for column in integer_columns)
    table = quote_identifier(unit_skill_schema["name"])
    pk_column = quote_identifier(unit_skill_pk)
    placeholders = ",".join("?" for _ in UNIT_ID_ANCHORS)
    for row in connection.execute(
        f"SELECT {projection} FROM {table} WHERE {pk_column} IN ({placeholders})",
        sorted(UNIT_ID_ANCHORS),
    ):
        for value in row:
            if isinstance(value, int) and value in SKILL_ID_RANGE:
                skill_ids.add(value)

    skill_candidates = []
    for schema in schemas:
        integer_count, text_count, _ = counts(schema)
        if (
            single_integer_pk(schema)
            and integer_count >= 10
            and text_count >= 2
            and 15 <= len(schema["columns"]) <= 50
        ):
            hits = primary_key_hits(connection, schema, skill_ids)
            skill_candidates.append((hits, schema))
    skill_candidates.sort(key=lambda item: item[0], reverse=True)
    if not skill_candidates or skill_candidates[0][0] < max(8, int(len(skill_ids) * 0.8)):
        raise RuntimeError("cannot resolve obfuscated skill_data")
    skill_schema = skill_candidates[0][1]
    return unit_schema, unit_skill_schema, skill_schema


def resolve_unit_fact_columns(connection: sqlite3.Connection, unit_schema: dict, decision: dict) -> tuple[str, str]:
    """Resolve atk_type/search_area_width by matching the bundled database-v2 profiles."""
    reference = {}
    for character in decision["characters"]:
        if character.get("modelStatus") != "database-v2":
            continue
        damage_type = character.get("damageType")
        position = character.get("position")
        character_id = str(character.get("characterId") or "")
        if damage_type not in ("PHYSICAL", "MAGIC") or not isinstance(position, int) or not character_id.isdigit():
            continue
        reference[int(character_id) * 100 + 1] = (1 if damage_type == "PHYSICAL" else 2, position)
    if len(reference) < 100:
        raise RuntimeError(f"not enough database-v2 reference units: {len(reference)}")

    pk = single_integer_pk(unit_schema)
    table = quote_identifier(unit_schema["name"])
    pk_column = quote_identifier(pk)
    sample_ids = sorted(reference.keys())[:500]
    placeholders = ",".join("?" for _ in sample_ids)
    integer_columns = [
        column["name"]
        for column in unit_schema["columns"]
        if column["type"] == "INTEGER" and column["name"] != pk
    ]
    scores = []
    for column in integer_columns:
        values = {
            int(unit_id): value
            for unit_id, value in connection.execute(
                f"SELECT {pk_column}, {quote_identifier(column)} FROM {table} WHERE {pk_column} IN ({placeholders})",
                sample_ids,
            )
        }
        atk_matches = sum(values.get(unit_id) == expected[0] for unit_id, expected in reference.items() if unit_id in values)
        pos_matches = sum(values.get(unit_id) == expected[1] for unit_id, expected in reference.items() if unit_id in values)
        scores.append((column, atk_matches, pos_matches))
    atk_column, atk_score, _ = max(scores, key=lambda item: item[1])
    pos_column, _, pos_score = max(scores, key=lambda item: item[2])
    if atk_score < 100 or pos_score < 100 or atk_column == pos_column:
        raise RuntimeError(f"cannot safely resolve unit fact columns: atk={atk_score}, pos={pos_score}")
    return atk_column, pos_column


def resolve_skill_description_column(connection: sqlite3.Connection, skill_schema: dict) -> str:
    pk = single_integer_pk(skill_schema)
    table = quote_identifier(skill_schema["name"])
    text_columns = [column["name"] for column in skill_schema["columns"] if column["type"] == "TEXT"]
    scored = []
    for column in text_columns:
        rows = connection.execute(
            f"SELECT {quote_identifier(column)} FROM {table} WHERE {quote_identifier(pk)} BETWEEN ? AND ? LIMIT 300",
            (1_000_000, 99_999_999),
        ).fetchall()
        lengths = [len(str(row[0])) for row in rows if row[0]]
        scored.append((sum(lengths) / len(lengths) if lengths else 0.0, column))
    if not scored:
        raise RuntimeError("cannot resolve skill description column")
    return max(scored)[1]


class MasterData:
    def __init__(self, path: Path, decision: dict):
        if not path.is_file():
            raise FileNotFoundError(f"TW master database not found: {path}")
        self.connection = sqlite3.connect(str(path))
        self.connection.text_factory = lambda value: value.decode("utf-8", "replace")
        try:
            self.unit_schema, self.unit_skill_schema, self.skill_schema = resolve_unit_tables(self.connection)
            self.atk_column, self.position_column = resolve_unit_fact_columns(self.connection, self.unit_schema, decision)
            self.description_column = resolve_skill_description_column(self.connection, self.skill_schema)
            self.unit_facts = self._load_unit_facts()
            self.skills_by_unit = self._load_skills_by_unit()
            self.description_cache = {}
        except Exception:
            self.connection.close()
            raise

    def close(self):
        self.connection.close()

    def _load_unit_facts(self) -> dict[int, tuple[int | None, int | None]]:
        pk = single_integer_pk(self.unit_schema)
        table = quote_identifier(self.unit_schema["name"])
        sql = (
            f"SELECT {quote_identifier(pk)}, {quote_identifier(self.atk_column)}, "
            f"{quote_identifier(self.position_column)} FROM {table}"
        )
        facts = {}
        for unit_id, atk_type, position in self.connection.execute(sql):
            if isinstance(unit_id, int):
                facts[unit_id] = (
                    int(atk_type) if isinstance(atk_type, int) else None,
                    int(position) if isinstance(position, int) else None,
                )
        return facts

    def _load_skills_by_unit(self) -> dict[int, set[int]]:
        pk = single_integer_pk(self.unit_skill_schema)
        integer_columns = [column["name"] for column in self.unit_skill_schema["columns"] if column["type"] == "INTEGER"]
        pk_index = integer_columns.index(pk)
        table = quote_identifier(self.unit_skill_schema["name"])
        projection = ",".join(quote_identifier(column) for column in integer_columns)
        skills = {}
        for row in self.connection.execute(f"SELECT {projection} FROM {table}"):
            unit_id = row[pk_index]
            if not isinstance(unit_id, int):
                continue
            bucket = skills.setdefault(unit_id, set())
            for value in row:
                if isinstance(value, int) and value in SKILL_ID_RANGE:
                    bucket.add(value)
        return skills

    def unit_fact(self, character_id: str) -> tuple[int | None, int | None] | None:
        if not character_id.isdigit():
            return None
        return self.unit_facts.get(int(character_id) * 100 + 1)

    def descriptions(self, character_id: str) -> list[str]:
        if not character_id.isdigit():
            return []
        unit_id = int(character_id) * 100 + 1
        skills = sorted(self.skills_by_unit.get(unit_id, set()))
        if not skills:
            return []
        missing = [skill_id for skill_id in skills if skill_id not in self.description_cache]
        if missing:
            pk = single_integer_pk(self.skill_schema)
            table = quote_identifier(self.skill_schema["name"])
            pk_column = quote_identifier(pk)
            column = quote_identifier(self.description_column)
            placeholders = ",".join("?" for _ in missing)
            rows = self.connection.execute(
                f"SELECT {pk_column}, {column} FROM {table} WHERE {pk_column} IN ({placeholders})",
                missing,
            ).fetchall()
            found = {int(skill_id): str(text or "") for skill_id, text in rows if isinstance(skill_id, int)}
            for skill_id in missing:
                self.description_cache[skill_id] = found.get(skill_id, "")
        return [self.description_cache[skill_id] for skill_id in skills if self.description_cache.get(skill_id)]


# --------------------------------------------------------------------- GameWith snapshot


def normalize_name(value) -> str:
    text = unicodedata.normalize("NFKC", str(value or ""))
    text = text.replace("覇", "霸")
    for char in " \u3000・‧·•∙‥＝=＆&":
        text = text.replace(char, "")
    return text


def load_gamewith_rows(path: Path) -> dict[str, tuple[str, float]]:
    payload = json.loads(path.read_text(encoding="utf-8"))
    rows = payload.get("rows")
    if not isinstance(rows, list) or not rows:
        raise RuntimeError(f"GameWith snapshot has no rows: {path}")
    by_name = {}
    for row in rows:
        key = normalize_name(row["name"])
        score = float(row["score"])
        if key in by_name and by_name[key][1] != score:
            raise RuntimeError(f"conflicting GameWith rows for {key}: {by_name[key]} vs {row}")
        by_name[key] = (str(row["name"]), score)
    return by_name


def score_to_user_score(gamewith_score: float) -> float:
    key = int(round(gamewith_score * 10))
    if key not in GAMEWITH_TO_USER_SCORE:
        raise RuntimeError(f"GameWith score {gamewith_score} is outside the calibrated table")
    return GAMEWITH_TO_USER_SCORE[key]


def match_gamewith_row(
    character_id: str,
    roster_by_id: dict[str, dict],
    catalog_names: dict[str, list[str]],
    gamewith_by_name: dict[str, tuple[str, float]],
) -> tuple[str, float] | None:
    candidates = []
    roster_entry = roster_by_id.get(character_id)
    if roster_entry:
        candidates.extend([roster_entry.get("name"), roster_entry.get("officialName")])
        candidates.extend(roster_entry.get("aliases") or [])
    candidates.extend(catalog_names.get(character_id, []))
    seen = set()
    for candidate in candidates:
        if not candidate:
            continue
        key = normalize_name(candidate)
        if not key or key in seen:
            continue
        seen.add(key)
        if key in gamewith_by_name:
            return gamewith_by_name[key]
    override = GAMEWITH_NAME_OVERRIDES.get(character_id)
    if override:
        key = normalize_name(override)
        if key not in gamewith_by_name:
            raise RuntimeError(f"GameWith override for {character_id} not found: {override}")
        return gamewith_by_name[key]
    return None


# ------------------------------------------------------------------- TW skill text rules


ALLY_WORDS = ("我方", "成員", "友方")
ENEMY_WORDS = ("敵人", "敵方")
CLAUSE_BOUNDARY_RE = re.compile(r"[。;；,，\n]")
COMBINED_REWRITES = (
    ("物理與魔法攻擊力", "物理攻擊力與魔法攻擊力"),
    ("物理、魔法攻擊力", "物理攻擊力、魔法攻擊力"),
    ("魔法與物理攻擊力", "魔法攻擊力與物理攻擊力"),
    ("魔法、物理攻擊力", "魔法攻擊力、物理攻擊力"),
    ("物理與魔法防禦力", "物理防禦力與魔法防禦力"),
    ("物理、魔法防禦力", "物理防禦力、魔法防禦力"),
    ("魔法與物理防禦力", "魔法防禦力與物理防禦力"),
    ("魔法、物理防禦力", "魔法防禦力、物理防禦力"),
)
MAGNITUDE_TOKENS = (("極大幅", 95), ("特大幅", 95), ("大幅", 82), ("中幅", 64), ("小幅", 42))
DOT_APPLICATION_RE = re.compile(
    r"(?:使|賦予|施加)(?![^。；;，,\n]{0,48}【)[^。；;，,\n]{0,48}"
    r"(?:中毒|猛毒|毒咒|詛咒|火傷|灼傷|聖淨之光|咒術|絕怠靈度)"
)
CONTROL_RE = re.compile(
    r"(?:使|陷入|施加|成為)[^。；;\n]{0,16}"
    r"(?:暈眩|眩暈|凍結|束縛|麻痺|黑暗狀態|魅惑狀態|恐慌|混亂狀態|誘惑狀態)"
)
TP_RESTORE_RE = re.compile(r"(?:恢復|回復)([^。；;，,\n]{0,14}?)TP")
HEALING_RE = re.compile(
    r"(極大幅度|特大幅度|大幅度|中幅度|小幅度|持續)?(?:恢復|回復)([^。；;，,\n]{0,24}?)HP"
)
REGENERATION_RE = re.compile(r"持續(?:恢復|回復)[^。；;，,\n]{0,8}HP")
HEALING_FIELD_RE = re.compile(r"(?:恢復|回復)[^。；;，,\n]{0,12}HP的領域")
SHIELD_FIELD_RE = re.compile(r"減少[^。；;，,\n]{0,24}受到的(?:物理|魔法)傷害")
SELF_SUSTAIN_RE = re.compile(r"(?:(極大幅度|特大幅度|大幅度|中幅度|小幅度))?(?:恢復|回復)自身的HP")
AOE_RE = re.compile(r"(?:敵方全體|範圍內的敵人|範圍內敵人|所有敵人)[^。；;\n]{0,30}?(?:造成|追加)(?!的)[^。；;\n]{0,16}?傷害")
SINGLE_TARGETS = ("1名敵人", "一名敵人", "前方敵人", "前方的敵人", "物理防禦力最低的敵人", "魔法防禦力最低的敵人", "最遠的敵人")
SINGLE_ACTION_RE = re.compile(r"(?:造成|追加)(?!的)[^。；;，,\n]{0,12}傷害")
BURST_RE = re.compile(r"(?:極大幅度|特大幅度)[^。；;，,\n]{0,14}(?:物理|魔法)(?:比例)?傷害")
PHYSICAL_HIT_RE = re.compile(r"造成(?!的)[^。；;，,\n]{0,30}?物理(?:比例)?傷害")
MAGIC_HIT_RE = re.compile(r"造成(?!的)[^。；;，,\n]{0,30}?魔法(?:比例)?傷害")


def normalize_skill_text(value) -> str:
    text = unicodedata.normalize("NFKC", str(value or ""))
    for combined, expanded in COMBINED_REWRITES:
        text = text.replace(combined, expanded)
    return text


def contains_any(text: str, values) -> bool:
    return any(value in text for value in values)


def magnitude_of_prefix(prefix: str) -> int:
    for token, value in MAGNITUDE_TOKENS:
        if token in prefix:
            return value
    return 55


def magnitude_token_value(token: str) -> int:
    if not token:
        return 55
    if token.startswith(("極大", "特大")):
        return 95
    if token.startswith("大幅"):
        return 82
    if token.startswith("中幅"):
        return 64
    if token.startswith("小幅"):
        return 42
    return 55


def target_texts(descriptions: list[str]) -> tuple[str, str]:
    """Split skill sentences into ally-facing and enemy-facing clause streams."""
    ally = []
    enemy = []
    for description in descriptions:
        for sentence in re.split(r"[。\n]", description):
            sentence = sentence.strip()
            if not sentence:
                continue
            has_ally = contains_any(sentence, ALLY_WORDS)
            has_enemy = contains_any(sentence, ENEMY_WORDS)
            if not has_ally and not has_enemy:
                continue
            if has_ally and not has_enemy:
                ally.append(sentence)
            elif has_enemy and not has_ally:
                enemy.append(sentence)
            else:
                current = None
                for clause in re.split(r"[;；,，]", sentence):
                    clause = clause.strip()
                    if not clause:
                        continue
                    if contains_any(clause, ALLY_WORDS):
                        current = ally
                    elif contains_any(clause, ENEMY_WORDS):
                        current = enemy
                    elif current is None:
                        continue
                    current.append(clause)
    return "\n".join(ally), "\n".join(enemy)


def buff_magnitude(text: str, keyword: str) -> int:
    """Largest magnitude of a positive buff mentioning keyword (ignore self reductions)."""
    best = 0
    for match in re.finditer(re.escape(keyword), text):
        index = match.start()
        start = 0
        for boundary in CLAUSE_BOUNDARY_RE.finditer(text, 0, index):
            start = boundary.end()
        prefix = text[start:index]
        verb_position = max(prefix.rfind("提升"), prefix.rfind("增加"))
        if verb_position < 0:
            continue
        best = max(best, magnitude_of_prefix(prefix))
    return best


def max_magnitude(text: str, keywords: list[str]) -> int:
    return max([buff_magnitude(text, keyword) for keyword in keywords] + [0])


def reduction_magnitude(text: str, keyword: str) -> int:
    pattern = re.compile(
        r"(?:(極大幅|特大幅|大幅|中幅|小幅)度?[^。；;，,\n]{0,12})?降低[^。；;，,\n]{0,18}" + re.escape(keyword)
    )
    best = 0
    for match in pattern.finditer(text):
        phrase = match.group(0)
        if "自身" in phrase:
            continue
        before = text[max(0, match.start() - 6):match.start()]
        after = text[match.end():match.end() + 3]
        if "陷入" in before or after.startswith("狀態"):
            continue
        best = max(best, magnitude_token_value(match.group(1) or ""))
    return best


def tp_support_value(ally_text: str) -> int:
    for match in TP_RESTORE_RE.finditer(ally_text):
        phrase = match.group(0)
        if "自身" in phrase and "自身以外" not in phrase:
            continue
        return 72
    return 0


def healing_value(ally_text: str) -> int:
    best = 0
    for match in HEALING_RE.finditer(ally_text):
        token = match.group(1) or ""
        if token == "持續":
            continue
        best = max(best, magnitude_token_value(token))
    return best


def shield_value(ally_text: str) -> int:
    if contains_any(ally_text, ["護盾", "傷害無效", "攻擊無效", "吸收物理", "吸收魔法"]):
        return 75
    if SHIELD_FIELD_RE.search(ally_text):
        return 75
    return 0


def control_value(text: str) -> int:
    for match in CONTROL_RE.finditer(text):
        context = text[max(0, match.start() - 8):match.end()]
        if contains_any(context, ["自身", "我方", "免疫", "無效"]):
            continue
        return 78
    return 0


def dot_value(descriptions: list[str]) -> int:
    for description in descriptions:
        if DOT_APPLICATION_RE.search(description) and contains_any(description, ["敵", "目標", "對象", "其"]):
            return 82
    return 0


def self_sustain_value(text: str) -> int:
    best = 0
    for match in SELF_SUSTAIN_RE.finditer(text):
        best = max(best, magnitude_token_value(match.group(1) or ""))
    if contains_any(text, ["吸收物理", "吸收魔法", "HP吸收"]):
        best = max(best, 64)
    return best


def single_target_value(text: str) -> int:
    for sentence in re.split(r"[。；;\n]", text):
        for target in SINGLE_TARGETS:
            for match in re.finditer(re.escape(target), sentence):
                tail = sentence[match.end():match.end() + 24]
                if SINGLE_ACTION_RE.search(tail):
                    return 82
    return 0


def derive_tw_metrics(
    descriptions: list[str],
    role_class: str | None,
    reference_score: float | None,
    atk_type: int | None,
    position: int | None,
) -> dict:
    normalized = [normalize_skill_text(description) for description in descriptions]
    text = "\n".join(normalized)
    ally_text, enemy_text = target_texts(normalized)
    base_quality = reference_score or 0.0
    role_multiplier = ROLE_MULTIPLIER.get(role_class or "", 0.55)
    physical_hits = len(PHYSICAL_HIT_RE.findall(text))
    magic_hits = len(MAGIC_HIT_RE.findall(text))

    physical_damage = round(min(100, base_quality * role_multiplier * (0.72 + min(physical_hits, 4) * 0.08))) if atk_type == 1 else 0
    magic_damage = round(min(100, base_quality * role_multiplier * (0.72 + min(magic_hits, 4) * 0.08))) if atk_type == 2 else 0

    physical_support = max_magnitude(ally_text, ["物理攻擊力", "物理暴擊", "物理攻擊暴擊時造成的傷害"])
    magic_support = max_magnitude(ally_text, ["魔法攻擊力", "魔法暴擊", "魔法攻擊暴擊時造成的傷害"])
    speed_support = buff_magnitude(ally_text, "行動速度")
    tp_support = tp_support_value(ally_text)
    dual_offense = physical_support > 0 and magic_support > 0
    universal_offense = max(speed_support, tp_support, 78 if dual_offense else 0)

    healing = healing_value(ally_text)
    regeneration = 68 if (REGENERATION_RE.search(ally_text) or HEALING_FIELD_RE.search(ally_text)) else 0
    shield = shield_value(ally_text)
    defense_buff = max(buff_magnitude(ally_text, "物理防禦力"), buff_magnitude(ally_text, "魔法防禦力"))
    universal_survival = max(healing, regeneration, shield, defense_buff)

    control = control_value(text)
    dot = dot_value(normalized)
    taunt = 82 if "挑釁" in text else 0

    physical_down = reduction_magnitude(enemy_text, "物理防禦力")
    magic_down = reduction_magnitude(enemy_text, "魔法防禦力")
    physical_attack_reduction = reduction_magnitude(enemy_text, "物理攻擊力")
    magic_attack_reduction = reduction_magnitude(enemy_text, "魔法攻擊力")
    self_sustain = self_sustain_value(text)
    reliable_vanguard = 0
    front_enough = position is not None and position <= 300
    if front_enough and (role_class == "掩护者" or contains_any(text, ["挑釁", "自身的物理防禦力", "自身的魔法防禦力"])):
        reliable_vanguard = min(100, max(58, universal_survival, self_sustain))

    aoe = 82 if AOE_RE.search(text) else 0
    single = single_target_value(text)
    burst = 82 if BURST_RE.search(text) else 0
    boss_value = max(physical_down, magic_down, physical_attack_reduction, magic_attack_reduction, 72 if "挑釁" in text else 0)
    pure_tank = 72 if role_class == "掩护者" and max(physical_damage, magic_damage) < 40 else 0
    pure_healer = 72 if role_class == "治疗者" and max(physical_damage, magic_damage) < 35 else 0

    support = {
        "physicalOffense": physical_support,
        "magicOffense": magic_support,
        "universalOffense": universal_offense,
        "universalSurvival": universal_survival,
        "control": control,
    }
    functions = {
        "reliableVanguard": reliable_vanguard,
        "selfSustain": self_sustain,
        "healing": healing,
        "regeneration": regeneration,
        "physicalAttackReduction": physical_attack_reduction,
        "magicAttackReduction": magic_attack_reduction,
        "physicalDefenseDown": physical_down,
        "magicDefenseDown": magic_down,
        "aoeDamage": aoe,
        "singleTargetDamage": single,
        "twoTargetDamage": None,
        "threeTargetDamage": None,
        "bossMechanismValue": boss_value,
        "pureTank": pure_tank,
        "pureHealer": pure_healer,
    }
    if dot:
        functions["dot"] = 82.0
    if taunt:
        functions["taunt"] = 82.0
    if shield:
        functions["shield"] = 75.0
    if burst:
        functions["burstDamage"] = 82.0
    return {
        "physicalDamagePotential": physical_damage,
        "magicDamagePotential": magic_damage,
        "support": support,
        "functions": functions,
        "hits": [physical_hits, magic_hits],
    }


# ------------------------------------------------------------------------- write-back


def load_catalog_facts(catalog: dict) -> tuple[dict[str, dict], dict[str, list[str]]]:
    facts = {}
    names = {}
    for unit in catalog["units"]:
        character_id = str(unit["characterId"])
        entry = {"name": unit["name"], "attribute": unit["attribute"], "roleClass": unit["roleClass"]}
        existing = facts.get(character_id)
        if existing and (
            existing["attribute"] != entry["attribute"] or existing["roleClass"] != entry["roleClass"]
        ):
            raise RuntimeError(f"conflicting catalog facts for {character_id}: {existing} vs {entry}")
        facts.setdefault(character_id, entry)
        names.setdefault(character_id, [])
        if unit["name"] not in names[character_id]:
            names[character_id].append(unit["name"])
    return facts, names


def build_profile(
    character_id: str,
    display_name: str,
    catalog_entry: dict,
    damage_type: str,
    position: int,
    user_score: float | None,
    rating_count: int,
    metrics: dict,
    confidence_fact: str,
) -> dict:
    return {
        "characterId": character_id,
        "displayName": display_name,
        "roleClass": catalog_entry["roleClass"],
        "attribute": catalog_entry["attribute"],
        "damageType": damage_type,
        "position": position,
        "userScore": user_score,
        "userRatingCount": rating_count,
        "physicalDamagePotential": metrics["physicalDamagePotential"],
        "magicDamagePotential": metrics["magicDamagePotential"],
        "physicalDamage1Target": None,
        "physicalDamage2Target": None,
        "physicalDamage3Target": None,
        "magicDamage1Target": None,
        "magicDamage2Target": None,
        "magicDamage3Target": None,
        "physicalTeamUplift": None,
        "magicTeamUplift": None,
        "modelStatus": "unavailable",
        "dataConfidence": {
            "attribute": confidence_fact,
            "roleClass": confidence_fact,
            "damageType": "database-fact",
            "position": "database-fact",
            "support": "skill-text-fallback",
        },
        "support": metrics["support"],
        "functions": metrics["functions"],
        "vanguardProfile": None,
    }


def apply_derived(profile: dict, catalog_entry: dict, damage_type: str, position: int,
                  user_score: float | None, rating_count: int, metrics: dict) -> None:
    if profile["attribute"] is None:
        profile["attribute"] = catalog_entry["attribute"]
        profile["dataConfidence"]["attribute"] = "database-fact"
    if profile["roleClass"] is None:
        profile["roleClass"] = catalog_entry["roleClass"]
        profile["dataConfidence"]["roleClass"] = "database-fact"
    profile["damageType"] = damage_type
    profile["position"] = position
    profile["userScore"] = user_score
    profile["userRatingCount"] = rating_count
    profile["physicalDamagePotential"] = metrics["physicalDamagePotential"]
    profile["magicDamagePotential"] = metrics["magicDamagePotential"]
    profile["modelStatus"] = "unavailable"
    profile["dataConfidence"]["damageType"] = "database-fact"
    profile["dataConfidence"]["position"] = "database-fact"
    profile["dataConfidence"]["support"] = "skill-text-fallback"
    profile["support"] = metrics["support"]
    profile["functions"] = metrics["functions"]
    profile["vanguardProfile"] = None


def apply_master_facts_only(profile: dict, catalog_entry: dict, damage_type: str, position: int) -> None:
    if profile["attribute"] is None:
        profile["attribute"] = catalog_entry["attribute"]
        profile["dataConfidence"]["attribute"] = "database-fact"
    if profile["roleClass"] is None:
        profile["roleClass"] = catalog_entry["roleClass"]
        profile["dataConfidence"]["roleClass"] = "database-fact"
    profile["damageType"] = damage_type
    profile["position"] = position
    profile["userScore"] = None
    profile["userRatingCount"] = 0
    profile["dataConfidence"]["damageType"] = "database-fact"
    profile["dataConfidence"]["position"] = "database-fact"
    profile["dataConfidence"]["support"] = "missing"


def dump_report_line(profile: dict, keys: tuple[str, ...]) -> str:
    return json.dumps({key: profile.get(key) for key in keys}, ensure_ascii=False)


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--master", default=str(DEFAULT_MASTER_PATH), help="TW master.mdb path")
    parser.add_argument("--gamewith", default=str(GAMEWITH_PATH), help="GameWith rating snapshot")
    parser.add_argument("--decision", default=str(DECISION_PATH), help="tw-sonet role-decision JSON")
    parser.add_argument("--catalog", default=str(CATALOG_PATH), help="tw-sonet master catalog JSON")
    parser.add_argument("--roster", default=str(ROSTER_PATH), help="tw-sonet character roster JSON")
    parser.add_argument("--report", help="write a UTF-8 audit report to this path")
    parser.add_argument("--dry-run", action="store_true", help="do not rewrite the decision file")
    args = parser.parse_args(argv)

    decision_path = Path(args.decision)
    decision = json.loads(decision_path.read_text(encoding="utf-8"))
    catalog = json.loads(Path(args.catalog).read_text(encoding="utf-8"))
    roster = json.loads(Path(args.roster).read_text(encoding="utf-8"))
    gamewith_by_name = load_gamewith_rows(Path(args.gamewith))
    catalog_facts, catalog_names = load_catalog_facts(catalog)
    roster_by_id = {str(entry["id"]): entry for entry in roster["characters"]}

    characters = decision["characters"]
    by_id = {character["characterId"]: character for character in characters}
    master = MasterData(Path(args.master), decision)
    report_lines = []
    try:
        derive_ids = []
        score_only_ids = []
        for character in characters:
            character_id = character["characterId"]
            if character.get("userScore") is not None:
                continue
            if character_id not in catalog_facts or master.unit_fact(character_id) is None:
                continue
            if character.get("modelStatus") == "unavailable":
                derive_ids.append(character_id)
            else:
                score_only_ids.append(character_id)
        for character_id in NEW_CHARACTER_IDS:
            if character_id in by_id:
                continue
            if character_id not in catalog_facts:
                raise RuntimeError(f"new character {character_id} missing from TW catalog")
            if master.unit_fact(character_id) is None:
                raise RuntimeError(f"new character {character_id} missing from TW master")
            derive_ids.append(character_id)

        report_keys = (
            "displayName", "roleClass", "attribute", "damageType", "position",
            "userScore", "userRatingCount", "physicalDamagePotential", "magicDamagePotential",
            "modelStatus",
        )
        new_profiles = []
        for character_id in sorted(derive_ids):
            catalog_entry = catalog_facts.get(character_id)
            if not catalog_entry:
                raise RuntimeError(f"{character_id} missing from TW catalog")
            profile = by_id.get(character_id)
            old_snapshot = dump_report_line(profile, report_keys) if profile else None
            unit_fact = master.unit_fact(character_id)
            atk_type, position = unit_fact
            if atk_type not in (1, 2) or position is None:
                raise RuntimeError(f"{character_id} has incomplete TW master unit facts: {unit_fact}")
            damage_type = "PHYSICAL" if atk_type == 1 else "MAGIC"
            if profile and profile["attribute"] is not None:
                if profile["attribute"] != catalog_entry["attribute"] or profile["roleClass"] != catalog_entry["roleClass"]:
                    raise RuntimeError(
                        f"{character_id} attribute/job disagrees with TW catalog: "
                        f"{profile['attribute']}/{profile['roleClass']} vs "
                        f"{catalog_entry['attribute']}/{catalog_entry['roleClass']}"
                    )
            role_class = (profile["roleClass"] if profile and profile["roleClass"] else catalog_entry["roleClass"])
            gamewith_match = match_gamewith_row(character_id, roster_by_id, catalog_names, gamewith_by_name)
            user_score = score_to_user_score(gamewith_match[1]) if gamewith_match else None
            rating_count = 1 if gamewith_match else 0
            descriptions = master.descriptions(character_id)

            report_lines.append(f"=== {character_id} {catalog_entry['name']} [{catalog_entry['attribute']}/{catalog_entry['roleClass']}]")
            report_lines.append(f"  gamewith: {gamewith_match} -> userScore={user_score} count={rating_count}")
            report_lines.append(f"  master: atk={atk_type} damage={damage_type} position={position} skills={len(descriptions)}")
            report_lines.append(f"  old: {old_snapshot}")

            if not descriptions:
                if profile is None:
                    raise RuntimeError(f"new character {character_id} has no skill text")
                apply_master_facts_only(profile, catalog_entry, damage_type, position)
                report_lines.append(f"  new: {dump_report_line(profile, report_keys)} (master facts only)")
                continue

            metrics = derive_tw_metrics(descriptions, role_class, user_score, atk_type, position)
            if profile is None:
                display_name = DISPLAY_NAME_OVERRIDES.get(character_id, catalog_entry["name"])
                profile = build_profile(
                    character_id, display_name, catalog_entry, damage_type, position,
                    user_score, rating_count, metrics, "database-fact",
                )
                new_profiles.append(profile)
            else:
                if character_id in DISPLAY_NAME_OVERRIDES:
                    profile["displayName"] = DISPLAY_NAME_OVERRIDES[character_id]
                apply_derived(profile, catalog_entry, damage_type, position, user_score, rating_count, metrics)
            report_lines.append(f"  hits: physical={metrics['hits'][0]} magic={metrics['hits'][1]}")
            report_lines.append(f"  support: {json.dumps(metrics['support'], ensure_ascii=False)}")
            report_lines.append(f"  functions: {json.dumps(metrics['functions'], ensure_ascii=False)}")
            report_lines.append(f"  new: {dump_report_line(profile, report_keys)}")

        for character_id in sorted(score_only_ids):
            profile = by_id[character_id]
            old_snapshot = dump_report_line(profile, report_keys)
            gamewith_match = match_gamewith_row(character_id, roster_by_id, catalog_names, gamewith_by_name)
            if not gamewith_match:
                report_lines.append(f"=== {character_id} score-only: no GameWith match; skipped")
                continue
            user_score = score_to_user_score(gamewith_match[1])
            profile["userScore"] = user_score
            profile["userRatingCount"] = 1
            report_lines.append(f"=== {character_id} score-only [{profile['modelStatus']}]")
            report_lines.append(f"  gamewith: {gamewith_match} -> userScore={user_score}")
            report_lines.append(f"  old: {old_snapshot}")
            report_lines.append(f"  new: {dump_report_line(profile, report_keys)}")

        if new_profiles:
            characters.extend(new_profiles)
            characters.sort(key=lambda character: character["characterId"])
        report_lines.append("")
        report_lines.append(
            f"derived={len(derive_ids)} score_only={len(score_only_ids)} new={len(new_profiles)} total={len(characters)}"
        )
    finally:
        master.close()

    if args.report:
        report_path = Path(args.report)
        report_path.parent.mkdir(parents=True, exist_ok=True)
        report_path.write_text("\n".join(report_lines) + "\n", encoding="utf-8")
    if not args.dry_run:
        text = json.dumps(decision, ensure_ascii=False, indent=2).replace("\n", "\r\n") + "\r\n"
        decision_path.write_bytes(text.encode("utf-8"))
    print(f"derived={len(derive_ids)} score_only={len(score_only_ids)} new={len(new_profiles)} dry_run={args.dry_run}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
