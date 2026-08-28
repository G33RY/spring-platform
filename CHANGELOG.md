# Changelog

All notable changes to this project are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project intends to follow [Semantic Versioning](https://semver.org/)
once the first tagged release ships.

## [Unreleased]

### Added

- `platform-core`: the shared error contract (`ErrorType`, `PlatformException`), the
  shared authorization contract (`Permission`, `PrincipalKind`, `AppPrincipal` with its
  `attribute`/`requireAttribute` tenant-agnostic helpers and masked `toString`),
  `Money` (same-currency arithmetic only), `Cursor`/`CursorCodec` (HMAC-signed keyset
  pagination with a key-rotation seam), `DomainEvent`, `deterministicId`, and the
  `Identifier` JDBC read/write helper for id value classes. No Spring dependency.
- Clock discipline enforced two ways in every module: detekt's `ForbiddenMethodCall`
  (type resolution, main sources) and an ArchUnit test over compiled bytecode, with a
  `GateAlignmentTest` proving the two gates forbid identical signatures.
- Repository skeleton: Gradle Kotlin DSL multi-module build, `build-logic/` convention
  plugins (`platform.kotlin-common-conventions`, `.quality-conventions`,
  `.spring-conventions`, `.publishing-conventions`), a shared version catalog,
  dependency locking, detekt + ktlint (via Spotless), and CI (`ci.yml`) / publish
  (`publish.yml`, on `v*` tags to GitHub Packages) workflows.
