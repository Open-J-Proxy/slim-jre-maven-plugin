# Troubleshooting

## Where should I start?

Find the failing stage, take the action below, then read the matching section.
Keep secrets out of logs and reports shared with maintainers.

| Symptom | First action |
| --- | --- |
| Missing tools or unsupported bytecode | [Check the selected full JDK](#jdk-tools-are-missing) |
| Missing artifact or classes | [Package first and inspect reports](#artifact-or-dependencies-cannot-be-analyzed) |
| Runtime builds, application fails | [Check missing modules and test real paths](#runtime-builds-but-the-application-fails) |
| Container cannot start | [Check the launcher and native ABI/libraries](#container-fails-to-start) |
| Registry push fails | [Check credentials and publication state](#why-did-registry-publication-fail) |
| Existing output is refused | [Use a dedicated runtime directory](#output-directory-cannot-be-replaced) |
| Old build invocation asks for a destination | [Switch runtime-only usage to runtime](#existing-build-goal-now-requests-an-image-destination) |

## JDK tools are missing

Run `mvn -version` to check for Maven 3.9.9 or later and identify Maven's Java
runtime. Use a full JDK containing `jdeps`, `jlink`, and `jmods`; a JRE alone
is not sufficient. If the plugin is configured to use a different JDK, check
that its home points to the JDK root.

## Artifact or dependencies cannot be analyzed

Build the application artifact before running a goal that analyzes it. Verify
the configured artifact path and Maven dependency resolution. Examine the
`jdeps` diagnostic for missing classes or unsupported archive layouts.
The selected JDK must also be able to analyze the application's class-file
version. Missing dependencies are ignored by default, with diagnostics in the
log and reports. Enable strict checking with
`-Dslimjre.failOnMissingDependencies=true`. Ignoring missing-dependency errors
can hide necessary modules and lead to a broken runtime; prefer resolving the
underlying issue.

<details>
<summary>Argument-file encoding errors: paths and system locale</summary>

The plugin invokes `jdeps` through the selected JDK's Java launcher using an
argument file. That file uses Maven's native encoding; arguments containing
characters it cannot encode are rejected rather than silently altered. If a
path triggers an encoding error, use a path representable in that encoding, or
configure a compatible system locale before starting Maven and the JDK tools.

</details>

## Output directory cannot be replaced

The plugin refuses to replace an existing output that it does not recognize as
its own generated image. Choose a dedicated output directory or, after checking
its contents, remove or move the existing directory yourself.

## Runtime builds but the application fails

Static analysis may miss modules used through reflection, service providers,
configuration-selected classes, JDBC drivers, native code, or optional
application paths. `jdeps` sees bytecode dependencies, not every runtime
behavior; `ServiceLoader` and files loaded outside the analyzed inputs require
particular care. Check the stack
trace and add required modules explicitly, then regenerate and test the runtime.
Also check that the runtime, native libraries and host have compatible OS, CPU
architecture and C library, and that needed certificates, locales and other
system resources are available.

Inspect `target/slim-jre-report.txt` and `target/slim-jre-report.json` (or your
configured report paths). Missing classes or unsupported layouts are not
automatically harmless. Add modules through
[configuration](configuration.md#how-do-i-add-a-module-that-analysis-misses);
extra modules can increase size.

Test representative startup, TLS, database connections, locales and service
providers using the generated Java executable and the same artifacts, settings,
native libraries and deployment environment as production. Include
certificates and time zones. `validate` normally checks the launcher/modules
only. Opt-in `validateApplication` runs `java -jar` with configured arguments
and environment, must exit successfully before the timeout, and can cause side
effects; use an appropriate test environment. Long-running servers usually
time out, so use integration tests rather than that check.

## Container fails to start

Check the executable path and permissions, the application JAR and entrypoint,
and base-image compatibility. Building an image successfully does not mean the
application was tested in it. Test the final image using your actual application
configuration; see [Docker](docker.md) and [Jib-style goals](jib.md).

Container goals require a Linux JDK on a supported Linux host architecture.
An ELF/platform error means the selected JDK cannot be packaged for that
container platform. A missing native-library or libc-version error at startup
requires a compatible base/JDK combination, not merely more JDK modules.

<details>
<summary>Missing libz.so.1 and older default base images</summary>

For `libz.so.1: cannot open shared object file`, the base is missing native
zlib. Earlier plugin builds defaulted to `gcr.io/distroless/cc-debian12:nonroot`,
which lacks it. For a compatible glibc JDK, explicitly set
`-Dslimjre.from.image=gcr.io/distroless/java-base-debian12:nonroot`, and rebuild
both images. Remove or update any explicit old `fromImage` setting in the POM.
There is now no default base: every container build requires `fromImage`.
This example base includes native Java dependencies, not another Java runtime.
Custom bases must supply the libraries and libc version required by your
selected JDK and application; no example base guarantees compatibility
with every JDK build. Alpine requires a musl JDK and suitable native libraries.

</details>

Verify the generated Java version and run the application on each supported
target platform. Changing a base or output directory does not cross-compile;
rebuild when the source JDK changes to include its security updates.

## Why did registry publication fail?

If registry publication fails, check `slimjre.to.image`, registry permissions,
Docker credential configuration/helpers and network access. The two
publications are separate: the slim image may already exist if the full image
fails to publish. For local work, use `dockerBuild` with a running Docker
daemon, or `buildTar` without a daemon.

## Existing build goal now requests an image destination

`build` now publishes paired container images, like Jib's registry goal. For the
old runtime-directory-only behavior, replace `slim-jre:build` with
`slim-jre:runtime`. For paired local images, use `slim-jre:dockerBuild`.
