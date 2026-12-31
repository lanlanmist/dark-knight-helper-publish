"""递增 assistant/desktop/build.gradle.kts 中的发布版本号（-tw.N 的 N 加一）。

用法：
    python tools/bump_version.py            # 只打印下一个版本号
    python tools/bump_version.py --apply    # 同时写回 build.gradle.kts
"""

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
VERSION_FILE = ROOT / "assistant" / "desktop" / "build.gradle.kts"
VERSION_PATTERN = re.compile(r'(allprojects\s*\{[^}]*?version\s*=\s*")([^"]+)(")')


def next_version(current: str) -> str:
    match = re.fullmatch(r"(.+)-tw\.(\d+)", current)
    if match:
        return f"{match.group(1)}-tw.{int(match.group(2)) + 1}"
    return f"{current}-tw.1"


def main() -> int:
    with VERSION_FILE.open("r", encoding="utf-8", newline="") as handle:
        text = handle.read()
    match = VERSION_PATTERN.search(text)
    if not match:
        raise SystemExit(f"未在 {VERSION_FILE} 中找到 allprojects 版本号")
    updated = next_version(match.group(2))
    if "--apply" in sys.argv[1:]:
        with VERSION_FILE.open("w", encoding="utf-8", newline="") as handle:
            handle.write(text[: match.start(2)] + updated + text[match.end(2):])
    print(updated)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
