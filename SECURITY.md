# Security

## Reporting a vulnerability

Please do not publish exploitable details in an issue, pull request, or public
discussion. Use the repository's **Security → Advisories → Report a
vulnerability** feature if it is enabled. Otherwise, contact a repository
maintainer privately through a channel available on their GitHub profile.
Include the affected version, a minimal reproducer, impact, and any suggested
mitigation. Do not include production secrets or private application data.

The maintainers will assess reports and coordinate disclosure and a fix as
resources permit. No response-time or support guarantee is implied.

## Operational considerations

The plugin analyzes artifacts and invokes local JDK tools during the Maven
build. Use trusted build inputs and a trusted JDK. Static module analysis
cannot prove that a generated runtime contains everything an application
needs; validate the application and its runtime in the target environment.
Consult [docs/how-it-works.md](docs/how-it-works.md) for details.

Container builds download base images and can publish application artifacts to
a registry. Use trusted bases, pin digests for reproducibility, and keep the
source JDK and base OS patched. Verify image tags and registry destinations
before publishing. Do not put credentials in the POM, container environment,
JVM arguments, or application layers; use external registry credential storage.
Full images contain more modules and tools than slim images and may have a
larger attack surface. Neither variant supplies missing third-party libraries.
