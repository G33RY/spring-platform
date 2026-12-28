"""MkDocs hook: show GitHub alerts (`> [!NOTE]` and friends) as Material boxes.

The pages under docs/ are written to be read on GitHub too, where a top-level quote that
starts with `> [!NOTE]`, `> [!TIP]`, `> [!IMPORTANT]`, `> [!WARNING]` or `> [!CAUTION]`
renders as an alert. At build time this hook turns each such quote into the matching
admonition, so the site shows the same callout as a box. A quote inside a code fence or
indented under a list is left alone, and so is a quote with any other `[!TYPE]`.
"""

from __future__ import annotations

import re

# GitHub alert type -> (admonition kind, title).
KINDS = {
    "NOTE": ("note", "Note"),
    "TIP": ("tip", "Tip"),
    "IMPORTANT": ("info", "Important"),
    "WARNING": ("warning", "Warning"),
    "CAUTION": ("danger", "Caution"),
}

ALERT_START = re.compile(r"^>\s?\[!(?P<type>[A-Za-z]+)\]\s*$")
FENCE = re.compile(r"^(?P<indent>\s*)(?P<fence>`{3,}|~{3,})")


def _dequote(line: str) -> str:
    body = line[1:]
    return body[1:] if body.startswith(" ") else body


def convert(markdown: str) -> str:
    lines = markdown.split("\n")
    out: list[str] = []
    open_fence: str | None = None
    i = 0
    while i < len(lines):
        line = lines[i]
        fence = FENCE.match(line)
        if open_fence is not None:
            if fence and fence.group("fence")[0] == open_fence[0] and len(fence.group("fence")) >= len(open_fence):
                if line.strip() == fence.group("fence"):
                    open_fence = None
            out.append(line)
            i += 1
            continue
        if fence:
            open_fence = fence.group("fence")
            out.append(line)
            i += 1
            continue

        start = ALERT_START.match(line)
        if start is None or start.group("type").upper() not in KINDS:
            out.append(line)
            i += 1
            continue

        kind, title = KINDS[start.group("type").upper()]
        out.append(f'!!! {kind} "{title}"')
        i += 1
        while i < len(lines) and lines[i].startswith(">"):
            body = _dequote(lines[i])
            out.append(f"    {body}" if body.strip() else "")
            i += 1
        if i < len(lines) and lines[i].strip():
            out.append("")
    return "\n".join(out)


def on_page_markdown(markdown, page, config, files):
    return convert(markdown)
