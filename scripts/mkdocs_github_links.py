"""MkDocs hook: point links that leave docs/ at the same file on GitHub.

The pages under docs/ are written to be read on GitHub too, so they link to
`../examples/...`, `../README.md` and the like with plain relative paths. Those files are
not part of the documentation site, so at build time this hook rewrites each such link
to its GitHub URL; everything inside docs/ stays a normal site link and is still checked
by `mkdocs build --strict`.
"""

from __future__ import annotations

import posixpath
import re

REPOSITORY = "https://github.com/G33RY/spring-platform"
BRANCH = "main"

# [text](target) or [text](target "title"); images included. Skips absolute URLs and anchors.
LINK = re.compile(r"(?P<prefix>!?\[[^\]]*\]\()(?P<target>[^)\s#]+)(?P<rest>[^)]*\))")


def on_page_markdown(markdown, page, config, files):
    page_dir = posixpath.dirname(page.file.src_uri)

    def rewrite(match: re.Match) -> str:
        target = match.group("target")
        if re.match(r"^[a-z][a-z0-9+.-]*:", target, re.IGNORECASE) or target.startswith("/"):
            return match.group(0)
        resolved = posixpath.normpath(posixpath.join("docs", page_dir, target))
        if resolved == "docs" or resolved.startswith("docs/"):
            return match.group(0)
        kind = "tree" if target.endswith("/") or "." not in posixpath.basename(resolved) else "blob"
        return f"{match.group('prefix')}{REPOSITORY}/{kind}/{BRANCH}/{resolved}{match.group('rest')}"

    return LINK.sub(rewrite, markdown)
