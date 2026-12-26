# Changelog

## Unreleased

## 0.5.1 - 2026-12-26

- Updated Cortex to 1.40.1 for better hard link handling, package installation and headless browser support. A local compatibility fix keeps Bash working in Antigravity 1.6.0.

## 0.5.0 - 2026-12-22

- Shellcase checks a healthy T3 server every 30 seconds in the background to reduce CPU use. Opening Shellcase or detecting a connection failure prompts an immediate check. Startup and recovery still use fast checks.
- Codex provider checks can now refresh the model catalog while direct tools and hosted search are enabled. New Codex sessions use the latest cached models.
- New T3 installations default to **Phone**, which checks providers every 15 minutes and turns off automatic Git fetches. Upgrades keep your current profile. Stop T3 and open **Tools → Background activity** to switch profiles.

## 0.4.0 - 2026-12-22

- Added **On demand** sharing. The Access tab shows which grants are ready and which are in use. The microphone, GPS and cellular listener now stop between requests.
- Added `shellcase-access request FEATURE` to ask for approval on the phone. For supported features, allow one data command or 15 minutes. Microphone requests default to levels only.
- Moved device sharing to **Access**. See active grants from any tab, stop them individually or together and check sharing with `shellcase-access status`. Open the dashboard with `shellcase-open access`. **Tools** now includes a shortcut to Ubuntu diagnostics.
- Added **Access → Microphone** and `shellcase-mic` for local preview, levels-only monitoring, WAV recording and live PCM streams. Choose an input and auto-stop timer, then share while open or on demand.
- Added **Access → Camera** and `shellcase-camera` for lens discovery, local preview, JPEG and DNG photos, and manual capture settings. Share one camera while open or enable on-demand sharing on the phone.
- Added `shellcase-open` to navigate to a Shellcase screen or request it through a notification. Opening a screen never grants access.
- Added **Access → Sensors** and `shellcase-sensors` for live previews and multi-sensor recording in JSON, NDJSON or CSV. Choose while-open or on-demand sharing, with separate opt-ins for steps and experimental vendor sensors.
- Added **Access → GPS** and `shellcase-gps` for fresh fixes, satellite status, NMEA and supported GNSS streams. Share while the GPS screen is open or enable on-demand sharing with a separate stop notification. Sharing starts off.
- Added **Access → NFC** and `shellcase-nfc` to identify tags, read NDEF records and monitor taps. Writing a text or URL record and sending protocol commands require confirmation for the specific tap. Closing the screen stops the reader.
- Added **Access → Cellular** and `shellcase-cell` for carrier, signal and cell monitoring. Share nearby cell and SIM details separately. Confirm DNS and HTTPS tests on the phone to compare Wi-Fi and mobile data.
- Added **Access → Wi-Fi** and `shellcase-wifi` for link monitoring, network scans and channel summaries. Network details are optional. Requests to choose a network or manage a local hotspot require confirmation on the phone.
- Added **Access → Bluetooth** and `shellcase-bt`. One opt-in enables discovery, Classic serial streams and BLE GATT services, reads and notifications for all paired and discovered devices. Access starts off.
- Share individual USB peripherals with Ubuntu in **Access → USB devices**. Use `shellcase-usb` to list devices, read descriptors, stream serial data or pass an approved USB handle to a compatible program.
- Switched to upstream Cortex 1.30.11. Antigravity 1.6.0 keeps Bash support, and existing Ubuntu installations update in place.
- Tap **Ubuntu** on **Host** to see the installed distribution, storage usage, network settings and Android directory access. Run diagnostics for Bash, package tools, workspace permissions and DNS even when T3 is stopped.

## 0.3.0 - 2026-12-20

- Manage T3 Connect from a single status card. Link or disconnect while T3 is running, confirm any required restart and see how to free a host slot when the account reaches its limit.
- Choose **This device**, a private Wi-Fi address or a VPN address for direct T3 pairing. Stop sharing from Shellcase or its notification without restarting T3. Sharing turns off when the selected network or address disappears.
- Fixed Bash launches in Antigravity 1.6.0 with a patched Cortex 1.30.8 runtime. Existing Ubuntu installations pick up the new hook without reinstalling.
- T3 now uses the phone's hostname or Android device name by default. Names you set in T3 still take priority.

## 0.2.0 - 2026-12-18

- Download the signed ARM64 APK and its SHA-256 checksum from GitHub Releases. GitHub Actions also provides separate test builds that may need a clean install to update.
- Sign out of Codex, Claude Code or Antigravity from **Host**. You can also uninstall each harness separately and keep your projects, settings and saved sign-ins.
- The Online indicator now glows soft green when the T3 server is ready.
- The new red-on-black Cutaway icon adapts to the Android launcher’s icon shape and themed colors.
- Shellcase now uses the Android application ID `com.vordhosbn.shellcase`. Android installs this build alongside earlier versions. Keep the old app installed until you have copied any projects you need from its private workspace. Sign in again and grant permissions in the new app.
- Install Claude Code and Google Antigravity alongside Codex. Manage each harness from its icon on Host, including browser sign-in and account checks through the local T3 server.
- Switch between Host, Connect and Tools from a fixed bottom bar. The new AMOLED theme uses black backgrounds, red controls and vector illustrations.
- Tap the server address or workspace row to copy the full URL or resolved Android path. Commands, task results and agent notes now open in matching bottom sheets.

## 0.1.0 - 2026-12-18

Initial Android prototype for ARM64 phones.

- Set up a private Ubuntu environment with Cortex and run Bash commands in a persistent workspace.
- Install and start T3 Code, pair on the phone or connect remotely through T3 Connect.
- Install Codex, sign in with a device code and optionally add Android guidance to the agent instructions.
- Grant access to shared storage in Android settings. Keep the server running in the background with a foreground service.
- Identify development builds by Git revision on the Tools tab.
