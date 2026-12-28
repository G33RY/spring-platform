#!/usr/bin/env python3
"""Mechanical enforcement of "documentation is part of the change" (see AGENTS.md).

Three checks, each printing exactly which file to edit on failure:

1. Version consistency — the version in README.md's badge must match every
   `hu.gergoimre.platform:<artifact>:<version>` dependency-coordinate mention across
   docs/ and README.md, and no stale coordinate pin of this library survives a bump.
2. Every public top-level Kotlin type declared under a module's `src/main` must be
   named at least once under docs/ (or listed in
   scripts/check-docs-current-allowlist.txt with a reason for the exception).
3. Every `@ConfigurationProperties` leaf property's full dotted path must be named
   in docs/reference/configuration.md.

Run via `python3 scripts/check-docs-current.py` (also wired into `./gradlew check`
as `:checkDocsCurrent`, and into CI).
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DOCS_DIR = ROOT / "docs"
README = ROOT / "README.md"
ALLOWLIST_FILE = ROOT / "scripts" / "check-docs-current-allowlist.txt"
MODULES = ["platform-core", "platform-web", "platform-security", "platform-observability"]

errors: list[str] = []


# The Kotlin Backend Foundation guide (the overview and its section pages) is the captain's
# own document and out of scope: it documents a generated project, so its type names must
# not count as documenting the library. Matched by the first part of the path under docs/.
EXCLUDED_DOC_PATHS = {"kotlin-backend-foundation.md", "backend-foundation"}


def is_excluded(path: Path) -> bool:
    return path.relative_to(DOCS_DIR).parts[0] in EXCLUDED_DOC_PATHS


def doc_files() -> list[Path]:
    return sorted(f for f in DOCS_DIR.rglob("*.md") if not is_excluded(f)) + [README]


def doc_text() -> str:
    return "\n".join(f.read_text() for f in doc_files())


# --- Check 1: version consistency -------------------------------------------------


def check_versions() -> None:
    readme_text = README.read_text()
    badge_match = re.search(r"version-(\d+\.\d+\.\d+)-blue", readme_text)
    if not badge_match:
        errors.append(f"{README.relative_to(ROOT)}: no version badge found (expected 'version-X.Y.Z-blue')")
        return
    current = badge_match.group(1)

    coord_re = re.compile(r"hu\.gergoimre\.platform:(platform-\w+):(\d+\.\d+\.\d+)")
    for path in doc_files():
        text = path.read_text()
        for lineno, line in enumerate(text.splitlines(), start=1):
            for artifact, version in coord_re.findall(line):
                if version != current:
                    errors.append(
                        f"{path.relative_to(ROOT)}:{lineno}: pins {artifact}:{version}, "
                        f"but the current version (from {README.relative_to(ROOT)}'s badge) is {current} "
                        "— update this line to the current version"
                    )


# --- Check 2: every public type is documented somewhere ---------------------------

TYPE_DECL_RE = re.compile(
    r"^(?P<indent>\s*)(?P<modifiers>(?:@\w+(?:\([^)]*\))?\s+)*)"
    r"(?P<visibility>public|private|internal|protected)?\s*"
    r"(?:(?:sealed|abstract|open|final|data|enum|inner|annotation|value|fun)\s+)*"
    r"(?:class|interface|object)\s+(?P<name>[A-Z]\w*)",
)
TYPEALIAS_RE = re.compile(r"^\s*(?P<visibility>public|private|internal)?\s*typealias\s+(?P<name>[A-Z]\w*)")


def load_allowlist() -> set[str]:
    if not ALLOWLIST_FILE.exists():
        return set()
    names = set()
    for line in ALLOWLIST_FILE.read_text().splitlines():
        line = line.split("#", 1)[0].strip()
        if line:
            names.add(line)
    return names


def public_types_in(kt_file: Path) -> list[str]:
    names = []
    for line in kt_file.read_text().splitlines():
        m = TYPE_DECL_RE.match(line)
        if m and m.group("visibility") in (None, "public"):
            names.append(m.group("name"))
            continue
        m = TYPEALIAS_RE.match(line)
        if m and m.group("visibility") in (None, "public"):
            names.append(m.group("name"))
    return names


def check_public_types_documented() -> None:
    allowlist = load_allowlist()
    docs = doc_text()
    for module in MODULES:
        main_src = ROOT / module / "src" / "main" / "kotlin"
        if not main_src.exists():
            continue
        for kt_file in sorted(main_src.rglob("*.kt")):
            for name in public_types_in(kt_file):
                if name in allowlist:
                    continue
                if not re.search(rf"\b{re.escape(name)}\b", docs):
                    errors.append(
                        f"{kt_file.relative_to(ROOT)}: public type '{name}' is not named anywhere "
                        f"under docs/ — document it, or add it to "
                        f"{ALLOWLIST_FILE.relative_to(ROOT)} with a reason if it's a genuine exception"
                    )


# --- Check 3: every @ConfigurationProperties leaf property is documented ----------


def kebab(name: str) -> str:
    return re.sub(r"(?<!^)(?=[A-Z])", "-", name).lower()


def strip_kdoc(text: str) -> str:
    return re.sub(r"/\*.*?\*/", "", text, flags=re.DOTALL)


def split_top_level(text: str) -> list[str]:
    parts, depth, current = [], 0, []
    for ch in text:
        if ch in "(<[":
            depth += 1
        elif ch in ")>]":
            depth -= 1
        if ch == "," and depth == 0:
            parts.append("".join(current))
            current = []
        else:
            current.append(ch)
    if "".join(current).strip():
        parts.append("".join(current))
    return parts


PARAM_RE = re.compile(r"val\s+(\w+)\s*:\s*([\w.]+)")


def extract_class_body(text: str, class_name: str) -> tuple[str, str] | None:
    """Returns (constructor param text, rest-of-class body text) for `data class <class_name>(...)  { ... }`."""
    m = re.search(rf"(?:data\s+)?class\s+{re.escape(class_name)}\s*\(", text)
    if not m:
        return None
    start = m.end()
    depth = 1
    i = start
    while depth > 0:
        if text[i] == "(":
            depth += 1
        elif text[i] == ")":
            depth -= 1
        i += 1
    ctor_text = text[start : i - 1]
    rest = text[i:]
    # Class body, if any (`{ ... }` immediately following, brace-depth aware).
    body = ""
    j = 0
    while j < len(rest) and rest[j] in " \t\n":
        j += 1
    if j < len(rest) and rest[j] == "{":
        depth = 1
        k = j + 1
        while depth > 0 and k < len(rest):
            if rest[k] == "{":
                depth += 1
            elif rest[k] == "}":
                depth -= 1
            k += 1
        body = rest[j + 1 : k - 1]
    return ctor_text, body


def leaf_paths(file_text: str, class_name: str, prefix: str, seen: frozenset[str] = frozenset()) -> list[str]:
    extracted = extract_class_body(file_text, class_name)
    if extracted is None:
        return []
    ctor_text, _ = extracted
    ctor_text = strip_kdoc(ctor_text)
    paths = []
    for param in split_top_level(ctor_text):
        m = PARAM_RE.search(param)
        if not m:
            continue
        name, type_name = m.group(1), m.group(2).rstrip("?").rsplit(".", 1)[-1]
        dotted = f"{prefix}.{kebab(name)}"
        nested = [] if type_name in seen else leaf_paths(file_text, type_name, dotted, seen | {type_name})
        if nested:
            paths.extend(nested)
        else:
            paths.append(dotted)
    return paths


CONFIG_PROPS_RE = re.compile(
    r'@ConfigurationProperties\s*\(\s*(?:prefix\s*=\s*|value\s*=\s*)?"([^"]+)"[^)]*\)'
    r"(?:\s*@\w+(?:\([^)]*\))?)*"
    r"\s*(?:(?:public|open|data|value)\s+)*class\s+(\w+)"
)


def check_configuration_properties_documented() -> None:
    config_ref = ROOT / "docs" / "reference" / "configuration.md"
    config_text = config_ref.read_text()
    for module in MODULES:
        main_src = ROOT / module / "src" / "main" / "kotlin"
        if not main_src.exists():
            continue
        for kt_file in sorted(main_src.rglob("*.kt")):
            text = kt_file.read_text()
            if "@ConfigurationProperties" not in text:
                continue
            found = CONFIG_PROPS_RE.findall(text)
            if not found:
                errors.append(
                    f"{kt_file.relative_to(ROOT)}: contains @ConfigurationProperties but the class it annotates "
                    "could not be recognised — declare it as `@ConfigurationProperties(\"prefix\")` or "
                    "`@ConfigurationProperties(prefix = \"prefix\")` directly on a class"
                )
                continue
            for prefix, class_name in found:
                paths = leaf_paths(text, class_name, prefix)
                if not paths:
                    errors.append(
                        f"{kt_file.relative_to(ROOT)}: no constructor properties could be extracted from "
                        f"@ConfigurationProperties class '{class_name}' — expected a primary constructor "
                        "of `val` properties"
                    )
                for dotted in paths:
                    if not re.search(rf"(?<![\w.-]){re.escape(dotted)}(?![\w.-])", config_text):
                        errors.append(
                            f"{kt_file.relative_to(ROOT)}: property '{dotted}' is not documented in "
                            f"{config_ref.relative_to(ROOT)} — add a row for it"
                        )


def main() -> int:
    check_versions()
    check_public_types_documented()
    check_configuration_properties_documented()
    if errors:
        print(f"check-docs-current.py: {len(errors)} problem(s) found:\n", file=sys.stderr)
        for e in errors:
            print(f"  - {e}", file=sys.stderr)
        return 1
    print("check-docs-current.py: OK — docs are current.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
