# Jib-style image building

## How do I choose a build destination?

The plugin uses **Jib Core** internally. After
[setting up the application](getting-started.md), choose the target:

| Goal | Destination | Docker daemon |
| --- | --- | --- |
| `slim-jre:build` | Registry, enabled variants and aliases | Not required |
| `slim-jre:dockerBuild` | Local Docker, enabled variants and aliases | Required |
| `slim-jre:buildTar` | One archive per enabled variant, with aliases | Not required |

Before running these commands, configure an explicit compatible `fromImage`
and use Linux with a full local JDK containing `jdeps`, `jlink` and `jmods`.
Match OS, CPU and libc/ABI; Alpine requires musl and suitable native libraries.
Registry publication also needs destination permissions and
[external Docker credentials](docker.md#registry-and-archive-targets).

```sh
mvn package slim-jre:buildTar
mvn package slim-jre:build -Dslimjre.to.image=registry.example.com/team/app:1.0
```

Each goal includes analysis
and runtime generation. To run during `mvn package` without naming another
goal, configure a [lifecycle execution](getting-started.md).

## Do I need the Jib Maven plugin or a Dockerfile?

A separate Jib execution, Dockerfile or manual runtime-copy step is not needed.
Both variants build by default; `buildSlim`/`buildFull` skip a variant.
For names, aliases and launch settings, use
[container tasks](docker.md) and the [configuration reference](configuration.md).

<details>
<summary>Differences from standard Jib configuration</summary>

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

</details>
