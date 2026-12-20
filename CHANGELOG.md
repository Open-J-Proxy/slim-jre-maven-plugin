# Changelog

Newest first; see [README](README.md) for usage.

## Unreleased

## 0.0.5 - 2026-12-20

## 0.0.4 - 2026-12-20

- Omit `jmods` from full images by default; set `omitJmodsFromFull=false` to
  retain them for JDK tooling.

## 0.0.3 - 2026-12-20

## 0.0.2 - 2026-12-20

- Separate dependency analysis from image packaging; avoid copying Maven
  dependencies into self-contained application images by default.
- Add configurable application paths and launchers, arbitrary image files,
  permissions, ownership, runtime mount targets, and a full-JDK image variant.
- Document platform/JDK matching, jmods requirements, local testing and migration.
- Manual, approval-gated release workflow with automatic or custom versions.
- Flexible image names, aliases and variant switches.
- Paired runtime images via Jib Core: `build`, `dockerBuild`, `buildTar`.
  Runtime-only generation moves to `runtime`; application JARs remain unchanged.
- Initial custom-runtime generation with JDK tools.
