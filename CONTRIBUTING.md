# Contributing

For design, see [architecture](docs/architecture.md); for usage,
see [getting started](docs/getting-started.md).

## How do I propose a change or report a bug?

Discuss large changes first. Bug reports should include plugin/Maven versions,
JDK vendor/version, OS/architecture, configuration and a minimal reproducer.
Remove private information; report vulnerabilities privately via [SECURITY.md](SECURITY.md).

## How do I prepare and verify a change?

Use Maven 3.9.9+ on Java 17+ and a full JDK with `jdeps`, `jlink` and `jmods`:

```sh
mvn verify
```

Keep changes focused, add regression tests and update affected docs. Consider
reflection, service loading and native/platform dependencies in detection changes.
Do not assume cross-platform runtime compatibility or commit credentials/build outputs.

Contributions are made under the repository's [Apache 2.0 license](LICENSE).
