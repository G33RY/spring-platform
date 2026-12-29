"""MkDocs hook: put each Mermaid diagram in a box that can scroll sideways.

Material draws a diagram inside a closed shadow root, at the width of the text column, so
on a phone a wide diagram shrinks until its text is a few pixels high. CSS cannot reach
inside that shadow root. This hook wraps each diagram's `<pre class="mermaid">` in
`<div class="sp-diagram">`; docs/stylesheets/extra.css lets that box scroll sideways and,
on phones, gives the diagram the width it has on a desktop screen.
"""

from __future__ import annotations

import re

# superfences writes a diagram as <pre class="mermaid"><code>...</code></pre>; the source
# inside is HTML-escaped, so it never contains a literal </pre>.
DIAGRAM = re.compile(r'<pre class="mermaid">.*?</pre>', re.DOTALL)


def wrap_diagrams(html: str) -> str:
    return DIAGRAM.sub(lambda m: f'<div class="sp-diagram">{m.group(0)}</div>', html)


def on_page_content(html, page, config, files):
    return wrap_diagrams(html)
