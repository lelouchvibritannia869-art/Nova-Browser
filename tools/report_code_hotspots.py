#!/usr/bin/env python3
"""Report source-code hotspots without adding a runtime dependency.

Run from any directory:
    python tools/report_code_hotspots.py
    python tools/report_code_hotspots.py --threshold 400
    python tools/report_code_hotspots.py --strict

The default mode is informational so the existing codebase can be measured before
any size budget is enforced. --strict exits non-zero when files exceed the threshold
or Kotlin package paths do not match their source directories.
"""

from __future__ import annotations

import argparse
import os
import re
import sys
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SOURCE_SUFFIXES = {".kt", ".kts", ".java", ".rs", ".swift", ".m", ".mm", ".h", ".hpp", ".cpp", ".js", ".jsx", ".ts", ".tsx", ".py"}
IGNORED_DIRS = {
    ".git", ".gradle", ".idea", ".kotlin", ".cxx", ".externalNativeBuild",
    "build", "dist", "node_modules",
    "target", "vendor", ".venv", "venv", "__pycache__",
}
PACKAGE_PATTERN = re.compile(r"^\s*package\s+([A-Za-z_][\w.]*)", re.MULTILINE)


def source_files(root: Path):
    """Yield source files without descending into generated or vendored directories."""
    for current, directories, filenames in os.walk(root):
        directories[:] = sorted(name for name in directories if name not in IGNORED_DIRS)
        for filename in sorted(filenames):
            path = Path(current) / filename
            if path.suffix.lower() in SOURCE_SUFFIXES:
                yield path


def kotlin_package_mismatch(path: Path, root: Path) -> str | None:
    """Return a diagnostic when a Kotlin package disagrees with its source folder."""
    parts = path.relative_to(root).parts
    source_index = next(
        (i for i in range(len(parts) - 2) if parts[i : i + 3] in (
            ("src", "main", "java"),
            ("src", "test", "java"),
            ("src", "androidTest", "java"),
        )),
        None,
    )
    if source_index is None:
        return None
    source_root = root.joinpath(*parts[: source_index + 3])
    try:
        text = path.read_text(encoding="utf-8")
    except (OSError, UnicodeError):
        return None
    match = PACKAGE_PATTERN.search(text)
    if not match:
        return None
    declared = tuple(match.group(1).split("."))
    actual = path.parent.relative_to(source_root).parts
    if declared != actual:
        return f"{path.relative_to(root)}: package {match.group(1)} does not match folder {'/'.join(actual) or '.'}"
    return None


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--threshold", type=int, default=500, help="report source files above this line count (default: 500)")
    parser.add_argument("--strict", action="store_true", help="exit non-zero when a hotspot or package mismatch is found")
    args = parser.parse_args()

    files = []
    mismatches = []
    by_area: Counter[str] = Counter()
    by_language: Counter[str] = Counter()
    for path in source_files(ROOT):
        try:
            with path.open(encoding="utf-8") as source:
                line_count = sum(1 for _ in source)
        except (OSError, UnicodeError):
            continue
        relative = path.relative_to(ROOT)
        files.append((line_count, relative.as_posix()))
        by_area[relative.parts[0]] += line_count
        by_language[path.suffix.lower()] += line_count
        if path.suffix.lower() == ".kt":
            mismatch = kotlin_package_mismatch(path, ROOT)
            if mismatch:
                mismatches.append(mismatch)

    files.sort(reverse=True)
    hotspots = [(lines, name) for lines, name in files if lines > args.threshold]

    print(f"Nova source inventory: {len(files)} files, {sum(lines for lines, _ in files):,} lines")
    print(f"Hotspot threshold: {args.threshold} lines")
    print("\nLargest source files:")
    for lines, name in files[:25]:
        marker = "  <-- hotspot" if lines > args.threshold else ""
        print(f"  {lines:>6,}  {name}{marker}")

    print("\nLines by top-level area:")
    for area, lines in by_area.most_common():
        print(f"  {lines:>8,}  {area}")

    print("\nLines by language:")
    for language, lines in by_language.most_common():
        print(f"  {lines:>8,}  {language}")

    print(f"\nHotspots above threshold: {len(hotspots)}")
    print(f"Kotlin package/folder mismatches: {len(mismatches)}")
    for mismatch in mismatches:
        print(f"  {mismatch}")

    if args.strict and (hotspots or mismatches):
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
