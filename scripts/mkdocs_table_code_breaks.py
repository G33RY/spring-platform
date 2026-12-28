"""MkDocs hook: let inline code in table cells wrap at sensible points, never mid-word.

Material lets inline code break anywhere, so a narrow table cell splits a name like
`AppPrincipal` into "AppPrincipa" and "l". This hook adds `<wbr>` break points to inline
`<code>` inside table cells only: after `.`, `(`, `,`, `=`, `_`, `/` and `|`, and between
a lower-case and an upper-case letter. docs/stylesheets/extra.css then turns off breaking
anywhere else in those cells. Code blocks (`<pre>`) and everything outside tables are left
as they are. `<wbr>` is invisible, so copying or searching the text is unchanged.
"""

from __future__ import annotations

import re

TOKEN = re.compile(r"<[^>]*>|[^<]+")
TAG_NAME = re.compile(r"<(/?)([a-zA-Z][a-zA-Z0-9]*)")
# One visible character: an HTML entity counts as one, so a break never lands inside it.
CHARACTER = re.compile(r"&#?\w+;|.", re.DOTALL)
BREAK_AFTER = set(".(,=_/|")


def _with_break_points(text: str) -> str:
    chars = CHARACTER.findall(text)
    out: list[str] = []
    for i, char in enumerate(chars):
        out.append(char)
        if i + 1 == len(chars):
            break
        following = chars[i + 1]
        if following.isspace():
            continue
        camel_case = len(char) == 1 and char.islower() and len(following) == 1 and following.isupper()
        if char in BREAK_AFTER or camel_case:
            out.append("<wbr>")
    return "".join(out)


def add_break_points(html: str) -> str:
    depth = {"table": 0, "pre": 0, "code": 0}
    out: list[str] = []
    for token in TOKEN.findall(html):
        if token.startswith("<"):
            tag = TAG_NAME.match(token)
            if tag and tag.group(2).lower() in depth and not token.endswith("/>"):
                name = tag.group(2).lower()
                depth[name] += -1 if tag.group(1) else 1
            out.append(token)
        elif depth["table"] > 0 and depth["code"] > 0 and depth["pre"] == 0:
            out.append(_with_break_points(token))
        else:
            out.append(token)
    return "".join(out)


def on_page_content(html, page, config, files):
    return add_break_points(html)
