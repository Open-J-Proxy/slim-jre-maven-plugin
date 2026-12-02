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
- `build`: analyze inputs and generate the runtime.
- `validate`: validate an existing runtime.
- `help`: show plugin help.

The `analyse` and `build` goals have a default lifecycle phase of `package`
when bound in an execution. Ensure the application artifact exists before
either runs, including when another plugin repackages it.

## Parameters

| Parameter | Default | Purpose |
| --- | --- | --- |
| `artifact` | `${project.build.directory}/${project.build.finalName}.jar` | Application archive. |
| `jdkHome` | Maven JDK toolchain, otherwise Maven's `java.home` | Local JDK home. An explicit value takes precedence. |
| `outputDirectory` | `${project.build.directory}/slim-jre` | Generated runtime location. |
| `reportFile` | `${project.build.directory}/slim-jre-report.txt` | Text report location. |
| `jsonReportFile` | `${project.build.directory}/slim-jre-report.json` | JSON report location. |
| `additionalModules` | empty | JDK modules to add. |
| `excludedModules` | empty | Modules that must not occur in the image. |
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

Check the report and test the complete application. Ignoring unresolved
dependencies, excluding required modules or relying only on static analysis
can result in a runtime that fails later. See [limitations](how-it-works.md).
