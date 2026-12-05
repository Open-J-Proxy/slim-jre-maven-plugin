# Release setup

Releases publish signed Maven artifacts to Central and then create a GitHub
Release. Start with the checklist; publication and retries are real external
operations, not dry runs.

## What must be ready before a release?

Releasing requires authorization to publish the `org.openjproxy`
namespace to the Sonatype Central Portal, a Central user token, and a GPG
signing key whose public key is available to consumers. Never commit tokens,
private keys, or passphrases.

Use Maven 3.9.9 or later within the Maven 3 series and a full JDK.
Configure GitHub Actions secrets `CENTRAL_USERNAME`, `CENTRAL_TOKEN`,
`GPG_PRIVATE_KEY` (armored private key), and `GPG_PASSPHRASE`. Ensure the key
and namespace are authorized and review workflow permissions and settings.

## How do I publish the first release?

1. Verify ownership of `org.openjproxy` in the Central Portal, prepare a Central
   user token and GPG signing key, and configure the four workflow secrets
   above. Verify the public signing key is available to consumers.
2. Choose an unused release version. For example, change the current
   `0.1.0-SNAPSHOT` project version to `0.1.0` in `pom.xml`; update the
   changelog, run `mvn verify` with Maven 3.9.9 or later in the Maven 3 series
   and a full JDK, and review and commit the release changes. Confirm the
   selected commit contains the exact
   non-SNAPSHOT version.
3. After approval, create and push the matching tag on that commit, for example
   `v0.1.0`. This starts a real publication. Do not also run a local deploy
   for the same version.
4. Monitor the workflow and the Central Portal deployment until publication is
   confirmed; then verify the published artifacts and GitHub Release. Once
   released, move development to a new snapshot version and commit that change.

## What if deployment failed or its state is uncertain?

Before any retry, inspect the workflow logs and the Central Portal deployment
for the exact coordinates and version. A timeout, interrupted workflow, or
failed GitHub Release job does **not** prove Central publication failed. If
the deployment is still processing, wait for a terminal state; if its state
cannot be established, investigate rather than submitting another deployment.

- If Central already published the version, **never republish it**: published
  versions are immutable. If only the GitHub Release failed, create or repair
  that release separately without rerunning the publishing job. For artifact
  corrections, prepare a new version.
- If a deployment is awaiting action or failed validation, inspect its
  diagnostics and follow Central Portal guidance to resolve or discard it.
  Retry publication only after confirming the version is not published and
  the previous deployment cannot publish concurrently.
- If the build failed before submission, resolve the cause and confirm in the
  Portal that no deployment for that version exists before retrying. If a
  correction changes release contents, make a reviewed commit and use an
  appropriate new version and matching tag rather than silently changing an
  existing release tag.

Keep tokens and signing material out of logs and issue reports. If deployment
status remains ambiguous, consult Central support before retrying.

## How does the tag workflow publish?

The workflow is triggered by pushing `v<version>` matching the non-SNAPSHOT
project version; it does not change the version for you. It serializes releases
for the same version and creates a GitHub Release only after successful Central
publication. Do not treat this documentation as evidence that any particular
release has been published.

<details>
<summary>Alternative: publish locally with the release Maven profile</summary>

Do not also use the tag workflow for the same version. Before local deployment,
confirm the version is not already published or processing in Central.
The `release` Maven profile attaches sources and Javadoc, signs artifacts, and
uses the Central publishing plugin with server ID `central`.

Use Maven 3.9.9 or later within Maven 3. Configure that server in Maven
`settings.xml` with the Central token username and password, and configure GPG
signing for your environment. Use a non-SNAPSHOT project version, verify the
artifacts, and review the deployment before publication. With the default
profile settings, this command publishes and waits for publication:

```sh
mvn -Prelease deploy
```

`central.autoPublish` and `central.waitUntil` control the Central plugin's
publication behavior. Consult its documentation before changing them.
Publication is an external operation, not a dry run.

</details>
