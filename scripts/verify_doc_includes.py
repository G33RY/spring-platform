#!/usr/bin/env python3
"""Verify every `<!-- include: path[#Lx-Ly] -->`-marked code sample in docs/ matches
its cited source file exactly.

A marker looks like:

    <!-- include: examples/single-tenant/.../OrdersController.kt -->
    ```kotlin
    ...
    ```

or, for a line range within a larger file:

    <!-- include: examples/.../OrdersControllerTest.kt#L39-L52 -->
    ```kotlin
    ...
    ```

The fenced code block immediately following the marker must be byte-for-byte the
cited file (or line range) - proving every "real code" sample in the docs actually
compiles as part of the library's own build, and stays in sync as that source changes.

Run from the repo root: `python3 scripts/verify_doc_includes.py`
Exit code 0 = every marker verified. Non-zero = at least one mismatch (printed as a
diff) or a marker referencing a missing file/line range.
"""

from __future__ import annotations

import difflib
import re
import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
DOCS_DIR = REPO_ROOT / "docs"

MARKER_RE = re.compile(
    r"<!--\s*include:\s*(?P<path>\S+?)(?:#L(?P<start>\d+)-L(?P<end>\d+))?\s*-->"
)
FENCE_RE = re.compile(r"```[^\n]*\n(?P<body>.*?)\n```", re.DOTALL)


def find_includes(doc_text: str) -> list[tuple[re.Match, str]]:
    """Return (marker_match, fenced_code_body) for every include marker in doc_text."""
    results = []
    for marker in MARKER_RE.finditer(doc_text):
        rest = doc_text[marker.end() :]
        fence = FENCE_RE.search(rest)
        if fence is None:
            results.append((marker, None))
            continue
        # Require the fence to be the next non-blank content after the marker.
        between = rest[: fence.start()]
        if between.strip() != "":
            results.append((marker, None))
            continue
        results.append((marker, fence.group("body")))
    return results


def expected_source(path: Path, start: str | None, end: str | None) -> str | None:
    if not path.is_file():
        return None
    lines = path.read_text().splitlines()
    if start is None:
        return "\n".join(lines)
    start_i, end_i = int(start), int(end)
    if start_i < 1 or end_i > len(lines) or start_i > end_i:
        return None
    return "\n".join(lines[start_i - 1 : end_i])


def main() -> int:
    failures = 0
    checked = 0

    for doc_path in sorted(DOCS_DIR.rglob("*.md")):
        text = doc_path.read_text()
        for marker, body in find_includes(text):
            path_str = marker.group("path")
            start, end = marker.group("start"), marker.group("end")
            source_path = (REPO_ROOT / path_str).resolve()
            location = f"{doc_path.relative_to(REPO_ROOT)}:{text.count(chr(10), 0, marker.start()) + 1}"

            if body is None:
                print(f"FAIL {location}: include marker for {path_str!r} has no immediately-following code fence")
                failures += 1
                continue

            expected = expected_source(source_path, start, end)
            if expected is None:
                print(f"FAIL {location}: {path_str} (range L{start}-L{end}) does not exist or is out of bounds")
                failures += 1
                continue

            checked += 1
            if body.rstrip("\n") != expected.rstrip("\n"):
                print(f"FAIL {location}: fenced block does not match {path_str}" + (f"#L{start}-L{end}" if start else ""))
                diff = difflib.unified_diff(
                    expected.splitlines(),
                    body.splitlines(),
                    fromfile="source",
                    tofile="doc",
                    lineterm="",
                )
                print("\n".join(diff))
                failures += 1

    if failures:
        print(f"\n{failures} include marker(s) failed verification ({checked} checked).")
        return 1

    print(f"All {checked} include marker(s) verified against their source.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
