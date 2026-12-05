# Jib-style image building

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

No. This plugin uses Jib Core internally, linking slim/full JREs from the local
JDK instead of taking Java from the base. It is not a drop-in implementation
of every Jib option: use this plugin's
[parameters](configuration.md), not `jib.*` properties or extensions.

For platform requirements, names, aliases and launch settings, see
[container usage](docker.md).
