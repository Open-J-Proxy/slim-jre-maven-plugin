# Security

Trust build inputs, local JDKs and base images: the plugin executes JDK tools
and packages application artifacts.

## How do I report a vulnerability privately?

Do not post exploitable details publicly. Use **Security → Advisories → Report
a vulnerability** if enabled; otherwise contact a maintainer privately through
their GitHub profile. Include affected version, reproducer, impact and mitigation,
without production secrets or private data. Maintainers coordinate fixes and
disclosure as resources permit; no response-time/support guarantee is implied.

## What should I check before building or publishing?

- Use trusted build inputs, a trusted JDK and trusted base images; pin base
  digests for reproducibility.
- Keep the source JDK and base OS patched; rebuild runtimes after JDK updates.
- Verify tags and registry destinations before publication.
- Keep credentials out of the POM, container environment, JVM arguments and
  application layers; use external registry credential storage.
- Test the application and runtime in the target environment. Static analysis
  is not proof of completeness; see
  [validation limitations](docs/troubleshooting.md#runtime-builds-but-the-application-fails).

## Operational risks

Opt-in application validation can have side effects; use a test environment.
Container builds download bases and may publish application artifacts.
Multi-variant publication is not atomic: inspect registry state after failure.
Full JREs include more modules and may have a larger attack surface; neither
variant supplies missing third-party libraries.
