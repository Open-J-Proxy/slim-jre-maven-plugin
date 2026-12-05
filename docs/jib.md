# Jib-style image building

The plugin uses **Jib Core** internally; a separate Jib Maven plugin execution,
Dockerfile, or manual runtime-copy step is not required.

| Goal | Destination | Docker daemon |
| --- | --- | --- |
| `slim-jre:build` | Registry, enabled variants and aliases | Not required |
| `slim-jre:dockerBuild` | Local Docker, enabled variants and aliases | Required |
| `slim-jre:buildTar` | One archive per enabled variant, with aliases | Not required |

Use the goal in the same Maven invocation that packages the application,
for example `mvn package slim-jre:dockerBuild`. Each goal includes analysis
and runtime generation. To run during `mvn package` without naming another
goal, configure a [lifecycle execution](getting-started.md).

Goal names and target semantics mirror Jib, but this is not a drop-in
implementation of every Jib option. The distinguishing behavior is automatic
generation of **slim and full runtimes and images** by default. Select variants
with `buildSlim`/`buildFull`, override names with `slimImage`/`fullImage`, and add
same-repository aliases with `slimTags`/`fullTags`. Configuration uses this plugin's
parameters, not `jib.*` properties or Jib extension configuration.

Unlike typical Jib configurations that take Java from the base image, this
plugin links Java from the selected local JDK and uses a non-Java base for both
variants. Container goals therefore currently require Linux; changing a base
image cannot cross-compile a local macOS/Windows JDK or change its native ABI.

For destinations, launch configuration and compatibility requirements, see
[Docker and container images](docker.md) and [configuration](configuration.md).
