# Spring Boot applications

## How do I build images from a Boot application?

1. Configure Boot's executable JAR repackaging and
   [install/configure this plugin](getting-started.md).
2. Choose an explicit compatible base and a full Linux JDK with `jdeps`,
   `jlink` and `jmods`, matching the target CPU and libc/ABI. Alpine requires
   a musl JDK and the required native libraries in the base.
3. Package before image generation. If binding both plugins to `package`,
   declare this plugin after Boot repackaging. Keep Boot's manifest launcher;
   do not override `mainClass` with your application's class.

With Docker running:

```sh
mvn package slim-jre:dockerBuild
```

Both variants build by default; `buildSlim`/`buildFull` can skip either one.
Use [registry or tar goals](jib.md) if Docker is unavailable.

## How do I check that the images work?

Run the packaged application in both final images with the profiles and features
used in production. Check the analysis reports, add dynamically required modules
with `additionalModules`, and test startup, TLS, database connections and service
providers. A successful build or launcher check is not a Boot integration test.

Spring applications commonly use reflection, auto-configuration, service
providers, drivers, and features enabled only in particular profiles. Static
analysis can miss their module requirements.
The optional `validateApplication` check invokes `java -jar` and expects it to
exit before the timeout, so it is generally unsuitable for a server that
continues running. Use application-specific integration tests instead.

<details>
<summary>How the nested archive is analyzed and launched</summary>

A Spring
Boot executable archive has its own layout, including application classes and
nested dependency JARs, and is not equivalent to a simple JAR with a normal
classpath. The plugin extracts `BOOT-INF/classes` and `BOOT-INF/lib` JARs for
analysis. Check the analysis report and test the generated runtime with the
actual packaged application.

```mermaid
flowchart LR
    Jar["Boot executable JAR"] --> Extract["Extract classes + nested dependency JARs"]
    Extract --> Analyze["jdeps analysis"]
    Jar --> Launch["Unchanged archive: Boot launcher via java -jar"]
```

Other nested archive layouts are not generally covered. Only temporary analysis
inputs are extracted; container packaging retains Boot's nested-loader layout.

</details>

See [analysis internals](architecture.md#what-exactly-does-analysis-inspect) and
[troubleshooting](troubleshooting.md).
