# Releasing Shellcase

[version.properties](../version.properties) sets the Android version name and code. Change them together when cutting a release. Commits between releases keep those values. The Cortex, T3 and Codex versions follow their own upstream releases.

## Choosing a version

| Change | Bump | Example |
| --- | --- | --- |
| Compatible bug fix | Patch | `0.1.0` → `0.1.1` |
| New capability, such as a second harness | Minor | `0.1.1` → `0.2.0` |
| Breaking change before 1.0 | Minor, with migration notes | `0.2.0` → `0.3.0` |
| First compatibility commitment | Major, by explicit decision | `0.3.0` → `1.0.0` |
| Breaking change after 1.0 | Major, with migration notes | `1.2.3` → `2.0.0` |

Use the largest applicable bump for the changes being released. Reserve 1.0 for a commitment to supported configurations, workspace preservation and upgrades. Internal refactors, tests and documentation alone can wait for the next release. Each release increments the [Android version code](https://developer.android.com/studio/publish/versioning) by one.

## Preparing a release

1. Add user-visible changes under **Unreleased** in the [changelog](../CHANGELOG.md) as work lands. Commit them along with the changes.
2. Use a clean branch with the previous release tag in its history and the [Android build prerequisites](../README.md#build-from-source). Fetch missing tags with `git fetch --tags`.
3. Preview the intended bump, then run it. Choose `patch`, `minor` or `major` as appropriate.

   ```sh
   ./scripts/release minor --dry-run
   ./scripts/release minor
   ```

The [release command](../scripts/release) moves Unreleased into a dated section and checks the candidate with the Python tests, Android debug and release builds, JVM tests and lint. It restores the two metadata files if validation fails. On success it commits the version and changelog, creates an annotated local tag and verifies it. The preview leaves the checkout untouched and skips the build. Local validation uses a development signing key for debug and leaves the release APK unsigned.

Inspect the commit and tag. For example, a release of 0.2.0 on `main` can be checked with `./scripts/release check v0.2.0`. When explicitly authorized, push both refs together with `git push --atomic origin main refs/tags/v0.2.0`, substituting the actual tag. The branch and tag pushes each start a CI run. Only the tag run can publish.

## Identifying and installing builds

| Build | Application ID | Version shown on Tools |
| --- | --- | --- |
| Local debug | `com.vordhosbn.shellcase.debug` | `0.1.0+gb4013a5`, with `.dirty` for local edits |
| CI test | `com.vordhosbn.shellcase.ci` | Base version plus the built Git revision |
| Production variant | `com.vordhosbn.shellcase` | Plain version, such as `0.1.0` |

A source archive without Git metadata uses `+unknown` for debug builds. Build a local copy of the CI variant with `./gradlew -PshellcaseCi=true :android:assembleDebug`.

### Continuous builds

[Android CI](../.github/workflows/release.yml) runs on pushes and pull requests. It runs the Python and JVM tests and Android lint. It builds both variants, verifies the test signature and checks each APK’s application ID, debug flag, version, ARM64 libraries and runtime assets. Every successful build uploads the installable **CI test** APK and its `SHA256SUMS`. A branch push never needs a version change.

Sign in to GitHub and open a successful [main build](https://github.com/vordhosbnbg/shellcase/actions/workflows/release.yml?query=branch%3Amain+event%3Apush). Download the `shellcase-…-arm64-test` archive under **Artifacts**, extract it and run `sha256sum -c SHA256SUMS` in the extracted directory. [GitHub limits how long artifacts remain available](https://docs.github.com/en/actions/how-tos/manage-workflow-runs/download-workflow-artifacts).

The [v0.1.0 test build](https://github.com/vordhosbnbg/shellcase/actions/runs/50301173167) uses the original `dev.shellcase.host.ci` ID and has the earlier Codex-only interface. The table above describes builds from the current source.

Each application ID has separate storage, permissions, accounts and T3 identity. CI uses a disposable debug signing key. An APK from another run may require uninstalling the previous **CI test app**, which erases that app's private data. Keep important work in the existing local installation. Stop any other Shellcase server on the same phone before starting the test server because they share port 39853.

## Rehearsing a release

Use **Actions → Android CI → Run workflow** on the branch or tag to check. The manual run uses the version committed at that revision. It signs the release variant with a disposable key, verifies the certificate and checksums, then discards that key and APK. The regular CI test artifact includes a preview of the pending changes or the current release notes. The rehearsal never creates a tag, requests the release environment or publishes a release.

To repeat the packaging checks locally, use a clean checkout with Python 3.11+, JDK 17, Android Build Tools 34.0.0 and the [build prerequisites](../README.md#build-from-source).

```sh
./gradlew -PshellcaseCi=true :android:assembleDebug :android:assembleRelease
python3 -B scripts/apk.py ci
python3 -B scripts/apk.py rehearse
./scripts/release notes --preview
```

## Signing and publication

**Public releases are enabled for Shellcase.** A pushed `v*` tag must first pass `./scripts/release check` with its annotated tag, matching commit and version, increasing version code and dated changelog. It also runs the disposable signing check. Repositories without `SHELLCASE_RELEASES_ENABLED=true` produce test APKs only.

Keep the [distribution review](#distribution-review) current, restrict creation of version tags to trusted maintainers and check who can edit release workflows. A tag can contain its own workflow and scripts. [GitHub deployment restrictions](https://docs.github.com/en/actions/reference/workflows-and-actions/deployments-and-environments) limit which refs can request environment secrets.

The `android-release` environment accepts only tags matching `v*.*.*`. The signing step reads these settings.

| Type | Name | Value |
| --- | --- | --- |
| Environment secret | `SHELLCASE_KEYSTORE_BASE64` | Single-line Base64 of the PKCS#12 keystore with alias `shellcase` |
| Environment secret | `SHELLCASE_KEYSTORE_PASSWORD` | Shared store and key password |
| Environment variable | `SHELLCASE_CERT_SHA256` | SHA-256 fingerprint of the production signing certificate |

Keep a separate encrypted recovery copy of the keystore and password. GitHub does not return [secret values](https://docs.github.com/en/rest/actions/secrets). Preserve the signing identity for [in-place Android updates](https://developer.android.com/google/play/app-updates).

To enable automatic publishing, set the **repository** variable `SHELLCASE_RELEASES_ENABLED` to `true` before pushing the next release tag. Only the publish job has repository write access. It checks the digest of the unsigned APK from the read-only build job on a fresh runner. Only the signing step receives the keystore and password. It uses [apksigner](https://developer.android.com/tools/apksigner) outside Gradle and checks the signed APK against the expected certificate and metadata.

The [publisher](../scripts/publish.py) creates a draft with the release's changelog entry and a comparison link. It uses the ID returned by GitHub so uploads can start before the draft appears in the release list. It checks the remote tag before and after upload and verifies GitHub's SHA-256 digests for the APK and `SHA256SUMS` before publishing.

If GitHub takes time to report both uploads and their digests, the publisher retries those reads for up to 15 seconds. A conflicting digest stops publication immediately. Rerun the failed job to resume the draft for the same annotated tag. The publisher reuses matching files, refuses to overwrite a manual draft and leaves a published release alone. If the unsigned artifact has expired, rerun **all jobs** for the original tag.

For a production APK from [GitHub Releases](https://github.com/vordhosbnbg/shellcase/releases), run `sha256sum -c SHA256SUMS` and `apksigner verify --print-certs shellcase-vVERSION-arm64.apk`. The expected certificate SHA-256 is `f2fab5f9841d73890700105eb3680acd67189b61ddba218f0045d3dbd9a5f52f`.

## Distribution review

The ARM64 APK includes [the upstream Cortex 1.30.11 runtime](android-host.md#integration-boundary), its [Apache 2.0 license](https://www.apache.org/licenses/LICENSE-2.0) and the font notices. CI compares the hook in each APK with the library built from the pinned submodule. The pinned bootstrap contains 89 Ubuntu package records, the development overlay five and the runtime overlay one. All 95 have copyright paths under `/usr/share/doc` in the combined archives. Cortex [patches the dynamic loader](https://github.com/ssfuisu/cortex/blob/v1.30.11/scripts/patch-bootstrap-ld.py) and [adjusts overlay dependency metadata](https://github.com/ssfuisu/cortex/blob/v1.30.11/scripts/build-dev-overlay.py). T3 and the coding agents download separately during setup.

Before distributing APKs, including through public CI artifacts, review the following items again whenever the runtime changes.

- Match all three archives' dpkg records to the exact source packages, build instructions and patches. Check notices for every bundled component and provide access to corresponding source where required, including for [GPL-covered binaries](https://spdx.org/licenses/GPL-3.0-only.html#licenseText). The Shellcase checkout alone does not include that source.
- Review branding and redistribution of the modified Ubuntu image under [Canonical’s policy](https://canonical.com/legal/intellectual-property-policy) and the component licenses. The distribution method and corresponding source locations still need verification.
