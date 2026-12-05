# Slim JRE Maven Plugin

Build two runnable container images in one Maven invocation: a `-slim` image
with a tailored Java runtime and a `-full` image with the selected JDK's complete
module set. Image assembly uses Jib Core; no Dockerfile is required. The plugin
uses the JDK's `jdeps` and `jlink` tools to generate the runtimes.
Your application classes and dependency JARs stay unchanged. Both variants are
enabled by default; `buildSlim`/`buildFull` skip either branch.

```mermaid
flowchart LR
    App["Packaged application + selected local JDK + compatible base"] --> Plugin["Slim JRE plugin"]
    Plugin --> Slim["Slim image: selected Java modules"]
    Plugin --> Full["Full image: all modules in that JDK's jmods"]
```

Static analysis is not an application test. Test the actual images, especially
reflection, service loading and database access; see
[validation and limitations](docs/troubleshooting.md#runtime-builds-but-the-application-fails).

## How do I build my first images?

Use `org.openjproxy:slim-jre-maven-plugin:0.1.0-SNAPSHOT` in the application
project. The snapshot may not be published: install it locally from source
first if needed; [getting started](docs/getting-started.md) walks through setup.

Before using this Alpine example, you need Maven 3.9.9+ running on Java 17+,
a packaged executable application and a **full musl JDK 17+** with `jdeps`,
`jlink` and `jmods`, on a compatible Linux build environment. The JDK, base
and deployment must match CPU architecture and C library/ABI. Bare Alpine
must supply the native libraries required by your JDK and application; use a
[prepared compatible base](docs/docker.md#runtime-and-platform-compatibility)
if necessary. A glibc JDK cannot use this Alpine example. Docker must be running.

Add this plugin inside the application POM's `<build><plugins>`:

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

This loads `<artifactId>:<version>-slim` and `-full`. Run both with your real
application settings before deploying. Put this execution after any Boot or
Shade repackaging plugin. Without the execution, use
`mvn package slim-jre:dockerBuild`.

## What should I read next?

| Your question | Guide |
| --- | --- |
| How do I set up packaging or generate just a runtime? | [Getting started](docs/getting-started.md) |
| How do I run, name or publish images (including OJP)? | [Docker](docs/docker.md) |
| Can I build without Docker, and how does this differ from Jib? | [Jib-style goals](docs/jib.md) |
| How do I package and test a Boot application? | [Spring Boot](docs/spring-boot.md) |
| Why did analysis, startup or publication fail? | [Troubleshooting](docs/troubleshooting.md) |
| What does each option do? | [Configuration reference](docs/configuration.md) |
| How do analysis, linking, safety and caching work? | [Architecture](docs/architecture.md) |
| How do I measure size and startup? | [Benchmark details](docs/architecture.md#how-can-i-measure-the-result) |
| How do I contribute, report a vulnerability or release? | [Contributing](CONTRIBUTING.md), [security](SECURITY.md), [releasing](docs/releasing.md) |
| What changed? | [Changelog](CHANGELOG.md) |

**Migrating:** `build` now publishes container images; use `runtime` for the
old runtime-directory-only behavior.

Licensed under the [Apache License 2.0](LICENSE).
