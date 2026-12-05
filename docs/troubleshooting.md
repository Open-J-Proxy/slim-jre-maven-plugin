# Troubleshooting

Keep secrets out of shared logs and reports.

## JDK tools are missing

Check `mvn -version` and the selected `jdkHome`/toolchain. Use Maven 3.9.9+ on
Java 17+ and a full JDK with `jdeps`, `jlink` and `jmods`, not a JRE.
Point `jdkHome` at the JDK root. If a distribution omits `jmods`, select one
that includes them via `jdkHome` or a Maven toolchain. Errors identify the
missing component; do not mix modules from a different JDK/libc.

## Artifact or dependencies cannot be analyzed

Package first, after any Boot/Shade repackaging. Check the artifact path,
dependency resolution and `jdeps` diagnostics. The selected JDK must support
the application's class-file version and archive layout.

Missing dependencies are diagnosed but ignored by default; fix them or enable
`-Dslimjre.failOnMissingDependencies=true`. Ignoring errors can hide required modules.

For argument-file encoding errors, use paths representable in Maven's native
encoding or configure a compatible system locale before starting Maven.
Unencodable arguments are rejected, not silently changed.

## Output directory cannot be replaced

Unrecognized existing output is not overwritten. Choose a dedicated directory
or inspect its contents before moving/removing it yourself.

## Runtime builds but the application fails

Static analysis can miss reflection, service loading, JDBC drivers, native code
and configuration-selected paths. Inspect the stack trace and
`target/slim-jre-report.txt`/`.json`, add
[required modules](configuration.md#how-do-i-add-a-module-that-analysis-misses)
and regenerate. Full includes all selected JDK modules, not missing third-party JARs.

Test startup, TLS, database connections, locales and service providers with
production-like settings and native libraries. Check certificates/time zones too.
`validate` normally checks only the launcher/modules. Opt-in
`validateApplication` runs `java -jar`, may cause side effects and must exit
before timeout; use integration tests for long-running servers.

## Container fails to start

Check entrypoint, JAR, permissions and
[JDK/base compatibility](docker.md#runtime-and-platform-compatibility).
The plugin checks Linux/platform, tools and `jmods` and **warns that base
libc/native-library compatibility is unverified**. It does not inspect the base
or automatically detect musl.

- ELF/platform errors: select a matching Linux JDK via `jdkHome`/toolchain and
  use a supported host architecture.
- Missing native library/libc-version errors: fix the base/JDK combination,
  not the module list.
- `libz.so.1` missing: supply native zlib. The old
  `gcr.io/distroless/cc-debian12:nonroot` base lacks it; there is now no default base.
  Earlier Linux amd64 native-library startup probes used Temurin 17/21 with
  `gcr.io/distroless/java-base-debian12:nonroot`; these were not comprehensive
  OJP tests or assurance for other JDK builds/applications.
- Alpine: use a musl JDK with tools/`jmods` and required native dependencies,
  not glibc modules.

Changing the base does not cross-compile. Test both final images on target
platforms; rebuild after JDK updates.

## Why did registry publication fail?

Check `slimjre.to.image`, permissions, external Docker credentials/helpers and
network access. Publication is not atomic: slim may already be published when
full fails. Inspect registry state before retrying. For local work, use
`dockerBuild` with Docker or daemonless `buildTar`.

## Existing build goal now requests an image destination

`build` now publishes images. Replace runtime-only `slim-jre:build` with
`slim-jre:runtime`; use `slim-jre:dockerBuild` for local images.
