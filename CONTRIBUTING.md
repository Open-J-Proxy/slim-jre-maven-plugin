# Contributing

Thank you for helping improve the plugin. Start by describing the problem,
then make a focused change and validate it. For design context, see
[architecture](docs/architecture.md); for usage, see [getting started](docs/getting-started.md).

## How do I propose a change or report a bug?

Open an issue or discussion before starting a large change so the problem and
intended behavior can be agreed on.
For a bug report, include the plugin and Maven versions, the JDK vendor and
version, operating system and architecture, relevant configuration, and a
minimal reproducer. Remove credentials and other private information first.
Please report security vulnerabilities privately as described in
[SECURITY.md](SECURITY.md).

## How do I prepare and verify a change?

Use a full JDK, not a JRE: the plugin invokes JDK tools. Use Maven 3.9.9 or
later, running on Java 17 or later. Check your environment with `java -version`
and `mvn -version`. Tests that execute JDK tools need `jdeps` and `jlink`;
runtime linking also requires `jmods`. Then run:

```sh
mvn verify
```

Keep changes focused, add tests for behavior and regression cases, and update
the documentation when configuration or behavior changes.
Do not commit credentials, generated application artifacts, or local build outputs.

<details>
<summary>What deserves extra care in detection and platform changes?</summary>

Some tests or examples require additional platform-specific prerequisites;
do not assume a runtime built on one platform works on another. For changes to
module detection, consider reflection, service providers, native libraries,
and applications that use modules only at runtime.

</details>

Contributions are made under the repository's [Apache 2.0 license](LICENSE).
