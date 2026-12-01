# Contributing

Thank you for helping improve the plugin. Open an issue or discussion before
starting a large change so the problem and intended behavior can be agreed on.
For a bug report, include the plugin and Maven versions, the JDK vendor and
version, operating system and architecture, relevant configuration, and a
minimal reproducer. Remove credentials and other private information first.
Please report security vulnerabilities privately as described in
[SECURITY.md](SECURITY.md).

## Development

Use a full JDK, not a JRE: the plugin invokes JDK tools. Use Maven 3.9.9 or
later, running on Java 17 or later. Check your environment with `java -version`
and `mvn -version`, then run:

```sh
mvn verify
```

Tests that execute JDK tools need a local JDK with `jdeps` and `jlink`. Some
tests or examples may require additional platform-specific prerequisites; do
not assume a runtime built on one platform works on another.

Keep changes focused, add tests for behavior and regression cases, and update
the documentation when configuration or behavior changes. For changes to
module detection, consider reflection, service providers, native libraries,
and applications that use modules only at runtime. Do not commit credentials,
generated application artifacts, or local build outputs.

Contributions are made under the repository's [Apache 2.0 license](LICENSE).
