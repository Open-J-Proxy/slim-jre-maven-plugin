# Troubleshooting

## JDK tools are missing

Run `mvn -version` to identify Maven's Java runtime. Use a full JDK containing
`jdeps`, `jlink`, and `jmods`; a JRE alone is not sufficient. If the plugin is
configured to use a different JDK, check that its home points to the JDK root.

## Artifact or dependencies cannot be analyzed

Build the application artifact before running a goal that analyzes it. Verify
the configured artifact path and Maven dependency resolution. Examine the
`jdeps` diagnostic for missing classes or unsupported archive layouts.
The selected JDK must also be able to analyze the application's class-file
version.
Suppressing missing-dependency errors can hide necessary modules and lead to a
broken runtime; prefer resolving the underlying issue.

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
application was tested in it. The [Docker](docker.md) and [Jib](jib.md)
examples are illustrative, not verified integrations.
