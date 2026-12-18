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

The [release command](../scripts/release) moves Unreleased into a dated section and checks the candidate with the Python tests, Android debug build, JVM tests and lint. It restores the two metadata files if validation fails. On success it commits the version and changelog, creates an annotated local tag and verifies it. The preview leaves the checkout untouched and skips the build. The validation APK is a development build made before the release commit.

Inspect the commit and tag. For example, a release of 0.2.0 on `main` can be checked with `./scripts/release check v0.2.0`. When explicitly authorized, push both refs together with `git push --atomic origin main refs/tags/v0.2.0`, substituting the actual tag. A local tag alone does not run CI.

## Identifying and installing builds

| Build | Application ID | Version shown on Tools |
| --- | --- | --- |
| Local debug | `com.vordhosbn.shellcase.debug` | `0.1.0+gb4013a5`, with `.dirty` for local edits |
| CI test | `com.vordhosbn.shellcase.ci` | Base version plus the tagged Git revision |
| Production variant | `com.vordhosbn.shellcase` | Plain version, such as `0.1.0` |

A source archive without Git metadata uses `+unknown` for debug builds. Build a local copy of the CI variant with `./gradlew -PshellcaseCi=true :android:assembleDebug`.

The [tag workflow](../.github/workflows/release.yml) checks a pushed `v*` tag against its commit, version, previous Android code and changelog. It runs tests and lint, builds an ARM64 test APK, and checks its signature and embedded metadata.

Sign in to GitHub and open a successful [Shellcase test APK run](https://github.com/vordhosbnbg/shellcase/actions/workflows/release.yml). Download the artifact under **Artifacts**, extract it and run `sha256sum -c SHA256SUMS` in the extracted directory. [GitHub limits how long artifacts remain available](https://docs.github.com/en/actions/how-tos/manage-workflow-runs/download-workflow-artifacts).

The [v0.1.0 test build](https://github.com/vordhosbnbg/shellcase/actions/runs/50301173167) uses the original `dev.shellcase.host.ci` ID and has the earlier Codex-only interface. The table above describes builds from the current source.

Each application ID has separate storage, permissions, accounts and T3 identity. CI uses a disposable debug signing key. An APK from another run may require uninstalling the previous **CI test app**, which erases that app's private data. Keep important work in the existing local installation. Stop any other Shellcase server on the same phone before starting the test server because they share port 39853.

The workflow has read-only repository access. Production signing, migration from the development app and public distribution are separate decisions.
