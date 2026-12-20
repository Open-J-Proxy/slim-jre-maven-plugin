# Slim JRE Maven Plugin

Build two container images in one Maven invocation:

- **Slim:** a custom slim JRE with detected and explicitly added JDK modules.
- **Full:** the selected full JDK, retaining its command-line tools, modules,
  native libraries, and runtime paths.

`jlink` creates the slim JRE from the JDK's `jmods` (module files). The full
variant copies the selected JDK without `jmods` by default. Set
`omitJmodsFromFull=false` to retain them for in-container `jlink` or `jmod`
work. Jib Core packages each runtime with your
unchanged application and chosen base image. No Dockerfile is required; both
variants default to enabled.

```mermaid
flowchart LR
    App["1. Application"] --> Scan["1. jdeps: detect modules"]
    Jdk["2. Selected JDK"] --> Link["2. jlink: slim JRE"]
    Modules["2. JDK jmods"] --> Link
    Jdk --> Full["2. Copy full JDK"]
    Scan --> Link
    Link --> Runtimes["3. Slim / full runtimes"]
    Full --> Runtimes
    App --> Jib["3. Jib Core: assemble image"]
    Runtimes --> Jib
    Jib --> Docker["4. Docker"]
    Jib --> Registry["4. Registry"]
    Jib --> Tar["4. Tar archive"]
    classDef step1 fill:#dbeafe,stroke:#2563eb,color:#1e3a8a
    classDef step2 fill:#dcfce7,stroke:#16a34a,color:#14532d
    classDef step3 fill:#fef3c7,stroke:#d97706,color:#78350f
    classDef step4 fill:#f3e8ff,stroke:#9333ea,color:#581c87
    class App,Scan step1
    class Jdk,Modules,Link,Full step2
    class Runtimes,Jib step3
    class Docker,Registry,Tar step4
```

1. **Analyze:** `jdeps` finds the JDK modules used by the application.
2. **Create runtimes:** For the slim variant, `jlink` builds a JRE. For the full
   variant, the selected JDK is packaged as the runtime.
3. **Assemble:** Jib Core combines the runtime, application, and base image.
4. **Deliver:** choose Docker, a registry, or a tar archive.

See [Jib's role](docs/jib.md#why-and-when-is-jib-core-used) for delivery details.

Test both images: static analysis and launcher checks do not prove application
correctness. See [limitations](docs/troubleshooting.md#runtime-builds-but-the-application-fails).

## How do I build my first images?

Use a released version from Maven Central (`0.0.5` shown).

Prerequisites:

- Maven 3.9.9+ running on Java 17+.
- A packaged executable application JAR.
- Linux with a full JDK 17+ containing `jdeps`, `jlink` and `jmods`.
- A base image matching the JDK architecture and libc family, with required
  native libraries; see [platform requirements](docs/docker.md#runtime-and-platform-requirements).
- A running Docker daemon for `dockerBuild`.

Use a musl-built JDK with a musl base and a glibc-built JDK with a glibc base.

Add this to the application project's `pom.xml` (merge into existing
`<build><plugins>` if present):

```xml
<build>
  <plugins>
    <plugin>
      <groupId>org.openjproxy</groupId>
      <artifactId>slim-jre-maven-plugin</artifactId>
      <version>0.0.5</version>
      <configuration>
        <fromImage>your-compatible-linux-base:tag</fromImage>
      </configuration>
      <executions>
        <execution>
          <phase>package</phase>
          <goals><goal>dockerBuild</goal></goals>
        </execution>
      </executions>
    </plugin>
  </plugins>
</build>
```

- `fromImage` selects the required OS base; Java comes from your local JDK.
- The execution binds `dockerBuild` to Maven's `package` phase, so packaging
  also creates both images in local Docker. Plugin declaration alone does not bind it.
- For [image names, aliases and variant switches](docs/docker.md#names-variants-and-aliases)
  or other settings, see the [configuration reference](docs/configuration.md).

```sh
mvn package
```

This loads `<artifactId>:<version>-slim` and `-full`. Put this execution after
Boot or Shade repackaging. Without the execution, use
`mvn package slim-jre:dockerBuild`.

## What should I read next?

| Your question | Guide |
| --- | --- |
| How do I set up packaging or generate just a runtime? | [Getting started](docs/getting-started.md) |
| How do I run, name or publish images? | [Docker](docs/docker.md) |
| Can I build without Docker, and how does this differ from Jib? | [Jib-style goals](docs/jib.md) |
| How do I package and test a Boot application? | [Spring Boot](docs/spring-boot.md) |
| Why did analysis, startup or publication fail? | [Troubleshooting](docs/troubleshooting.md) |
| What does each option do? | [Configuration reference](docs/configuration.md) |
| How do analysis, caching and measurement work? | [Architecture](docs/architecture.md) |
| How do I contribute, report a vulnerability or release? | [Contributing](CONTRIBUTING.md), [security](SECURITY.md), [releasing](docs/releasing.md) |
| What changed? | [Changelog](CHANGELOG.md) |

**Migrating:** `build` now publishes container images; use `runtime` for the
old runtime-directory-only behavior.

Licensed under the [Apache License 2.0](LICENSE).
