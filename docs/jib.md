# Jib-style image building

## Why and when is Jib Core used?

Jib Core is the plugin's **container-image assembler**, not its JRE generator.
For each enabled variant:

1. The plugin uses `jdeps` and `jlink` to select modules and create the JRE.
2. Jib Core combines that JRE, the application and dependencies with `fromImage`,
   and sets the launch command, environment and user.
3. Jib Core delivers the resulting image to Docker, a registry or a tar archive.

This avoids writing a Dockerfile or manually copying the JRE into an image.
Only `build`, `dockerBuild` and `buildTar` use Jib Core; `analyse`, `runtime`
and `validate` do not assemble images.

## How do I choose a build destination?

After [configuration](getting-started.md), choose a target:

| Goal | Destination | Docker daemon |
| --- | --- | --- |
| `slim-jre:build` | Registry | Not required |
| `slim-jre:dockerBuild` | Local Docker | Required |
| `slim-jre:buildTar` | Tar archive per variant | Not required |

Each includes analysis and runtime generation for enabled variants and their
aliases. Base pulls need network access; registry pushes need
[external credentials](docker.md#registry-and-archive-targets).

```sh
mvn package slim-jre:buildTar
mvn package slim-jre:build -Dslimjre.to.image=registry.example.com/team/app:1.0
```

## Do I need the Jib Maven plugin or a Dockerfile?

No. Jib Core is already included as an internal library; no separate Jib Maven
plugin configuration is needed. This plugin does not implement every Jib option:
use its own
[parameters](configuration.md), not `jib.*` properties or extensions.

## Runtime symbolic links

Runtime layers preserve safe internal symbolic links in the Jib layer model,
including links to files and directories. Relative links are kept relative.
Absolute links are accepted only when their targets remain inside the generated
runtime; host paths must not leak into the image. External targets remain
subject to the existing `allowExternalFileLinks` compatibility behavior.

Dangling, escaping, cyclic, and unsupported symlinks are rejected instead of
being silently copied. `omitJmodsFromFull` also prevents links from referring
to omitted `jmods` content.

For platform requirements, names, aliases and launch settings, see
[container usage](docker.md).
