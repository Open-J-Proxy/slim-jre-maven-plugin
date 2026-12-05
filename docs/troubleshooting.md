# Troubleshooting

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

## Argument-file encoding errors

The plugin invokes `jdeps` through the selected JDK's Java launcher using an
argument file. That file uses Maven's native encoding; arguments containing
characters it cannot encode are rejected rather than silently altered. If a
path triggers an encoding error, use a path representable in that encoding, or
configure a compatible system locale before starting Maven and the JDK tools.

## Output directory cannot be replaced

The plugin refuses to replace an existing output that it does not recognize as
its own generated image. Choose a dedicated output directory or, after checking
its contents, remove or move the existing directory yourself.

## Runtime builds but the application fails

Static analysis may miss modules used through reflection, service providers,
configuration, native code, or optional application paths. Check the stack
trace and add required modules explicitly, then regenerate and test the runtime.
Also check that the runtime, native libraries and host have compatible OS, CPU
architecture and C library, and that needed certificates, locales and other
system resources are available. See [how it works](how-it-works.md).

## Container fails to start

Check the executable path and permissions, the application JAR and entrypoint,
and base-image compatibility. Building an image successfully does not mean the
application was tested in it. Test the final image using your actual application
configuration; see [Docker](docker.md) and [Jib-style goals](jib.md).

Container goals require a Linux JDK on a supported Linux host architecture.
An ELF/platform error means the selected JDK cannot be packaged for that
container platform. A missing native-library or libc-version error at startup
requires a compatible base/JDK combination, not merely more JDK modules.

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

If registry publication fails, check `slimjre.to.image`, registry permissions,
Docker credential configuration/helpers and network access. The two
publications are separate: the slim image may already exist if the full image
fails to publish. For local work, use `dockerBuild` with a running Docker
daemon, or `buildTar` without a daemon.

## Existing build goal now requests an image destination

`build` now publishes paired container images, like Jib's registry goal. For the
old runtime-directory-only behavior, replace `slim-jre:build` with
`slim-jre:runtime`. For paired local images, use `slim-jre:dockerBuild`.
