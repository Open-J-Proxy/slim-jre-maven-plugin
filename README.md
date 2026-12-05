# Slim JRE Maven Plugin

Build two runnable container images in one Maven invocation: a `-slim` image
with a tailored Java runtime and a `-full` image with the selected JDK's complete
module set. Image assembly uses Jib Core; no Dockerfile is required. The plugin
uses the JDK's `jdeps` and `jlink` tools to generate the runtimes.
Static analysis is best-effort:
reflection, service loading, native code and other runtime behavior can require
modules that are not detected. A generated runtime must be tested with the
actual application; see [limitations](docs/how-it-works.md).

## Requirements

- Maven 3.9.9 or later, running on Java 17 or later.
- A local full JDK 17 or later, including `jdeps`, `jlink`, and `jmods`.
- A built application artifact and its runtime dependencies.
- For container goals, Linux and a Linux JDK matching the base image's CPU
  architecture and C library/ABI. Docker is needed only for `dockerBuild`.

The generated runtime is specific to the selected JDK's operating system,
architecture and C library/ABI. In particular, do not mix glibc and musl
Linux runtimes. See the [Docker](docs/docker.md) and [Jib](docs/jib.md) guidance.

## Getting started

Use `org.openjproxy:slim-jre-maven-plugin:0.1.0-SNAPSHOT` in the application
project. The snapshot may not be published: install it locally from source
first if needed. Add the plugin to the application's POM:

```xml
<plugin>
  <groupId>org.openjproxy</groupId>
  <artifactId>slim-jre-maven-plugin</artifactId>
  <version>0.1.0-SNAPSHOT</version>
  <configuration>
    <fromImage>alpine:3.21</fromImage>
  </configuration>
  <executions>
    <execution>
      <phase>package</phase>
      <goals><goal>dockerBuild</goal></goals>
    </execution>
  </executions>
</plugin>
```

For an executable application JAR, build both local Docker images with one
command:

```sh
mvn package
```

Jib-style targets are `dockerBuild` (local Docker daemon), `build` (registry),
and `buildTar` (two image tar archives). All three generate the runtimes
automatically. Configure the image destination for registry builds; see
[getting started](docs/getting-started.md) and
[configuration](docs/configuration.md).

Set `slimImage`/`fullImage` to override names, `slimTags`/`fullTags` to add aliases,
and `buildSlim`/`buildFull` to select variants (both default to `true`).
See [the OJP example](docs/docker.md#ojp-with-a-mounted-driver-directory) for
an unsuffixed slim tag, a `-slim` alias and a `-full` image in one build.

Every container build requires an explicit `fromImage`; there is no default.
The example above requires a compatible musl JDK with `jmods`, running in a
compatible build environment. Bare Alpine must supply all native libraries
required by that JDK and application; use a prepared Alpine-based image if
needed. A glibc JDK cannot be used with this example; see
[base-image selection](docs/docker.md#runtime-and-platform-compatibility).

**Migration:** `build` now creates container images. Use `runtime` for the
previous runtime-directory-only behavior; `analyse` and `validate` remain
available. Application JARs are unchanged—slim/full are container tag suffixes,
not new JAR filenames. The execution above binds both-image generation to
`package`; without that execution, invoke `mvn package slim-jre:dockerBuild`.
See [getting started](docs/getting-started.md) for lifecycle ordering.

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
- [How it works: layered diagrams](docs/how-it-works.md#understand-it-in-layers)
- [Limitations and validation](docs/how-it-works.md#static-analysis-is-not-a-proof-of-completeness)
- [Spring Boot](docs/spring-boot.md)
- [Docker](docs/docker.md) and [Jib](docs/jib.md) guidance
- [Troubleshooting](docs/troubleshooting.md)
- [Release setup](docs/releasing.md)
- [Architecture and implementation plan](docs/architecture.md)
- [Contributing](CONTRIBUTING.md), [security](SECURITY.md), and
  [changelog](CHANGELOG.md)

Licensed under the [Apache License 2.0](LICENSE).
