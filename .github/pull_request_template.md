## What and why

<!-- What does this change do, and which problem does it solve? Link the issue. -->

## Docs updated

<!-- Name every page under docs/, README.md and CHANGELOG.md this change updates,
     or say why none apply. ./gradlew check fails when they drift. -->

## Checklist

- [ ] `./gradlew check` passes
- [ ] `python3 scripts/verify_doc_includes.py` passes
- [ ] `./gradlew publishToMavenLocal` passes
- [ ] `CHANGELOG.md` has an entry under `[Unreleased]` (for a user-visible change)
