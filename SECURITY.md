# Security

The plugin runs local JDK tools and packages application artifacts into images.
Treat build inputs, JDKs and base images as part of your trust boundary.

## How do I report a vulnerability privately?

Please do not publish exploitable details in an issue, pull request, or public
discussion. Use the repository's **Security → Advisories → Report a
vulnerability** feature if it is enabled. Otherwise, contact a repository
maintainer privately through a channel available on their GitHub profile.
Include the affected version, a minimal reproducer, impact, and any suggested
mitigation. Do not include production secrets or private application data.

The maintainers will assess reports and coordinate disclosure and a fix as
resources permit. No response-time or support guarantee is implied.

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

<details>
<summary>Image contents and operational risks</summary>

The plugin analyzes artifacts and invokes local JDK tools during the Maven
build. Application execution during validation is opt-in and may cause side
effects; use an appropriate test environment.
Container builds download base images and can publish application artifacts to
a registry. Publishing multiple variants is not atomic; check actual registry
state after a partial failure.
Full images contain more modules and tools than slim images and may have a
larger attack surface. Neither variant supplies missing third-party libraries.

</details>
