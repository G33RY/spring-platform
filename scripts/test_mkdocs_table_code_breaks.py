"""Tests for scripts/mkdocs_table_code_breaks.py.

Run from the repo root: `python3 scripts/test_mkdocs_table_code_breaks.py`
"""

from __future__ import annotations

import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from mkdocs_table_code_breaks import add_break_points  # noqa: E402


def cell(code: str) -> str:
    return f"<table><tbody><tr><td><code>{code}</code></td></tr></tbody></table>"


class BreaksInlineCodeInTableCells(unittest.TestCase):
    def test_after_each_punctuation_break_point(self):
        for mark in [".", "(", ",", "=", "_", "/", "|"]:
            with self.subTest(mark=mark):
                self.assertEqual(add_break_points(cell(f"a{mark}b")), cell(f"a{mark}<wbr>b"))

    def test_at_lower_to_upper_camel_case_boundaries(self):
        self.assertEqual(add_break_points(cell("AppPrincipal")), cell("App<wbr>Principal"))
        self.assertEqual(add_break_points(cell("PrincipalDirectory")), cell("Principal<wbr>Directory"))

    def test_a_dotted_property_path(self):
        self.assertEqual(
            add_break_points(cell("platform.web.idempotency.maxBodySize")),
            cell("platform.<wbr>web.<wbr>idempotency.<wbr>max<wbr>Body<wbr>Size"),
        )

    def test_header_cells_too(self):
        html = "<table><thead><tr><th><code>a.b</code></th></tr></thead></table>"
        self.assertEqual(add_break_points(html), "<table><thead><tr><th><code>a.<wbr>b</code></th></tr></thead></table>")

    def test_code_inside_a_link_in_a_cell(self):
        html = '<table><tr><td><a href="x.html"><code>a.b</code></a></td></tr></table>'
        self.assertEqual(add_break_points(html), '<table><tr><td><a href="x.html"><code>a.<wbr>b</code></a></td></tr></table>')

    def test_no_break_point_at_the_end_or_before_a_space(self):
        self.assertEqual(add_break_points(cell("end.")), cell("end."))
        self.assertEqual(add_break_points(cell("a, b")), cell("a, b"))

    def test_entities_stay_whole(self):
        self.assertEqual(
            add_break_points(cell("Map&lt;String,Int&gt;")),
            cell("Map&lt;String,<wbr>Int&gt;"),
        )
        self.assertEqual(add_break_points(cell("a.&amp;b")), cell("a.<wbr>&amp;b"))


class LeavesEverythingElseAlone(unittest.TestCase):
    def test_inline_code_outside_a_table(self):
        html = "<p><code>AppPrincipal.attributes</code></p>"
        self.assertEqual(add_break_points(html), html)

    def test_fenced_code_block(self):
        html = '<div class="highlight"><pre><span></span><code>val p = AppPrincipal.of(x_y)\n</code></pre></div>'
        self.assertEqual(add_break_points(html), html)

    def test_fenced_code_block_inside_a_table_cell(self):
        html = "<table><tr><td><pre><code>a.b(c)</code></pre></td></tr></table>"
        self.assertEqual(add_break_points(html), html)

    def test_plain_text_in_a_cell(self):
        html = "<table><tr><td>see AppPrincipal.of</td></tr></table>"
        self.assertEqual(add_break_points(html), html)

    def test_tag_attributes(self):
        html = '<table><tr><td><code class="a_b.cD">x</code></td></tr></table>'
        self.assertEqual(add_break_points(html), html)

    def test_text_after_the_table(self):
        html = cell("a.b") + "<p><code>c.d</code></p>"
        self.assertEqual(add_break_points(html), cell("a.<wbr>b") + "<p><code>c.d</code></p>")


if __name__ == "__main__":
    unittest.main()
