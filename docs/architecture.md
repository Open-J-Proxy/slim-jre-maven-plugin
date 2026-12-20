# Architecture

## How are the runtime modules selected?

The selected local JDK supplies `jdeps`, `jlink` and `jmods`. The plugin analyzes
application bytecode and runtime dependencies, then produces:

- **Slim:** detected modules plus `additionalModules`, checking `excludedModules`.
- **Full:** a copy of the selected full JDK, including tools, runtime modules,
  native libraries and in-tree runtime paths; module archives are omitted by
  default and can be retained with `omitJmodsFromFull=false`.

Jib Core layers each enabled runtime and the unchanged application onto the
selected base. Dependency analysis inputs are independent of dependency JARs
copied into the image. Self-contained JARs do not get duplicate Maven
dependency layers by default. The base supplies native libraries, not Java.
Nothing cross-compiles the JDK or verifies base libc compatibility; see
[platform requirements](docker.md#runtime-and-platform-compatibility).

## What exactly does analysis inspect?

`jdeps` reads class references without running the application. Spring Boot
inputs come from `BOOT-INF/classes` and `BOOT-INF/lib`; other nested layouts
are not generally covered. External image dependencies can be selected
independently from analysis inputs.

Temporary analysis copies omit `module-info.class`, including multi-release
descriptors, to avoid explicit/automatic-module resolution conflicts. Original
JARs and multi-release implementations remain unchanged. Only JDK modules are
linked; this does not validate the application's JPMS graph. Descriptor-only
requirements and dynamically loaded modules may need `additionalModules`.

Missing dependencies are diagnosed and ignored by default, bypassing cache
reuse so warnings repeat. Use `failOnMissingDependencies` for strict checking.
See [analysis limitations](troubleshooting.md#runtime-builds-but-the-application-fails).

## How are runtimes safely generated and delivered?

- External commands use argument lists and bounded execution.
- Locks and staged output prevent exposing partially generated runtimes.
- Eligible cache entries receive integrity and launcher checks before reuse.
- Unrecognized output directories are not replaced; disabled variants are untouched.
- `analyse` only reports; `runtime` links slim; `validate` checks an existing runtime.

Launcher/module validation is not an application test. Runtime-only goals do
not contact registries. Container goals share the pipeline; aliases reference
the same image. Registry publication is **not atomic**: an earlier image may
remain published after a later failure.

## How can I measure the result?

Run `bash benchmarks/benchmark.sh` for a synthetic JDK-only comparison. This
developer benchmark installs the plugin locally and writes to
`target/benchmark`; it does not predict production or Spring Boot performance.

One Linux x86_64 run with Temurin 17.0.21.1 and `--strip-debug`,
`--no-header-files`, `--no-man-pages`, `--compress=0` measured:

| Measurement | Slim | Full |
| --- | ---: | ---: |
| Size (`du -sk`, KiB) | 56,356 | 146,888 |
| Modules | 6 | 70 |
| Build wall time | 13,790 ms (Maven) | 9,720 ms (direct `jlink`) |
| Mean startup (5 samples) | 942 ms | 810 ms |

Cached Maven took 2,935 ms. Build timings are not directly comparable: Maven
includes startup and analysis. Startup samples had no warmup or statistical
controls. Measure your own application; these are not performance guarantees.
