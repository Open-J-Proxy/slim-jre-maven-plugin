# Configuration

Goal and parameter reference; start with [getting started](getting-started.md).

## How do I add a module that analysis misses?

Add dynamically required modules in the application POM's `<build><plugins>`.
Use a released version from Maven Central (`0.1.0` shown).

```xml
<plugin>
  <groupId>org.openjproxy</groupId>
  <artifactId>slim-jre-maven-plugin</artifactId>
  <version>0.1.0</version>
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

## Container parameters

The following apply to `build`, `dockerBuild`, and `buildTar`:

| Parameter | Property | Default / purpose |
| --- | --- | --- |
| `toImage` | `slimjre.to.image` | Naming template; defaults to `${project.artifactId}:${project.version}` for Docker/tar. Derived tags receive `-slim`/`-full`. Registry builds require this or explicit names for every enabled variant. |
| `buildSlim` | `slimjre.buildSlim` | `true`; generate the slim runtime and image. |
| `buildFull` | `slimjre.buildFull` | `true`; generate the full runtime and image. |
| `slimImage` | `slimjre.slim.image` | Optional exact slim image reference, overriding the derived name; no suffix is added. |
| `fullImage` | `slimjre.full.image` | Optional exact full image reference, overriding the derived name; no suffix is added. |
| `slimTags` | POM list | Additional bare tags for the slim image's repository, e.g. `1.0.0-slim`. Same image, not another runtime build. |
| `fullTags` | POM list | Additional bare tags for the full image's repository. |
| `fromImage` | `slimjre.from.image` | Required; no default. Choose a Linux base compatible with the selected JDK and its native dependencies. Used for both images. |
| `mainClass` | `slimjre.mainClass` | Manifest `Main-Class`; set explicitly if the application has no executable manifest. |
| `jvmFlags` | POM list | JVM arguments for the container launcher. |
| `args` | POM list | Application arguments in the container. |
| `environment` | POM map | Container environment; do not embed secrets. |
| `user` | `slimjre.user` | `65532:65532`; non-root user and group. |
| `packageDependencies` | `slimjre.packageDependencies` | `true`; copy analyzed dependency JARs into the image. Set to `false` for self-contained artifacts whose dependencies are already bundled. Analysis still includes the dependencies. |

`args`/`environment` configure containers;
`applicationArguments`/`applicationEnvironment` configure opt-in local validation.
Assembly does not otherwise execute the application. See [container usage](docker.md).
When dependency packaging is disabled, any external JARs required at runtime
must be supplied separately; this also applies to JARs from
`additionalDependenciesDirectory`.

### What are the naming and variant constraints?

- Enable at least one variant; disabled outputs remain untouched.
- Extra tags belong to their variant's repository; exact names may use different repositories.
- Digest destinations, invalid tags and overlapping slim/full destinations or aliases are rejected.
- Tar filenames remain `slim.tar`/`full.tar`, each containing all that variant's tags.

Inspect reports and [test the application](troubleshooting.md#runtime-builds-but-the-application-fails).
