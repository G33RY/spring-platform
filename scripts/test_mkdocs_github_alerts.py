"""Tests for scripts/mkdocs_github_alerts.py.

Run from the repo root: `python3 scripts/test_mkdocs_github_alerts.py`
"""

from __future__ import annotations

import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from mkdocs_github_alerts import convert  # noqa: E402


class ConvertsEachAlertType(unittest.TestCase):
    def test_note_becomes_a_note_box(self):
        self.assertEqual(
            convert("> [!NOTE]\n> Read this.\n"),
            '!!! note "Note"\n    Read this.\n',
        )

    def test_tip_becomes_a_tip_box(self):
        self.assertEqual(
            convert("> [!TIP]\n> Try this.\n"),
            '!!! tip "Tip"\n    Try this.\n',
        )

    def test_important_becomes_an_info_box_titled_important(self):
        self.assertEqual(
            convert("> [!IMPORTANT]\n> Do this.\n"),
            '!!! info "Important"\n    Do this.\n',
        )

    def test_warning_becomes_a_warning_box(self):
        self.assertEqual(
            convert("> [!WARNING]\n> Careful.\n"),
            '!!! warning "Warning"\n    Careful.\n',
        )

    def test_caution_becomes_a_danger_box_titled_caution(self):
        self.assertEqual(
            convert("> [!CAUTION]\n> Never.\n"),
            '!!! danger "Caution"\n    Never.\n',
        )


class KeepsTheBody(unittest.TestCase):
    def test_multi_paragraph_body_is_dequoted_and_indented(self):
        source = "> [!NOTE]\n> First line\n> continues.\n>\n> Second paragraph.\n"
        expected = '!!! note "Note"\n    First line\n    continues.\n\n    Second paragraph.\n'
        self.assertEqual(convert(source), expected)

    def test_quote_marker_without_a_space_is_dequoted(self):
        self.assertEqual(convert("> [!TIP]\n>Tight.\n"), '!!! tip "Tip"\n    Tight.\n')

    def test_surrounding_text_is_unchanged(self):
        source = "Before.\n\n> [!WARNING]\n> Careful.\n\nAfter.\n"
        expected = 'Before.\n\n!!! warning "Warning"\n    Careful.\n\nAfter.\n'
        self.assertEqual(convert(source), expected)

    def test_the_box_ends_where_the_quote_ends(self):
        source = "> [!NOTE]\n> In the box.\nNot quoted.\n"
        expected = '!!! note "Note"\n    In the box.\n\nNot quoted.\n'
        self.assertEqual(convert(source), expected)

    def test_type_is_case_insensitive_like_github(self):
        self.assertEqual(convert("> [!note]\n> Lower.\n"), '!!! note "Note"\n    Lower.\n')


class LeavesOtherContentAlone(unittest.TestCase):
    def test_a_plain_quote_is_unchanged(self):
        source = "> Just a quote.\n> Two lines.\n"
        self.assertEqual(convert(source), source)

    def test_an_unknown_type_stays_a_plain_quote(self):
        source = "> [!DANGER]\n> Not a GitHub alert type.\n"
        self.assertEqual(convert(source), source)

    def test_an_alert_inside_a_backtick_fence_is_not_converted(self):
        source = "```markdown\n> [!NOTE]\n> Shown as code.\n```\n"
        self.assertEqual(convert(source), source)

    def test_an_alert_inside_a_tilde_fence_is_not_converted(self):
        source = "~~~\n> [!TIP]\n> Shown as code.\n~~~\n"
        self.assertEqual(convert(source), source)

    def test_an_alert_inside_an_indented_fence_is_not_converted(self):
        source = "1. Step\n\n    ```markdown\n    > [!NOTE]\n    > Shown as code.\n    ```\n"
        self.assertEqual(convert(source), source)

    def test_a_longer_fence_is_only_closed_by_an_equally_long_fence(self):
        source = "````markdown\n```\n> [!NOTE]\n> Still code.\n```\n````\n"
        self.assertEqual(convert(source), source)

    def test_an_alert_after_a_closed_fence_is_converted(self):
        source = "```\ncode\n```\n\n> [!NOTE]\n> Real.\n"
        expected = '```\ncode\n```\n\n!!! note "Note"\n    Real.\n'
        self.assertEqual(convert(source), expected)

    def test_an_indented_quote_is_not_top_level_and_is_unchanged(self):
        source = "- item\n\n    > [!NOTE]\n    > Nested.\n"
        self.assertEqual(convert(source), source)


class MkDocsHook(unittest.TestCase):
    def test_on_page_markdown_converts_the_page(self):
        from mkdocs_github_alerts import on_page_markdown

        self.assertEqual(
            on_page_markdown("> [!TIP]\n> Hook.\n", page=None, config=None, files=None),
            '!!! tip "Tip"\n    Hook.\n',
        )


if __name__ == "__main__":
    unittest.main()
