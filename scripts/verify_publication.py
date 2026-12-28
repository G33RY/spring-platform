#!/usr/bin/env python3
"""Verify a published Maven repository folder meets Maven Central's requirements.

Checks every spring-platform module at the given version, in the folder written by
`./gradlew publishAllPublicationsToStagingRepository -PreleaseVersion=<version>`:

- the POM names a name, description, url, licence, developer and scm
  (https://central.sonatype.org/publish/requirements/);
- every library module ships a sources jar and a javadoc jar;
- every file has a `.asc` signature.

Usage: python3 scripts/verify_publication.py build/staging-repo 1.0.0
Exit code 0 = everything present; non-zero = each missing piece is printed.
"""

from __future__ import annotations

import sys
import xml.etree.ElementTree as ET
from pathlib import Path

GROUP_PATH = Path("hu/gergoimre/platform")
LIBRARIES = ["platform-core", "platform-web", "platform-security", "platform-observability"]
BOM = "platform-bom"
NS = {"m": "http://maven.apache.org/POM/4.0.0"}
REQUIRED_POM_ELEMENTS = [
    "m:name",
    "m:description",
    "m:url",
    "m:licenses/m:license/m:name",
    "m:licenses/m:license/m:url",
    "m:developers/m:developer/m:name",
    "m:scm/m:url",
    "m:scm/m:connection",
]


def check_module(repo: Path, artifact: str, version: str, is_library: bool) -> list[str]:
    errors: list[str] = []
    folder = repo / GROUP_PATH / artifact / version
    if not folder.is_dir():
        return [f"{artifact}: {folder} does not exist - was it published at version {version}?"]

    pom_file = folder / f"{artifact}-{version}.pom"
    if not pom_file.is_file():
        return [f"{artifact}: no POM at {pom_file}"]
    pom = ET.parse(pom_file).getroot()
    for path in REQUIRED_POM_ELEMENTS:
        element = pom.find(path, NS)
        if element is None or not (element.text or "").strip():
            errors.append(f"{artifact}: POM is missing <{path.replace('m:', '')}>")

    if is_library:
        for classifier in ("", "-sources", "-javadoc"):
            jar = folder / f"{artifact}-{version}{classifier}.jar"
            if not jar.is_file():
                errors.append(f"{artifact}: missing {jar.name}")

    for file in sorted(folder.iterdir()):
        if file.suffix in {".asc", ".md5", ".sha1", ".sha256", ".sha512"}:
            continue
        if not file.with_name(file.name + ".asc").is_file():
            errors.append(f"{artifact}: {file.name} has no .asc signature")
    return errors


def main(argv: list[str]) -> int:
    if len(argv) != 3:
        print(__doc__, file=sys.stderr)
        return 2
    repo, version = Path(argv[1]), argv[2]
    errors: list[str] = []
    for artifact in LIBRARIES:
        errors += check_module(repo, artifact, version, is_library=True)
    errors += check_module(repo, BOM, version, is_library=False)
    if errors:
        print(f"verify_publication.py: {len(errors)} problem(s):", file=sys.stderr)
        for error in errors:
            print(f"  - {error}", file=sys.stderr)
        return 1
    print(f"verify_publication.py: OK - {len(LIBRARIES) + 1} modules at {version} meet Maven Central's requirements.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
