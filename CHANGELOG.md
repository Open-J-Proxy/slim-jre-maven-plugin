# Changelog

## Unreleased

- Require explicit `fromImage` selection for container goals; document Alpine
  compatibility and OJP's baked-in driver, logging, and data-path configuration.

- Build paired `-slim` and `-full` container images through Jib Core using
  `build`, `dockerBuild`, and `buildTar`. Runtime-only generation moves to
  `runtime`; application JARs remain unchanged.
- Initial development of a Maven plugin for creating custom Java runtimes with
  JDK tooling. See the README for the current usage and limitations.
