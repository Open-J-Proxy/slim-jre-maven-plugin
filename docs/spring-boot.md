# Spring Boot applications

## How do I build images from a Boot application?

1. Configure Boot executable-JAR repackaging and [this plugin](getting-started.md).
2. Choose a [compatible Linux JDK/base](docker.md#runtime-and-platform-compatibility).
3. Package before image generation. When both execute at `package`, declare this
   plugin after Boot. Keep Boot's manifest launcher; do not override `mainClass`.

With Docker running:

```sh
mvn package slim-jre:dockerBuild
```

Both variants default to enabled. For registry/tar targets, see [Jib-style goals](jib.md).

## How do I check that the images work?

Inspect reports and test both images with production profiles: startup, TLS,
database connections and service providers. Reflection and auto-configuration
may need `additionalModules`. Launcher checks are not integration tests.
`validateApplication` expects `java -jar` to exit before timeout, making it
unsuitable for most long-running servers.

## How is the Boot archive handled?

Analysis extracts `BOOT-INF/classes` and nested `BOOT-INF/lib` JARs into
temporary inputs; packaging retains the unchanged archive and launches it with
`java -jar`. Other nested layouts are not generally covered.
See [analysis internals](architecture.md#what-exactly-does-analysis-inspect)
and [troubleshooting](troubleshooting.md).
