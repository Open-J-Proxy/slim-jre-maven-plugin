# Release setup

Releases publish the signed plugin JAR, sources and Javadoc to Maven Central,
then create a GitHub Release. Publication is a real external operation.
Examples do not establish that any release is already published.

## What must be ready before a release?

- Authorization for `org.openjproxy` in the Sonatype Central Portal.
- A Central user token and GPG signing key with a publicly available public key.
- A `release` environment (Settings → Environments) with **rrobetti** as the
  only required reviewer. Environment protection rules must be configured in
  GitHub; the workflow cannot create the approval prompt itself. If rrobetti
  starts releases, allow self-review so they can approve them. Store these
  secrets there (or as repository secrets):
  `SONATYPE_USERNAME` (Central user-token username), `SONATYPE_PASSWORD`
  (Central user-token password), `GPG_PRIVATE_KEY` (armored private key),
  `GPG_PASSPHRASE`.
- The `release-dry-run` environment must not have protection rules or secrets.
  Dry runs use it instead of the protected `release` environment.
- Optional `RELEASE_TOKEN` (PAT with `repo` scope) if branch or tag rules
  block `github-actions[bot]` from pushing to the release branch.

Never commit or expose tokens, private keys or passphrases.

## How do I publish a release?

1. Optionally move the `## Unreleased` notes in `CHANGELOG.md` into shape.
2. Open Actions → **Release to Maven Central** → **Run workflow** and select
   the branch (`main` or `lts/X.Y`).
3. Optionally set **Release version** (see below) and tick **Dry run** to
   validate versions and the release build without publishing.
4. For a full release, approve the `release` job as rrobetti before the build
   starts. If no prompt appears, check the `release` environment's
   required-reviewer settings. The workflow fails closed if approval is missing.
   Dry runs skip approval.
5. The job computes versions, runs tests and builds sources/Javadoc, and shows
   the plan in its summary. Full releases then deploy to Central and wait until published,
   updates documented plugin versions and the changelog, tags `v<version>`,
   bumps `pom.xml` to the next SNAPSHOT, pushes, and creates the GitHub Release.

Do not push `v*` tags manually or deploy locally for the same version.

## How are versions chosen?

Without an override, the release version is the current POM version without
`-SNAPSHOT`. The next development version depends on the branch:

| Branch | Example | Next development version |
|---|---|---|
| `main`, release `X.Y.0` | `0.1.0-SNAPSHOT` → `0.1.0` | `0.2.0-SNAPSHOT` |
| `main`, release `X.Y.Z` (Z > 0) | `1.1.1-SNAPSHOT` → `1.1.1` | `1.1.2-SNAPSHOT` |
| `lts/X.Y` | `1.0.1-SNAPSHOT` → `1.0.1` | `1.0.2-SNAPSHOT` |

A custom **Release version** overrides the computed one:

- `X.Y.Z` (e.g. `1.0.0` for a major release): published as given; the next
  development version is derived from it using the table above.
- `X.Y.Z-<qualifier>` (e.g. `1.0.0-RC1`): published as a pre-release. Only
  the tag is pushed; the branch version and docs stay unchanged.

On `lts/X.Y` only `X.Y.z` versions are accepted, and existing tags are never reused.

## What if deployment failed or its state is uncertain?

Inspect workflow logs and Portal state for the exact coordinates/version
**before retrying**. A timeout or GitHub Release failure does not prove Central
publication failed. Nothing is pushed to Git before Central publication succeeds;
the only earlier change is an empty "verify Git push access" commit.

In particular, an `Unrecognized field "warnings"` error while waiting for
deployment status can occur after the bundle was uploaded and published. Check
the Portal before retrying; the sources and Javadoc may already be included.

- **Published:** never republish immutable versions. If pushing or the GitHub
  Release failed, recreate the tag, version bump and release manually from the
  logged commands; artifact corrections require a new version.
- **Processing or uncertain:** wait for terminal state or investigate; consult
  Central support if needed. Do not submit a competing deployment.
- **Awaiting action/validation failure:** follow Portal diagnostics to resolve
  or discard it. Retry only when unpublished and the old deployment cannot publish.
- **Failure before submission:** confirm no Portal deployment exists, then
  rerun the workflow.

Keep signing material and tokens out of logs and issue reports.

### Alternative: local release profile

Do not also use the workflow for the same version. Confirm the version is
neither published nor processing. Configure Maven's `central` server in
`settings.xml` with the Central token credentials and configure GPG locally.

The `release` profile attaches sources/Javadoc and signs artifacts. With a
reviewed non-SNAPSHOT version, its default command publishes and waits:

```sh
mvn -Prelease deploy
```

Consult Central plugin documentation before changing `central.autoPublish` or
`central.waitUntil`; this is not a dry run.
