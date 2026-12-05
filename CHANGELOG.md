# Changelog

Changes are listed newest first. For current setup and limitations, start with
the [README](README.md).

## Unreleased

- Configure exact slim/full image names and extra tags, or disable either
  variant. OJP can publish unsuffixed slim, `-slim`, and `-full` tags in one build.

- Require explicit `fromImage` selection for container goals; document Alpine
  compatibility and OJP's baked-in driver, logging, and data-path configuration.

- Build paired `-slim` and `-full` container images through Jib Core using
  `build`, `dockerBuild`, and `buildTar`. Runtime-only generation moves to
  `runtime`; application JARs remain unchanged.
- Initial development of a Maven plugin for creating custom Java runtimes with
  JDK tooling.
