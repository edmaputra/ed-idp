#!/usr/bin/env python3
"""Validate relative Markdown links across the repository.

Scans every tracked-style `.md` file under the repository root (ignoring build
output and dependency directories) and fails when a relative link target does
not resolve to an existing file or directory. External URLs and fragment-only
anchors are intentionally skipped; fenced code blocks and inline code spans are
ignored so documentation examples are not treated as links.

Usage:
    python3 .github/scripts/check-doc-links.py [--root PATH]
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path
from typing import Iterator, List, Tuple
from urllib.parse import unquote

IGNORED_DIRS = {
    ".git",
    ".idea",
    ".mvn",
    "build",
    "node_modules",
    "target",
}
MARKDOWN_LINK = re.compile(
    r"!?\[[^\]]*\]\(([^)\s]+)(?:\s+[\"'][^)]*[\"'])?\)"
)
EXTERNAL_PREFIXES = (
    "http://",
    "https://",
    "mailto:",
    "tel:",
    "data:",
)


def iter_markdown_files(root: Path) -> Iterator[Path]:
    for path in sorted(root.rglob("*.md")):
        relative_parts = path.relative_to(root).parts
        if any(part in IGNORED_DIRS for part in relative_parts):
            continue
        yield path


def iter_relative_links(markdown_file: Path) -> Iterator[Tuple[int, str, str]]:
    in_fence = False
    fence_marker = ""
    for line_number, line in enumerate(
        markdown_file.read_text(encoding="utf-8").splitlines(), start=1
    ):
        stripped = line.lstrip()
        if stripped.startswith(("```", "~~~")):
            marker = stripped[:3]
            if not in_fence:
                in_fence = True
                fence_marker = marker
            elif marker == fence_marker:
                in_fence = False
                fence_marker = ""
            continue
        if in_fence:
            continue

        without_inline_code = re.sub(r"`[^`]*`", "", line)
        for match in MARKDOWN_LINK.finditer(without_inline_code):
            target = match.group(1)
            if target.startswith(EXTERNAL_PREFIXES) or target.startswith("#"):
                continue
            if target.startswith("<") and target.endswith(">"):
                target = target[1:-1]
            target = target.split("#", 1)[0].split("?", 1)[0]
            if not target:
                continue
            yield line_number, match.group(0), target


def check_links(root: Path) -> Tuple[int, int, List[Tuple[Path, int, str, str]]]:
    checked = 0
    file_count = 0
    broken: List[Tuple[Path, int, str, str]] = []
    for markdown_file in iter_markdown_files(root):
        file_count += 1
        for line_number, raw, target in iter_relative_links(markdown_file):
            checked += 1
            if target.startswith("/"):
                resolved = (root / unquote(target.lstrip("/"))).resolve()
            else:
                resolved = (markdown_file.parent / unquote(target)).resolve()
            if not resolved.exists():
                broken.append(
                    (markdown_file.relative_to(root), line_number, raw, target)
                )
    return file_count, checked, broken


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--root",
        type=Path,
        default=Path(__file__).resolve().parents[2],
        help="Repository root to scan (defaults to the script's repository).",
    )
    args = parser.parse_args()
    root = args.root.resolve()

    file_count, checked, broken = check_links(root)
    if broken:
        print(
            f"FAILED: {len(broken)} broken relative Markdown link(s) "
            f"in {file_count} Markdown files:",
            file=sys.stderr,
        )
        for path, line_number, raw, target in broken:
            print(f"  {path}:{line_number}: {raw} (missing: {target})", file=sys.stderr)
        return 1

    print(
        f"OK: {checked} relative Markdown links checked across "
        f"{file_count} Markdown files."
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
