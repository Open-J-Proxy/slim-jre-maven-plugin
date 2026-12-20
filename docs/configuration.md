# Configuration

Goal and parameter reference; start with [getting started](getting-started.md).

## How do I add a module that analysis misses?

Add dynamically required modules in the application POM's `<build><plugins>`.
Use a released version from Maven Central (`0.0.3` shown).

```xml
<plugin>
  <groupId>org.openjproxy</groupId>
  <artifactId>slim-jre-maven-plugin</artifactId>
  <version>0.0.3</version>
  <configuration>
    <additionalModules>
      <additionalModule>java.sql</additionalModule>
    </additionalModules>
  </configuration>
</plugin>
```

## Which goal should I use?

- `analyse`: analyze inputs and report modules without creating a runtime.
- `runtime`: analyze inputs and generate only the slim runtime directory.
- `build`: generate enabled runtimes and publish their images and aliases to a registry.
- `dockerBuild`: generate enabled runtimes and load their images and aliases into a local Docker daemon.
- `buildTar`: generate enabled runtimes and write one image tar archive per variant, including aliases.
- `validate`: validate an existing runtime.
- `help`: show plugin help.

Package first, after any repackaging. For example:
`mvn package slim-jre:dockerBuild`. Migrate old runtime-only `build` usage to `runtime`.

## Parameters

| Parameter | Default | Purpose |
| --- | --- | --- |
| `artifact` | `${project.build.directory}/${project.build.finalName}.jar` | Application archive. |
| `jdkHome` | Maven JDK toolchain, otherwise Maven's `java.home` | Local JDK home. An explicit value takes precedence. |
| `outputDirectory` | `${project.build.directory}/slim-jre` | Generated runtime location. |
| `reportFile` | `${project.build.directory}/slim-jre-report.txt` | Text report location. |
| `jsonReportFile` | `${project.build.directory}/slim-jre-report.json` | JSON report location. |
| `additionalModules` | empty | JDK modules to add. |
| `excludedModules` | empty | Modules that must not occur in the slim runtime. The full JDK variant is not trimmed. |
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

### How do I supply values?

Use `-Dslimjre.jdkHome=/path/to/jdk` for scalar properties; configure lists/maps
in the POM. Keep credentials out of configuration and reports.

### What does validation actually run?

Default validation checks the launcher/modules, not application correctness.
`validateApplication` opts into `java -jar`, which must exit successfully before
timeout; long-running servers usually time out. Execution may have side effects
or need external services, so use a suitable test environment.

Compression levels map to `0`, `1`, and `2` on JDK 17, and to `zip-0`, `1`,
and `zip-6` on JDK 21 and later; level `1` is deprecated by newer JDKs.
Default analysis uses `--ignore-missing-deps`, reports diagnostics and bypasses
cache reuse so warnings repeat. It cannot ensure completeness; enable strict
checking with `-Dslimjre.failOnMissingDependencies=true`.

## Container image parameters

The following apply to `build`, `dockerBuild`, and `buildTar`:

| Parameter | Property | Default / purpose |
| --- | --- | --- |
| `toImage` | `slimjre.to.image` | Naming template; defaults to `${project.artifactId}:${project.version}` for Docker/tar. Derived tags receive `-slim`/`-full`. Registry builds require this or explicit names for every enabled variant. |
| `buildSlim` | `slimjre.buildSlim` | `true`; generate the slim runtime and image. |
| `buildFull` | `slimjre.buildFull` | `true`; package the selected full JDK as an image. |
| `fullJdkHome` | `slimjre.fullJdkHome` | Optional separate JDK home for the full image. Use this when the slim build JDK provides jmods but the runtime JDK distribution does not. It must match the selected build JDK in Java version, architecture, and libc. |
| `omitJmodsFromFull` | `slimjre.omitJmodsFromFull` | `true`; omit the `jmods` directory from the packaged full JDK while retaining runtime modules, tools, libraries, legal notices, and unrelated JDK files. Set `false` to retain it. |
| `excludeJmodsFromFull` | `slimjre.excludeJmodsFromFull` | Compatibility alias for `omitJmodsFromFull`, used only when `omitJmodsFromFull` is not set; defaults to `true` when neither is set. |
| `slimImage` | `slimjre.slim.image` | Optional exact slim image reference, overriding the derived name; no suffix is added. |
| `fullImage` | `slimjre.full.image` | Optional exact full image reference, overriding the derived name; no suffix is added. |
| `slimTags` | POM list | Additional bare tags for the slim image's repository, e.g. `1.0.0-slim`. Same image, not another runtime build. |
| `fullTags` | POM list | Additional bare tags for the full image's repository. |
| `fromImage` | `slimjre.from.image` | Required; no default. Choose a Linux base compatible with the selected JDK and its native dependencies. Used for both images. |
| `applicationJarPath` | `slimjre.applicationJarPath` | `/app/app.jar`; normalized absolute Unix path for the application JAR. |
| `workingDirectory` | `slimjre.workingDirectory` | `/app`; normalized absolute Unix path. |
| `launcher` | `slimjre.launcher` | `auto`; `auto`, `jar`, or `classpath`. `auto` selects `jar` for Spring Boot archives and classpath otherwise. |
| `mainClass` | `slimjre.mainClass` | Manifest `Main-Class` by default; required for classpath launch if the manifest has none. |
| `jvmFlags` | POM list | JVM arguments for the container launcher. |
| `args` | POM list | Application arguments in the container. |
| `environment` | POM map | Container environment; do not embed secrets. |
| `user` | `slimjre.user` | `65532:65532`; container user and optional group. |
| `applicationDirectoryPermissions` | `slimjre.applicationDirectoryPermissions` | `755`; mode on the directory containing the application JAR. |
| `applicationDirectoryOwnership` | `slimjre.applicationDirectoryOwnership` | Defaults to `user`; owner of the application directory, JAR, and packaged dependencies. |
| `packageDependencies` | `slimjre.packageDependencies` | `false`; copy Maven runtime dependencies into the image. Analysis still includes them. |
| `externalDependencies` | POM list | JAR files to package independently of dependency analysis. |
| `externalDependenciesDirectory` | `slimjre.externalDependenciesDirectory` | Directory of JAR files to package independently of analysis. |
| `files` | POM list | Files or directory trees to copy. Each entry has `source`, `destination`, `filePermissions`, `directoryPermissions`, and optional `ownership`. |
| `mounts` | POM list | Empty absolute container directories prepared as runtime mount targets. Host contents are not copied into the image. |

`additionalDependenciesDirectory` is an analysis input only;
`externalDependenciesDirectory` is an image-packaging input only.
`packageDependencies=true` copies Maven dependencies, but does not copy files
from either extra directory. An executable self-contained JAR should keep
dependency packaging disabled to avoid duplicate JARs.

`jvmFlags` and `args` are separate argument arrays, preserving each item's
boundaries without shell parsing. Runtime environment overrides (for example
`docker run -e NAME=value`) replace image defaults. Assembly does not otherwise
execute the application. See [container usage](docker.md).

The full JDK contains runtime module data under `lib/modules`; distributable
`jmods/*.jmod` archives are inputs used by `jlink` and `jmod`. They are omitted
from the full image by default to save space; its runtime modules and JDK tools
remain. Set `omitJmodsFromFull=false` (or `-Dslimjre.omitJmodsFromFull=false`)
if in-container `jlink` or `jmod` work needs the archives. The source JDK is
never modified. `excludeJmodsFromFull` is an alias; if both are set, the
canonical `omitJmodsFromFull` wins, even if they conflict. `fullJdkHome` selects
a separate full runtime JDK; different build and full JDK homes must match
their Java version, architecture, and libc.

### What are the naming and variant constraints?

- Enable at least one variant; disabled outputs remain untouched.
- Extra tags belong to their variant's repository; exact names may use different repositories.
- Digest destinations, invalid tags and overlapping slim/full destinations or aliases are rejected.
- Tar filenames remain `slim.tar`/`full.tar`, each containing all that variant's tags.

See [migration guidance and path rules](docker.md#migration-from-the-previous-configuration).
Inspect reports and [test the application](troubleshooting.md#runtime-builds-but-the-application-fails).
