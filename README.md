# Slim JRE Maven Plugin

This Maven plugin uses the JDK's `jdeps` and `jlink` tools to analyze an
application and build a custom Java runtime. Static analysis is best-effort:
reflection, service loading, native code and other runtime behavior can require
modules that are not detected. A generated runtime must be tested with the
actual application; see [limitations](docs/how-it-works.md).

## Requirements

- Maven 3.9.9 or later, running on Java 17 or later.
- A local full JDK 17 or later, including `jdeps`, `jlink`, and `jmods`.
- A built application artifact and its runtime dependencies.

The generated runtime is specific to the selected JDK's operating system,
architecture and C library/ABI. In particular, do not mix glibc and musl
Linux runtimes. See the [Docker](docs/docker.md) and [Jib](docs/jib.md) guidance.

## Getting started

Use `org.openjproxy:slim-jre-maven-plugin:0.1.0-SNAPSHOT` in the application
project. The snapshot may not be published: install it locally from source
first if needed. After packaging the application JAR, use the `analyse` and
`build` goals. See [getting started](docs/getting-started.md) for a complete
example and [configuration](docs/configuration.md) for options.

## Local benchmark

`bash benchmarks/benchmark.sh` builds a synthetic JDK-only application and
compares a slim image with an `ALL-MODULE-PATH` image from the same JDK. It
installs the plugin locally and writes logs and measurements under
`target/benchmark` by default. Results depend on the machine and JDK and do
not predict Spring Boot or production performance. Maven goal timings include
Maven startup; the full-image timing invokes `jlink` directly.

One local run of this synthetic application on Linux x86_64 with Temurin
17.0.21.1 produced the following results. Both images used `--strip-debug`,
`--no-header-files`, `--no-man-pages`, and `--compress=0`:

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

## Project documentation

- [Getting started](docs/getting-started.md)
- [Configuration](docs/configuration.md)
- [Limitations and validation](docs/how-it-works.md)
- [Spring Boot](docs/spring-boot.md)
- [Docker](docs/docker.md) and [Jib](docs/jib.md) guidance
- [Troubleshooting](docs/troubleshooting.md)
- [Release setup](docs/releasing.md)
- [Architecture and implementation plan](docs/architecture.md)
- [Contributing](CONTRIBUTING.md), [security](SECURITY.md), and
  [changelog](CHANGELOG.md)

Licensed under the [Apache License 2.0](LICENSE).
