# Configuration

Configure the plugin under `<build><plugins>` in the application POM. For
example, modules used dynamically can be added explicitly:

```xml
<plugin>
  <groupId>org.openjproxy</groupId>
  <artifactId>slim-jre-maven-plugin</artifactId>
  <version>0.1.0-SNAPSHOT</version>
  <configuration>
    <additionalModules>
      <additionalModule>java.sql</additionalModule>
    </additionalModules>
  </configuration>
</plugin>
```

## Goals

- `analyse`: analyze inputs and report modules without creating a runtime.
- `runtime`: analyze inputs and generate only the slim runtime directory.
- `build`: generate both runtimes and publish `-slim` and `-full` images to a registry.
- `dockerBuild`: generate both runtimes and load both images into a local Docker daemon.
- `buildTar`: generate both runtimes and write two container image tar archives.
- `validate`: validate an existing runtime.
- `help`: show plugin help.

Ensure the application artifact exists before analysis or image generation,
including when another plugin repackages it. One invocation such as
`mvn package slim-jre:dockerBuild` packages and builds both images. Bind a
container goal to `package` to run it automatically; see
[getting started](getting-started.md). `build` no longer means runtime-only
generation; migrate existing runtime-only invocations to `runtime`.

## Parameters

| Parameter | Default | Purpose |
| --- | --- | --- |
| `artifact` | `${project.build.directory}/${project.build.finalName}.jar` | Application archive. |
| `jdkHome` | Maven JDK toolchain, otherwise Maven's `java.home` | Local JDK home. An explicit value takes precedence. |
| `outputDirectory` | `${project.build.directory}/slim-jre` | Generated runtime location. |
| `reportFile` | `${project.build.directory}/slim-jre-report.txt` | Text report location. |
| `jsonReportFile` | `${project.build.directory}/slim-jre-report.json` | JSON report location. |
| `additionalModules` | empty | JDK modules to add. |
| `excludedModules` | empty | Modules that must not occur in the slim runtime. The full runtime includes all available modules. |
| `additionalDependenciesDirectory` | unset | Directory of additional dependency JARs. |
| `failOnMissingDependencies` | `false` | Opt in to failing on unresolved dependencies rather than ignoring them. |
| `timeoutSeconds` | `120` | Timeout per external process, in seconds. |
| `cacheEnabled` | `true` | Reuse a matching generated image when possible. |
| `validate` | `true` | Validate the generated image. |
| `compression` | `2` | jlink compression level: 0, 1 or 2. |
| `stripDebug` | `true` | Strip debug information. |
| `excludeManPages` | `true` | Omit man pages. |
| `excludeHeaderFiles` | `true` | Omit header files. |
| `bindServices` | `false` | Ask jlink to bind service provider modules. |
| `validateApplication` | `false` | Opt in to running the application during validation. |
| `applicationArguments` | empty | Arguments passed to the application when enabled. |
| `applicationEnvironment` | empty | Environment variables passed to the application when enabled. |

For scalar parameters the `slimjre.` prefix may be used as a Maven user
property, for example `-Dslimjre.jdkHome=/path/to/jdk`. Configure lists and the
environment map in the POM. Do not put credentials in the POM or reports.
Running an application during a build can have side effects and may require
external services; only enable it for a suitable application and environment.
The application is invoked with `java -jar` and must exit successfully before
the process timeout. A server that keeps running normally times out.

Compression levels map to `0`, `1`, and `2` on JDK 17, and to `zip-0`, `1`,
and `zip-6` on JDK 21 and later; level `1` is deprecated by newer JDKs.
By default, analysis uses `--ignore-missing-deps` and also runs a missing-dependency
diagnostic included in the log and reports. Warnings remain visible; ignoring
missing dependencies cannot ensure the resulting module list is complete.
Cache reuse is bypassed in this mode so the diagnostic runs again. Enable
strict checking with `-Dslimjre.failOnMissingDependencies=true`.

## Container parameters

The following apply to `build`, `dockerBuild`, and `buildTar`:

| Parameter | Property | Default / purpose |
| --- | --- | --- |
| `toImage` | `slimjre.to.image` | Required for registry publication; otherwise `${project.artifactId}:${project.version}`. Output tags receive `-slim` and `-full`. |
| `fromImage` | `slimjre.from.image` | `gcr.io/distroless/java-base-debian12:nonroot`; common Linux base with Java's native-library dependencies, but no Java runtime, for both images. |
| `mainClass` | `slimjre.mainClass` | Manifest `Main-Class`; set explicitly if the application has no executable manifest. |
| `jvmFlags` | POM list | JVM arguments for the container launcher. |
| `args` | POM list | Application arguments in the container. |
| `environment` | POM map | Container environment; do not embed secrets. |
| `user` | `slimjre.user` | `65532:65532`; non-root user and group. |

Container `args`/`environment` are distinct from
`applicationArguments`/`applicationEnvironment`, which only apply to opt-in
local application validation. Container goals package but do not execute the
application during image assembly unless local application validation is
explicitly enabled. See [container usage](docker.md) for examples and platform
requirements.

Check the report and test the complete application. Ignoring unresolved
dependencies, excluding required modules or relying only on static analysis
can result in a runtime that fails later. See [limitations](how-it-works.md).
