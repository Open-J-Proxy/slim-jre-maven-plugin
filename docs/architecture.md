# Architecture

For a first build, use [getting started](getting-started.md). This reference
explains how the local JDK, analysis and image assembly fit together.

## How are the runtime modules selected?

The plugin runs inside Maven on Java 17 or later. A selected local JDK supplies
`jdeps`, `jlink`, and the modules used to build a runtime for that JDK's
operating system, CPU architecture and C library/ABI. The base image supplies
the OS foundation, not the Java runtime. Nothing cross-compiles JDK native code.

```mermaid
flowchart TD
    Inputs["Application and runtime dependencies"] --> Scan["jdeps: bytecode references"]
    Scan --> Selection["Detected modules + additions; check exclusions"]
    JDK["Selected local JDK: tools and jmods"] --> Scan
    JDK --> Slim["jlink: slim runtime"]
    Selection --> Slim
    JDK --> Full["jlink: every module in jmods"]
    Slim --> Images["Jib Core: runtime + unchanged application + compatible base"]
    Full --> Images
```

Responsibilities are separated between Maven goals, artifact preparation,
JDK and process handling, module analysis, runtime generation, validation,
cache handling, and reporting. External commands use argument lists and
bounded execution; extracted files and generated runtimes are isolated from
the original application artifact. Static analysis is best-effort: dynamically
loaded modules may require explicit configuration. Only enabled variants are
generated. Full is an all-module linked runtime, not a copy of the JDK
installation or a guarantee of correctness. Neither variant supplies missing
third-party libraries or minimizes application classes.

## What exactly does analysis inspect?

`jdeps` reads compiled class references without running the application.
The plugin analyzes the application and resolved runtime dependencies.
Spring Boot inputs are extracted from `BOOT-INF/classes` and nested JARs in
`BOOT-INF/lib`; other nested archive layouts are not generally covered.
See [Boot packaging](spring-boot.md).

<details>
<summary>Classpath analysis, JPMS and temporary module descriptors</summary>

Application and dependency classes are classpath inputs. Temporary analysis
copies of modular JARs omit `module-info.class`, including multi-release
descriptors. This avoids resolution errors when explicit modules depend on
automatic modules such as OpenTelemetry SDK libraries. Original JARs and
multi-release class implementations remain unchanged.

Only JDK modules are linked: this is not validation of the application's JPMS
module graph. Requirements declared only in module descriptors, like dynamically
loaded modules, may need `additionalModules`. Missing bytecode dependencies are
reported and ignored by default; `failOnMissingDependencies` enables strict
checking. Ignoring them bypasses runtime cache reuse so diagnostics are repeated.

</details>

## How are runtimes safely generated and delivered?

```mermaid
flowchart LR
    Check["Check names, launch settings, platform and paths"] --> Prepare["Prepare inputs"]
    Prepare --> Runtime["Generate or reuse each enabled runtime"]
    Runtime --> Validate["Configured runtime checks and reports"]
    Validate --> Assemble["Jib Core assembly"]
    Assemble --> Deliver["Docker daemon, registry or tar"]
```

Runtime work uses locks and staged output so concurrent builds do not see a
partially generated runtime. Eligible cache entries are integrity-checked and
receive launcher checks before reuse. Existing unrecognized output directories
are not replaced. Disabled variants leave their existing outputs untouched.

`analyse` writes text and JSON reports without creating a runtime. `runtime`
links detected and explicitly added modules, checks exclusions against selected
and linked modules, and normally runs `java --list-modules`. `validate` checks
an existing runtime. These launcher/module checks are not application tests.
See [report paths and controls](configuration.md#parameters) and
[validation limitations](troubleshooting.md#runtime-builds-but-the-application-fails).

Container goals share the pipeline and use the same application and base.
Aliases label the same image, not extra runtime builds. Registry and tar
targets do not require Docker, but base pulls require network access; the Docker
target requires a running daemon. Multi-image registry delivery is not atomic:
an earlier image can remain published after a later failure. Runtime-only
goals do not contact registries.

## How can I measure the result?

Measure your own application: size and build time depend on module selection,
JDK distribution, platform, compression and dependencies. There is no universal
size or performance claim.

<details>
<summary>Local synthetic benchmark procedure and one measured run</summary>

`bash benchmarks/benchmark.sh` builds a synthetic JDK-only application and
compares a slim image with an `ALL-MODULE-PATH` image from the same JDK. It
installs the plugin locally and writes logs and measurements under
`target/benchmark` by default. Results depend on the machine and JDK and do
not predict Spring Boot or production performance. Maven goal timings include
Maven startup; the full-image timing invokes `jlink` directly.

One local run on Linux x86_64 with Temurin 17.0.21.1 produced these results.
Both images used `--strip-debug`, `--no-header-files`, `--no-man-pages`,
and `--compress=0`:

| Measurement | Slim image | Full image |
| --- | ---: | ---: |
| Size (`du -sk`, KiB) | 56,356 | 146,888 |
| Modules | 6 | 70 |
| Build wall time | 13,790 ms (Maven goal) | 9,720 ms (direct `jlink`) |
| Mean startup (5 samples) | 942 ms | 810 ms |

The cached Maven invocation took 2,935 ms. Maven timings include startup and
analysis, whereas the full-image timing is `jlink` only; they are not directly
comparable. Startup samples include JVM launch and application initialization,
without warmup or statistical controls. These machine-dependent measurements
are not performance claims, and no Spring Boot result was measured.

</details>

<details>
<summary>Original implementation plan and invariants</summary>

1. Establish the Maven plugin build, goals, and local-JDK tool execution.
2. Prepare ordinary and nested-archive inputs and resolve runtime dependencies.
3. Analyse modules, apply overrides, generate and validate a runtime.
4. Add conservative caching, reports, and focused real-tool tests.
5. Document usage and limitations, and configure CI and release automation.

The analysis goal must not create a runtime, and application execution must
remain opt-in. Runtime publication must not expose a partially generated
runtime to concurrent builds. Container goals generate the enabled selected-module
and/or all-module runtime from the same JDK, then use Jib Core to layer the
application and runtimes onto a common base. Container OS, architecture, and C
library must match the generated runtimes. Registry, Docker-daemon, and tar
targets share this pipeline; runtime-only goals do not contact registries.

</details>
