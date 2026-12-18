# Shellcase

*Your development environment, in your pocket.*

Shellcase hosts a development environment on an Android phone. Run T3 Code locally, use Codex, Claude Code or Antigravity to work in a private checkout and optionally give tools access to shared files such as Downloads.

**Status** · The [standalone Android prototype](docs/android-host.md) builds an ARM64 APK. It has a separate app identity and data directory. The [earlier phone experiments](docs/cortex-feasibility.md) used stock Cortex and an optional [desktop bridge](docs/desktop.md). The standalone app supports desktop access through T3 Connect.

## Build the prototype

Use JDK 17, Android SDK 35, CMake 3.22.1 and NDK 30.0.16248370. Set `ANDROID_HOME` to your SDK directory.

```sh
git submodule update --init --recursive
./gradlew :android:assembleDebug :android:testDebugUnitTest
```

The APK is at `android/build/outputs/apk/debug/android-debug.apk`. On first build, Gradle downloads the pinned Cortex release and verifies its SHA-256 before extracting the Ubuntu assets. T3 and each harness download on demand in the app.

## Versions and test builds

The Tools tab shows the Shellcase version and the Git revision of a debug build. A `.dirty` suffix means the checkout had local changes at build time. See the [changelog](CHANGELOG.md) for user-visible changes and the [release guide](docs/releases.md) for version bumps, local tags and CI test APKs.

## How it works

- Shellcase builds the runtime and PTY from the [official Cortex submodule](vendor/cortex). A foreground service owns the server while the Android UI is closed.
- The [T3 Code](https://github.com/pingdotgg/t3code) server listens on phone loopback. Use **Connect** for direct pairing or experimental T3 Connect linking.
- Tap a harness on **Host** to install it, sign in, sign out or uninstall it. [Codex](https://github.com/openai/codex) uses device sign-in. [Claude Code](https://claude.com/product/claude-code) and [Antigravity](https://antigravity.google/) sign in through the local T3 server. See [harness setup](docs/android-host.md#harnesses).

The phone hosts the workspace and runs commands without a PC or virtual machine. Using hosted models still requires an internet connection.

The [Android source map](docs/android-host.md#android-source-map) shows where each part lives and follows a server start from the UI into Ubuntu.

## First milestone for the standalone app

Verify both workflows on an ARM64 Android phone.

1. Ask Codex through T3 Code to read and update a test file in Downloads. Verify the change in Android's file manager.
2. Clone a repository, ask Codex to make a change through T3 Code, run the tests, then inspect and commit the diff.
