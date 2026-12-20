# Changelog

Newest first; see [README](README.md) for usage.

## Unreleased

- Allow image dependency packaging to be disabled for self-contained JARs, while
  retaining those dependencies for module analysis.
- Manual, approval-gated release workflow with automatic or custom versions.
- Slim/full image names, aliases and variant switches; OJP three-tag configuration.
- Required `fromImage`; platform guidance and OJP driver/log/data paths.
- Paired JRE images via Jib Core: `build`, `dockerBuild`, `buildTar`.
  Runtime-only generation moves to `runtime`; application JARs remain unchanged.
- Initial custom-runtime generation with JDK tools.
