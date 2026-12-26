<h1 align="center">
  <img src="android/src/main/svg/ic_shellcase.svg" alt="" width="80"><br>
  Shellcase
</h1>

<p align="center">
  <strong>Host T3 Code on your Android phone.</strong>
</p>

<p align="center">
  <a href="https://github.com/vordhosbnbg/shellcase/actions/workflows/release.yml?query=branch%3Amain+event%3Apush"><img alt="Android CI" src="https://github.com/vordhosbnbg/shellcase/actions/workflows/release.yml/badge.svg?branch=main&amp;event=push"></a>
</p>

<p align="center">
  <a href="https://github.com/vordhosbnbg/shellcase/releases/latest"><strong>Download</strong></a> ·
  <a href="#get-started">Get started</a> ·
  <a href="#build-from-source">Build</a> ·
  <a href="docs/android-host.md">Android guide</a> ·
  <a href="CHANGELOG.md">Changelog</a>
</p>

Shellcase uses [Cortex](https://github.com/ssfuisu/cortex) to run a [T3 Code](https://github.com/pingdotgg/t3code) server in Ubuntu. Connect from your phone or desktop and ask **Codex**, **Claude Code** or **Antigravity** to edit files, install packages and run tests on the phone. Hosted models need internet access.

<p align="center">
  <a href="docs/screenshots/host.png"><img src="docs/screenshots/host.png" width="24%" alt="Host shows T3 running with Codex, Claude Code and Antigravity installed"></a>
  <a href="docs/screenshots/connect.png"><img src="docs/screenshots/connect.png" width="24%" alt="Connect shows pairing options for this device, VPN and Wi-Fi, with T3 Connect online"></a>
  <a href="docs/screenshots/access.png"><img src="docs/screenshots/access.png" width="24%" alt="Access shows Wi-Fi ready and cellular in use, with individual and combined stop controls"></a>
  <a href="docs/screenshots/tools.png"><img src="docs/screenshots/tools.png" width="24%" alt="Tools shows the Bash command lab, diagnostics, agent notes and installed versions"></a>
</p>

## Get started

**ARM64 · Android 10+ · No root required**

Install the signed ARM64 APK from the [latest release](https://github.com/vordhosbnbg/shellcase/releases/latest). If you're switching from a [test or development build](docs/releases.md#identifying-and-installing-builds), copy your projects before removing the old app. Each installation has its own private storage.

1. On **Host**, set up Ubuntu, then install T3 and a coding agent.
2. For remote access, open **Connect → Link account** and approve this phone. [T3 Connect](docs/android-host.md#t3-connect) uses one managed host slot. Skip this step for direct pairing.
3. Start T3 on **Host**. When **Online** appears, tap the agent to [sign in](docs/android-host.md#harnesses).
4. For [direct pairing](docs/android-host.md#direct-pairing), open **Connect**. Keep **This device** for a client on the phone, or choose a trusted Wi-Fi or VPN address and confirm sharing. Tap **Create token** and enter the address and one-time token in T3. Direct connections use plain HTTP.

New installations use the **Phone** profile. T3 checks providers every 15 minutes and leaves Git fetches to you. To change profiles, stop T3 and open [**Tools → Background activity**](docs/android-host.md#background-activity).

Run `pwd && uname -m` in **Tools → Run command** to check your workspace and CPU architecture. **Tools** also includes Ubuntu diagnostics, agent notes and installed versions.

Open [**Access**](docs/android-host.md#optional-access) to review or stop sharing. Choose from shared files, [USB devices](docs/android-host.md#usb-devices), [Bluetooth](docs/android-host.md#bluetooth), [Wi-Fi](docs/android-host.md#wi-fi), [cellular diagnostics](docs/android-host.md#cellular), [NFC tags](docs/android-host.md#nfc), [GPS](docs/android-host.md#gps), [sensors](docs/android-host.md#sensors), [cameras](docs/android-host.md#camera) and [microphones](docs/android-host.md#microphone).

Choose **On demand** to let agents start a microphone, GPS, sensor or camera request even when locked. The Access tab distinguishes **Ready** from **In use**. Agents can check `shellcase-access status`, ask for phone approval with `shellcase-access request microphone`, or [request a screen](docs/android-host.md#screen-requests) with `shellcase-open`.

## Build from source

Use Linux with Git, Bash, GNU coreutils, GNU tar and `zstd`, plus JDK 17, Android SDK 35, CMake 3.22.1 and NDK 30.0.16248370. Set `ANDROID_HOME` to your SDK directory. Gradle builds the Ubuntu hook from the [pinned Cortex source and local Go compatibility patch](docs/android-host.md#integration-boundary) using the NDK's LLVM tools.

```sh
git clone --recurse-submodules https://github.com/vordhosbnbg/shellcase.git
cd shellcase
./gradlew :android:assembleDebug
adb install -r android/build/outputs/apk/debug/android-debug.apk
```

[Source map](docs/android-host.md#android-source-map) · [Device tests](docs/android-host.md#what-has-been-tested) · [Release guide](docs/releases.md)
