<h1 align="center">
  <img src="android/src/main/svg/ic_shellcase.svg" alt="" width="80"><br>
  Shellcase
</h1>

<p align="center">
  <strong>Host T3 Code on your Android phone.</strong>
</p>

<p align="center">
  <a href="#get-started">Get started</a> ·
  <a href="#build-from-source">Build</a> ·
  <a href="docs/android-host.md">Android guide</a> ·
  <a href="CHANGELOG.md">Changelog</a>
</p>

Shellcase uses [Cortex](https://github.com/ssfuisu/cortex) to run a [T3 Code](https://github.com/pingdotgg/t3code) server in Ubuntu. Connect from your phone or desktop and ask **Codex**, **Claude Code** or **Antigravity** to edit files, install packages and run tests on the phone. Hosted models need internet access.

<p align="center">
  <a href="docs/screenshots/host.png"><img src="docs/screenshots/host.png" width="31%" alt="Host with T3 running and all three coding agents installed"></a>
  <a href="docs/screenshots/connect.png"><img src="docs/screenshots/connect.png" width="31%" alt="Connect with direct pairing and T3 Connect controls"></a>
  <a href="docs/screenshots/tools.png"><img src="docs/screenshots/tools.png" width="31%" alt="Tools with the Bash command lab, shared storage and agent notes"></a>
</p>

## Get started

**ARM64 · Android 10+ · No root required**

[Build the prototype](#build-from-source) for the interface shown above. The [v0.1.0 test APK](docs/releases.md#identifying-and-installing-builds) supports Codex only.

1. On **Host**, set up Ubuntu, then install T3 and a coding agent.
2. For desktop access, choose **Connect → Link account** before starting T3. [T3 Connect](docs/android-host.md#connecting) is experimental.
3. Start T3 on **Host**. When **Online** appears, tap the agent to [sign in](docs/android-host.md#harnesses).
4. For a T3 client on the same phone, choose **Connect → Create token**. Enter the address and one-time token in the client.

Run `pwd && uname -m` in **Tools → Run command** to check your workspace and CPU architecture. Access to [shared files](docs/android-host.md#optional-access) is optional.

## Build from source

Use JDK 17, Android SDK 35, CMake 3.22.1 and NDK 30.0.16248370. Set `ANDROID_HOME` to your SDK directory.

```sh
git clone --recurse-submodules https://github.com/vordhosbnbg/shellcase.git
cd shellcase
./gradlew :android:assembleDebug
adb install -r android/build/outputs/apk/debug/android-debug.apk
```

[Source map](docs/android-host.md#android-source-map) · [Device tests](docs/android-host.md#what-has-been-tested) · [Release guide](docs/releases.md)
