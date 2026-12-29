"""Tests for scripts/mkdocs_diagram_scroll.py.

Run from the repo root: `python3 scripts/test_mkdocs_diagram_scroll.py`
"""

from __future__ import annotations

import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from mkdocs_diagram_scroll import wrap_diagrams  # noqa: E402

DIAGRAM = '<pre class="mermaid"><code>sequenceDiagram\n    A-&gt;&gt;B: hi\n</code></pre>'


class WrapsEachDiagram(unittest.TestCase):
    def test_a_diagram_gets_a_scroll_box(self):
        self.assertEqual(wrap_diagrams(DIAGRAM), f'<div class="sp-diagram">{DIAGRAM}</div>')

    def test_each_of_several_diagrams_gets_its_own_box(self):
        html = f"<p>One</p>{DIAGRAM}<p>Two</p>{DIAGRAM}"
        expected = f'<p>One</p><div class="sp-diagram">{DIAGRAM}</div><p>Two</p><div class="sp-diagram">{DIAGRAM}</div>'
        self.assertEqual(wrap_diagrams(html), expected)


class LeavesEverythingElseAlone(unittest.TestCase):
    def test_a_code_block(self):
        html = '<div class="highlight"><pre><span></span><code>val x = 1\n</code></pre></div>'
        self.assertEqual(wrap_diagrams(html), html)

    def test_a_page_without_diagrams(self):
        html = "<p>No diagram here: mermaid is just a word.</p>"
        self.assertEqual(wrap_diagrams(html), html)


if __name__ == "__main__":
    unittest.main()
