# Release setup

Releases publish signed Maven artifacts to Central, then create a GitHub
Release. Publication is a real external operation, not a dry run.
Examples do not establish that any release is already published.

## What must be ready before a release?

- Authorization for `org.openjproxy` in the Sonatype Central Portal.
- A Central user token and GPG signing key with a publicly available public key.
- Actions secrets: `CENTRAL_USERNAME`, `CENTRAL_TOKEN`, `GPG_PRIVATE_KEY`
  (armored private key), `GPG_PASSPHRASE`.
- Maven 3.9.9+ within Maven 3, a full JDK and reviewed workflow permissions.

Never commit or expose tokens, private keys or passphrases.

## How do I publish the first release?

1. Complete the prerequisites and choose an unused version.
2. Change `pom.xml` from `0.1.0-SNAPSHOT` to the intended release (e.g. `0.1.0`),
   update the changelog, run `mvn verify`, review and commit. Confirm the exact
   non-SNAPSHOT version is on that commit.
3. After approval, push its matching `v<version>` tag, e.g. `v0.1.0`.
   This starts publication; do not also deploy locally.
4. Monitor Actions and the Central Portal until publication is confirmed.
   Verify artifacts and the GitHub Release, then commit the next development snapshot.

## What if deployment failed or its state is uncertain?

Inspect workflow logs and Portal state for the exact coordinates/version
**before retrying**. A timeout or GitHub Release failure does not prove Central
publication failed.

- **Published:** never republish immutable versions. Repair a failed GitHub
  Release separately; artifact corrections require a new version.
- **Processing or uncertain:** wait for terminal state or investigate; consult
  Central support if needed. Do not submit a competing deployment.
- **Awaiting action/validation failure:** follow Portal diagnostics to resolve
  or discard it. Retry only when unpublished and the old deployment cannot publish.
- **Failure before submission:** confirm no Portal deployment exists before
  retrying. Review changed contents and use an appropriate new version/tag;
  never silently change an existing release tag.

Keep signing material and tokens out of logs and issue reports.

## How does the tag workflow publish?

`v<version>` must match the non-SNAPSHOT POM version; the workflow does not
change it. It serializes same-version releases and creates a GitHub Release
only after Central publication succeeds.

### Alternative: local release profile

Do not also use the tag workflow. Confirm the version is neither published nor
processing. Configure Maven's `central` server in `settings.xml` with the
Central token credentials and configure GPG locally.

The `release` profile attaches sources/Javadoc and signs artifacts. With a
reviewed non-SNAPSHOT version, its default command publishes and waits:

```sh
mvn -Prelease deploy
```

Consult Central plugin documentation before changing `central.autoPublish` or
`central.waitUntil`; this is not a dry run.
