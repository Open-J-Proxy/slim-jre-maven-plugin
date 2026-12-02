# Architecture and implementation plan

The plugin runs inside Maven on Java 17 or later. A selected local JDK supplies
`jdeps`, `jlink`, and the modules used to build a runtime for that JDK's
operating system and architecture.

```mermaid
flowchart LR
    A[Maven project and dependencies] --> B[Prepare analysis inputs]
    B --> C[jdeps and detection strategies]
    C --> D[Module overrides and dependency checks]
    D --> E[jlink]
    E --> F[Validate runtime]
    F --> G[Reports and cache]
    G --> H[Jib Core image layers]
    H --> I[Slim and full container images]
```

Responsibilities are separated between Maven goals, artifact preparation,
JDK and process handling, module analysis, runtime generation, validation,
cache handling, and reporting. External commands use argument lists and
bounded execution; extracted files and generated runtimes are isolated from
the original application artifact. Static analysis is best-effort: dynamically
loaded modules may require explicit configuration.

Implementation order:

1. Establish the Maven plugin build, goals, and local-JDK tool execution.
2. Prepare ordinary and nested-archive inputs and resolve runtime dependencies.
3. Analyse modules, apply overrides, generate and validate a runtime.
4. Add conservative caching, reports, and focused real-tool tests.
5. Document usage and limitations, and configure CI and release automation.

The analysis goal must not create a runtime, and application execution must
remain opt-in. Runtime publication must not expose a partially generated
runtime to concurrent builds. Container goals generate both a selected-module
and an all-module runtime from the same JDK, then use Jib Core to layer the
application and runtimes onto a common base. Container OS, architecture, and C
library must match the generated runtimes. Registry, Docker-daemon, and tar
targets share this pipeline; runtime-only goals do not contact registries.
