# Shellcase Android host

**Decision for Level 1** · Keep Shellcase as the app that owns the environment. Use the existing T3 clients for chat, reviews and project navigation. A phone can host the server without an open conversation, and a desktop can reconnect to the same environment. This gives us one place to fix Android process management and package installation without maintaining a second implementation of T3’s client.

## First use

**Upgrading from the original application ID?** Android treats the renamed app as a separate installation. Keep your old installation until you have transferred your projects. Stop its T3 server before starting the new one, since both use port 39853. Set up permissions, sign-ins and T3 pairing again in the new app.

1. [Build the debug APK](../README.md#build-from-source) and install it on an ARM64 Android device. The debug ID is `com.vordhosbn.shellcase.debug`. It can coexist with stock Cortex. It starts with its own home, accounts, server identity and permission grants. Keep the existing setup until the new one has passed the same phone tests.
2. On **Host**, tap **Set up** in the Ubuntu panel, then install **T3**. The Ubuntu archive is bundled. T3 downloads about 183 MB.
3. With the server stopped, tap a [harness](#harnesses) on **Host** and install it. Repeat for any others you want. The check mark means installed. It does not indicate account status.
4. Tap the red play icon on **Host** and wait for **Online**. The square icon stops the server. On Android 13 and later, allow notifications to get a persistent stop control in the notification shade.
5. Tap the installed harness to sign in or check its account. Choose a [connection method](#connecting) to use the phone from a T3 client. Pick the provider and approval policy in T3.
6. In **Tools**, tap **Run command** and run the sample. Tap the workspace path in **Tools** or the **Workspace** row on **Host** to copy the full Android path for a T3 project. The display shortens the path with `~`. Each command starts a new Bash process. Files persist across commands. Shell variables and the current directory do not.

### Background activity

New T3 installations start with **Phone**. T3 shows it as a custom profile based on Balanced. Provider checks run every 15 minutes when needed. Automatic Git fetches are off. Fetch manually for remote changes and use **Refresh providers** for immediate model updates. Local branch checks still run.

Upgrades keep your current profile. To switch, stop T3 on **Host**, open **Tools → Background activity**, choose **Use Phone profile** or **Use Balanced profile**, then start T3. If you switched to Phone from a different profile, **Restore previous profile** brings that choice back. Shellcase saves only the previous background activity setting. Changes to other T3 settings are kept. Changing the profile in T3 takes precedence.

### Ubuntu status

After setup, tap **Host → Ubuntu**. **Ready** means Shellcase started Bash and read the installed environment. T3 can be stopped. The page shows the Ubuntu release, Cortex version, architecture, Android's Linux kernel and Bash version.

- **Storage** counts file sizes inside the private Ubuntu installation. Installed tools include T3, the harnesses and their shared Node runtime. Home and data includes settings, caches and other home files outside the workspace and tool directories. The scan skips symbolic links and runs in the background. Reopening the page reuses the result for five minutes. Tap the refresh icon to measure again.
- **Networking** shows Android interfaces and IP addresses alongside Ubuntu's configured DNS servers. **Android paths** checks directory access from Ubuntu. Android can still restrict individual files. Manage shared file access on **Access**.
- **Run diagnostics** checks Bash, APT, the dpkg database and workspace permissions, then asks Ubuntu to resolve `ports.ubuntu.com`. It does not update packages, create test files or replace your last command result.

### Harnesses

| Harness | Download | Account |
| --- | --- | --- |
| Codex 0.178.0 | 162 MB plus any missing Ubuntu prerequisites | Tap **Sign in with device code**. Use **Check sign-in** afterward. |
| Claude Code 2.1.337 | 195 MB | Tap **Sign in with Claude** for a subscription. Choose other account types in [T3 provider settings](https://github.com/pingdotgg/t3code/blob/v0.1.16/docs/user/providers-claude.md). |
| Antigravity 1.6.0 | 119 MB | Tap **Sign in with Google**. Shellcase creates T3's default Antigravity provider if missing. The [T3 account for Antigravity](https://github.com/pingdotgg/t3code/blob/v0.1.16/docs/user/providers-antigravity.md) is separate from the terminal's `agy login`. |

Claude Code and Antigravity share one 57 MB Node.js download for the provider client. T3 also uses Node for Antigravity setup. Leave room for extraction. Each package is verified against a pinned SHA-256 digest and must pass a version check before installation. If the second download fails, a verified Node installation can be reused.

- **Claude Code and Antigravity** require the local T3 server to be online during sign-in. Tap **Open browser**, complete the provider's instructions and return to Shellcase. If prompted, paste the code into the protected field and tap the send icon. If you hid the task, tap the in-progress row to reopen it. The sign-in window lasts up to five minutes. **Check sign-in** refreshes the default provider through T3. Manage additional accounts and explicitly disabled providers in T3 settings.
- **Codex** uses the [login helper](../scripts/cortex-login.py) and can sign in with T3 stopped. After first sign-in, refresh providers in T3. Stop and start T3 after Codex writes its model cache to enable direct tools and hosted web search. Subsequent provider checks can refresh the catalog while T3 runs. New Codex app-server processes pick up those updates. The optional [Android guidance](agent-notes.md) applies only to Codex.
- The [Shellcase provider client](../android/src/main/assets/provider.mjs) uses a short-lived session on loopback. Account checks request read access. Sign-in and sign-out also request permission to manage providers. The app forwards the code to T3's provider flow with terminal echo off. It keeps passwords and authentication tokens out of command arguments. No T3 Connect account is required for local sign-in.
- The [launcher](../android/src/main/assets/shellcase) puts `codex`, `claude`, `agy` and `node` on the same PATH as T3. The Claude configuration directory is `~/.shellcase/claude-home`. T3 manages the Antigravity ACP profile. Shellcase leaves other T3 instances and provider settings alone.

**Antigravity** · Shellcase includes a [compatibility fix](#integration-boundary) for Bash launches in Antigravity 1.6.0 on Cortex 1.40.1. The CLI's Linux terminal sandbox remains unavailable. Review commands before approving them.

#### Sign out or uninstall

Tap the installed harness on **Host**. Both actions ask for confirmation. **Sign out first** if you want to remove both the login and the CLI.

- **Sign out** keeps the CLI installed. Stop T3 for Codex to clear the private CLI login. For Claude Code and Antigravity, keep T3 online so it can stop sessions using the login and sign out the default provider. Antigravity's separate terminal login stays unchanged.
- **Uninstall** requires T3 to be stopped. It removes only the selected CLI. Projects, settings, saved sign-ins, T3 and shared dependencies such as Node.js stay on the phone. Reinstalling can reuse a saved login.

Neither action disconnects T3 Connect or revokes paired clients.

### Connecting

T3 clients see the phone's hostname by default. When Android reports `localhost`, Shellcase uses the [Android device name](https://developer.android.com/reference/android/provider/Settings.Global#DEVICE_NAME), then the model, then `Shellcase`. Restart the server after changing the phone's name. A custom name set in T3 takes priority. To restore the phone default, run `t3 environment name --reset` in **Tools → Run command**. Renaming leaves the environment ID and pairings intact.

- **[Direct pairing](#direct-pairing)** works on the phone or over a trusted Wi-Fi network or VPN. It does not need a T3 Connect account or tunnel slot.
- **[T3 Connect](#t3-connect)** uses a managed tunnel to reach the phone from other networks. You can link or disconnect while the server runs.
- **Codex sign-in** only authenticates the model provider. A client with a valid pairing can operate the environment independently of that login. Review and revoke clients in T3.

#### Direct pairing

1. Start T3 and open **Connect**. **This device** is the default on every start. Its address, `http://127.0.0.1:39853`, works on the phone itself.
2. For another device, select the phone's Wi-Fi or VPN address and tap **Start sharing**. **Direct traffic uses plain HTTP.** Anyone who can monitor that traffic could read credentials, commands and files. Only use trusted networks. A VPN must carry and encrypt the traffic and allow connections to the phone.
3. Tap the checked row to copy the full address. Tap **Create token**, then enter the address and single-use token in the [T3 client's environment settings](https://github.com/pingdotgg/t3code/blob/v0.1.16/docs/user/remote-access.md#pair-over-a-lan-or-private-network). Keep the token private and clear the result when done. For an already paired environment, add the new address as a route.
4. Tap **Stop sharing** on **Host**, **Connect** or the notification to disconnect clients using the shared address. Local clients and T3 Connect keep working. Stopping sharing does not revoke clients or invalidate unredeemed tokens.

The token expires after five minutes. **Sharing stays on** until you stop it, switch addresses, lose the selected network or address, or stop T3. If the network returns, select it again. Shellcase forwards one selected address to the same loopback server and never listens on all addresses.

Shellcase lists private IPv4 addresses Android reports for Wi-Fi and VPN, including `100.64.0.0/10` on VPNs. It skips ambiguous addresses shared by multiple networks. If the VPN routes your local subnet through its tunnel, try the VPN address even when both devices are on the same LAN. Also check Wi-Fi client isolation and VPN access rules for TCP port 39853. The [mutual TLS bridge](desktop.md) is only for the earlier standalone Cortex setup.

#### T3 Connect

1. On **Connect**, tap **Link account**. If prompted, install the relay, then open the browser and approve the matching code. You can cancel without interrupting the server.
2. Tap **Start T3** or confirm **Restart T3** when ready. A restart interrupts active sessions and turns off direct sharing. Approval authorizes the account. The server still needs to register the phone and bring up the tunnel.
3. Wait for **Connected**. The card checks status when you open Connect and after account changes. It checks frequently during startup, then once a minute while the page is open for a registered host, even if the tunnel is temporarily unreachable. The refresh icon checks again, and the info icon opens private diagnostics. **Stop checking** pauses the checks without disabling the tunnel.
4. To remove T3 Connect access, confirm **Disconnect account**. Shellcase asks the running server to stop its tunnel and signs this phone out. Local sessions and direct pairing stay available. If T3 cannot stop the connector or confirm removal of the remote host, follow the action shown on the card.

### Troubleshooting T3 Connect

**Online** in the header means the local server responds. **Connected** on the card means T3 can reach the public tunnel address. Multiple QUIC connections can serve a single host slot.

- **Tunnel limit reached** means the relay rejected registration. Open the account menu in T3 Code, select **T3 Connect** and **Deregister** an unused host. This disconnects its remote route. Return to Shellcase and tap **Retry connection**. Each installation hosting a tunnel needs one [host slot](https://github.com/pingdotgg/t3code/blob/v0.1.16/docs/user/remote-access.md#more-machines-with-t3-chat). The host CLI does not report account-wide usage. Shellcase shows the maximum when the relay supplies it.
- **Connecting** can mean registration or tunnel startup is still in progress. A pending link alone does not establish that the account is full. For a stalled connection, refresh or follow the retry instructions on the card.
- **Address does not resolve** can be a cached negative DNS answer, even when the tunnel is registered. Check whether a client on another network can reach the same environment. On the test network, the negative response persisted through a router reboot. Waiting for its DNS TTL to expire avoids changing system settings or reconnecting the account.
- The host refreshes Ubuntu's resolver configuration before launching commands and watches [Android's default network](https://developer.android.com/develop/connectivity/network-ops/reading-network-state) while the service runs. It uses Cortex's resolver selection and atomic file replacement. Shellcase does not change Android's system DNS. After a network handoff, let the tunnel reconnect and run a fresh check.

### Optional access

Use **Access** to see what the Ubuntu environment and every connected agent can use. A blue dot means **Ready**. A grant is available and the feature is idle. Green means **In use**. At least one operation, preview or reader is active. The count is per feature, even if several USB devices are shared. Gray means off. Amber flags a missing permission, an unavailable feature or a request that needs attention. A blue key marks persistent shared storage access.

Tap a feature to review its settings and enable it. Tap the stop icon beside an active feature to end that grant. With multiple features active, **Stop all sharing** ends them together. This includes Shellcase’s local hotspot if one is running. It leaves the T3 server, pairing routes and Android permissions alone. Unplug USB devices to close raw handles already issued to programs.

```sh
shellcase-access status
shellcase-open access
```

`status` returns `active_count`, `ready_count`, `in_use_count` and `features` keyed by screen name. Each feature reports availability, permission, scope, mode, state and pending confirmations. `active` counts both `ready` and `in_use`. The wire mode `background` corresponds to **On demand**. Local-only previews and persistent file access are separate. A raw USB handle can outlive a grant and Shellcase cannot track its use after export.

#### Requesting access from Ubuntu

```sh
shellcase-access request microphone
# Wait for the user to approve, then check the scope.
shellcase-access status
shellcase-mic levels --duration 3 --json
```

A request sends a notification. Tap and unlock to review within two minutes. Only one request can be pending. **Decline** leaves the feature off. A request cannot renew a grant or change its scope.

For microphone, camera, GPS, sensors, Wi-Fi and cellular, the phone offers **Allow once** or **15 minutes** when the necessary permissions are available. **Allow once** covers the first data command, including a stream. Both expire after 15 minutes. A temporary grant reports `limit` as `once` or `timed`. **Any Ubuntu process or connected agent can use it.** A radio's own status includes live data and consumes a one-command grant. Use `shellcase-access status` for a check without consuming it.

Quick approval uses the built-in mic with levels only unless you explicitly add audio, the rear camera for stills, precise GPS including GNSS, standard sensors without steps or vendor sensors, or basic network monitoring. Review settings on the phone for custom scopes, missing Android permissions, shared files, USB, Bluetooth and NFC. Opening settings never starts sharing.

**Access → Shared files → Manage Android access** opens the system's [All files access](https://developer.android.com/training/data-storage/manage-all-files) settings for Shellcase on Android 11+. This grant covers shared storage. Other apps' private directories remain protected. It is independent of T3's per-thread approvals. Keep the grant off for private projects. Review the store restrictions before considering Play distribution.

All guest programs run under the [same Android app identity](https://github.com/ssfuisu/cortex/blob/v1.40.1/SECURITY.md). Commands can read account state in the app's home. A workspace directory is no sandbox. Ubuntu sudo does not grant Android root. The prototype omits the Cortex Android API server. Add any future capabilities, such as clipboard access, individually with an Android-side permission check and a revocation path.

**Tools → Agent notes** previews the bundled [section](agent-notes.md). Adding it affects only `$CODEX_HOME/AGENTS.md` in this installation. The app preserves existing instructions and offers to remove an unchanged section. It refuses to modify a changed block, a symlink or a home with a nonempty [higher-priority override](https://learn.chatgpt.com/docs/agent-configuration/agents-md). Start a new Codex session after changing the file.

### USB devices

Connect a peripheral to a phone that supports USB host mode, using an OTG adapter or powered hub if needed. Open **Access → USB devices**, check the device name and vendor/product IDs, tap **Share device** and approve [Android's USB prompt](https://developer.android.com/develop/connectivity/usb/host) if it appears. Sharing is off by default, even if Android already granted access.

**Sharing lets every Ubuntu process and connected agent read and write to that device.** Stop sharing to close serial sessions and prevent new opens through the bridge. A raw file descriptor already passed to a program stays usable until its holders close it or you unplug the device. Unplugging or restarting the app process clears Shellcase's sharing choices. Restarting T3 alone keeps them.

In **Run command** or a T3 session, run `shellcase-usb list`. Use the current attachment ID from the first column in place of `1`. The ID can change after reconnection.

| Command | Result |
| --- | --- |
| `shellcase-usb probe 1` | Read the USB device descriptor without claiming an interface. |
| `shellcase-usb serial 1 --baud 9600 --port 0` | Stream binary data between stdin/stdout and a [supported serial adapter](https://github.com/mik3y/usb-serial-for-android). Defaults to 115200 baud, 8N1 and port 0. Only one serial session per device can run at once. |
| `shellcase-usb exec 1 -- my-program arg` | Start a program with an open device. The environment variable `SHELLCASE_USB_FD` contains the inherited file descriptor number. |

Use pipes for binary serial data. The command exits after one second of inactivity following stdin EOF. Opening a serial port can reset some boards. A port count of zero means Shellcase found no supported serial driver.

For libusb, disable device discovery before initialization and use [`libusb_wrap_sys_device`](https://libusb.sourceforge.io/api-1.0/group__libusb__dev.html) with the inherited descriptor. Keep it open until after `libusb_close`. To try the [read-only example](examples/usb-descriptor.c), copy the file to Ubuntu, install `gcc` and `libusb-1.0-0-dev`, then run

```sh
cc usb-descriptor.c -o usb-descriptor -lusb-1.0
shellcase-usb exec 1 -- ./usb-descriptor
```

The bridge does not change `/dev/bus/usb`, create a tty, mount camera storage or enable automatic discovery in `lsusb`. Avoid claiming interfaces that Android is using, especially mounted storage.

### Bluetooth

Open **Access → Bluetooth → Enable access**. Accept [Android’s Nearby devices prompt](https://developer.android.com/develop/connectivity/bluetooth/bt-permissions) if asked. **All Ubuntu processes and connected agents can use every paired and discovered device** through the bridge until you turn access off. This includes sending serial data and configuring BLE notifications. Android still handles pairing and authentication.

Enabling access lists paired devices. Discovery runs only when you tap **Scan nearby** or run `shellcase-bt scan`. Android runs Classic discovery and a simultaneous BLE scan on supported phones. On Android 10 and 11, tap **Scan nearby** to grant the location permission needed for discovery. On newer systems Shellcase declares that scans are never used to derive location, which can filter some beacons.

Tap a device’s copy icon for an Ubuntu command, or use the current numeric ID in place of `1`. A new scan replaces previous unpaired results. Bluetooth names are supplied by nearby devices and can be misleading. Shellcase keeps Bluetooth addresses out of the command output.

| Ubuntu command | Result |
| --- | --- |
| `shellcase-bt status` | Check app access, radio state, scan availability, paired count and active sessions. |
| `shellcase-bt paired` | List paired devices with their numeric IDs, types and current state (`idle` or `busy`). |
| `shellcase-bt scan` | Run one discovery round. Keep Bluetooth settings closed and wait for discovery to finish before connecting. |
| `shellcase-bt serial 1` | Exchange binary stdin/stdout over secure RFCOMM. Pair in Android first. Defaults to the Serial Port Profile. Append a service UUID for a custom service. |
| `shellcase-bt services 1` | Discover BLE services, characteristics and supported read or notification operations. |
| `shellcase-bt read 1 180f/2a19` | Read the Battery Level characteristic if present. Returns hexadecimal bytes. |
| `shellcase-bt subscribe 1 2a19` | Print one hexadecimal value per notification or indication until interrupted or disconnected. |

Use 4-digit, 8-digit or full UUIDs. A unique characteristic can omit its service prefix. BLE commands open a fresh GATT session. Only one session per device can run at a time. Stop a subscription before reading another characteristic. Serial waits for one second of inactivity after stdin closes.

**Turn off access** cancels discovery, closes all Bluetooth sessions and clears the device list. This leaves Android’s Bluetooth setting, permissions and pairings intact. Access starts off each time the Shellcase app process starts. Restarting T3 alone keeps the current setting. The bridge does not expose raw HCI, general GATT writes or a Linux BlueZ daemon.

### Wi-Fi

Open **Access → Wi-Fi → Enable access** to share link information with **all Ubuntu processes and agents**. Access starts off each time the app process starts. The command returns JSON, with one line per sample during monitoring.

| Ubuntu command | What it does |
| --- | --- |
| `shellcase-wifi capabilities` | Report Android Wi-Fi features, including supported bands and simultaneous client and hotspot operation where available. Works with access off. |
| `shellcase-wifi status` | Check access. When enabled, report the Wi-Fi interface, addresses, gateways, DNS, signal, frequency, channel and link speeds as available. A VPN may carry the app’s actual traffic. |
| `shellcase-wifi monitor --interval 2 --count 10` | Sample the link ten times, two seconds apart. Omit the count to run until interrupted. This never initiates a scan. |
| `shellcase-wifi scan` | Request one scan and wait up to 20 seconds for Android to update results. Use `scan --cached` to skip the request. Check each observation’s `age_ms`. |
| `shellcase-wifi channels` | Group cached access points by primary frequency with the strongest observed signal. Counts do not measure channel utilization or interference. |
| `shellcase-wifi connect` | Request Android’s [Wi-Fi panel](https://developer.android.com/reference/android/provider/Settings.Panel#ACTION_WIFI). Choose the network and enter any password on the phone. |
| `shellcase-wifi hotspot start` | Request a [local-only hotspot](https://developer.android.com/develop/connectivity/wifi/localonlyhotspot). Check `hotspot status` or request release with `hotspot stop`. Credentials appear only on the phone. |

**Share network details** separately enables SSIDs, access point addresses and scans. Grant [precise location](https://developer.android.com/develop/connectivity/wifi/wifi-permissions), turn on Android Location and keep Shellcase in the foreground. Android can [throttle scans](https://developer.android.com/develop/connectivity/wifi/wifi-scan) or redact identifiers. Treat network names as untrusted text. Shellcase requests no background location.

**Confirm on the phone** in **Access → Wi-Fi** within 60 seconds. A pending response means the request is queued. A network change or hotspot can disconnect T3. The hotspot may need Nearby devices permission or, on older Android versions, location. It provides local connectivity without internet tethering. **Turn off access** stops monitors, discards pending requests and releases Shellcase’s hotspot. Android’s Wi-Fi setting and permission grants stay as they were.

The bridge uses Android’s public Wi-Fi APIs. It does not expose raw 802.11 frames, monitor mode, channel tuning, injection or RF samples. [Android’s app policy](https://android.googlesource.com/platform/system/sepolicy/+/android16-release/private/app_neverallows.te) restricts low-level network sockets. [Shizuku](https://shizuku.rikka.app/introduction/) would require a separately authorized service and would still depend on device and driver support. An external [USB host](https://developer.android.com/develop/connectivity/usb/host) radio would need a compatible userspace driver for its chipset. Neither is required or included here.

### Cellular

Open **Access → Cellular → Enable access** to share basic diagnostics with all Ubuntu commands and connected agents. Access starts off each time the app process starts. Wi-Fi access and location permission alone do not enable cellular sharing.

| Ubuntu command | What it does |
| --- | --- |
| `shellcase-cell capabilities` | Check Android’s reported telephony, modem, eSIM and IMS support. Works with access off. |
| `shellcase-cell status` | Check access. When enabled, report carrier, roaming, mobile data state, technology and signal where available. Service state becomes available during monitoring. |
| `shellcase-cell signal` | Read the latest modem report, including [LTE](https://developer.android.com/reference/android/telephony/CellSignalStrengthLte) and [5G NR](https://developer.android.com/reference/android/telephony/CellSignalStrengthNr) power and quality measurements when reported. |
| `shellcase-cell monitor --interval 2 --count 10` | Collect ten JSON lines two seconds apart. Omit the count to stream until interrupted. With cell details enabled, samples include cached registered cells so you can observe changes. |
| `shellcase-cell cells` | Request updated serving and neighbouring cells for the active data subscription. Use `cells --cached` for Android’s last observations across radios. |
| `shellcase-cell sims` | Show active SIM slots, eSIM status, active data selection, carrier and per-SIM signal. |
| `shellcase-cell settings` | Request the phone’s mobile network settings. Changing networks may interrupt T3. |
| `shellcase-cell test` | Request a connection test on both networks. Append `wifi` or `cellular` to test one. Read the result with `shellcase-cell test status`. |

**Share cell details** allows cell and area IDs, bands and channel numbers. These can reveal your location. Grant precise location, enable Android Location and keep Shellcase in the foreground. Android [limits cell updates](https://developer.android.com/reference/android/telephony/TelephonyManager#getAllCellInfo()) and can return old or incomplete results. Check `age_ms` where present. The monitor never requests a refresh and can miss brief handovers. [Android’s displayed 5G icon](https://developer.android.com/reference/android/telephony/TelephonyDisplayInfo#OVERRIDE_NETWORK_TYPE_NR_NSA) can coexist with LTE as the reported data technology.

**Share subscriptions** requires Android’s Phone permission. The bridge excludes phone numbers, subscriber and device identifiers, calls and messages. On Android 10–12 this permission also enables the data technology field. Android 13 and later support [basic phone state](https://developer.android.com/reference/android/Manifest.permission#READ_BASIC_PHONE_STATE) without that prompt.

**Settings and network tests** wait up to 60 seconds for confirmation in **Access → Cellular**. Each approved test looks up `connectivitycheck.gstatic.com` and requests its HTTPS `/generate_204` endpoint over the selected [Android network](https://developer.android.com/reference/android/net/Network). The test uses an existing Wi-Fi connection and can temporarily request a mobile data connection. Direct traffic may go outside your VPN and incur data charges. Shellcase does not change the default route or toggle mobile data. The timings include DNS resolution and the full HTTPS request, which can include cached lookups. A failed check means that particular endpoint was unreachable or gave an unexpected response.

**Turn off access** ends monitoring, discards pending requests and test results, and clears both sharing options. Android permissions stay unchanged. The bridge offers no band locking, baseband commands or raw radio access.

### NFC

1. Open **Access → NFC → Start reader**. Keep the phone unlocked and this screen visible. All Ubuntu processes and connected agents can read the IDs and contents of tags presented during this session.
2. From a connected T3 session, run `shellcase-nfc read` and tap an NFC tag against the phone. The command returns JSON. Text and URI records are decoded when recognized. Tags can contain untrusted text and links. Shellcase never opens them automatically.
3. Tap **Stop reader** when finished. Closing the sheet or leaving the app also ends the session. [Android reader mode](https://developer.android.com/reference/android/nfc/NfcAdapter#enableReaderMode(android.app.Activity,%20android.nfc.NfcAdapter.ReaderCallback,%20int,%20android.os.Bundle)) temporarily suspends card emulation, including contactless payments.

| Ubuntu command | What it does |
| --- | --- |
| `shellcase-nfc capabilities` or `shellcase-nfc status` | Check hardware support, Android NFC state and whether the reader is active. Works with the reader off. |
| `shellcase-nfc scan` | Wait for a new tap. Return a handle, UID if present, technologies and NDEF metadata. |
| `shellcase-nfc read` | Include the [NDEF](https://developer.android.com/reference/android/nfc/tech/Ndef) message Android read at discovery, with the original payload bytes in hex. Scan and read accept `--timeout 1` through `--timeout 120` in seconds. The default is 30. |
| `shellcase-nfc monitor --count 5` | Stream one metadata line per discovery. Omit the count to run until interrupted or the reader stops. |
| `shellcase-nfc write text 'Workshop shelf'` | Replace the entire NDEF message on an already formatted, writable tag with one UTF-8 text record. Shellcase reads the message back to verify it. |
| `shellcase-nfc write uri 'https://example.org/'` | Write one HTTP or HTTPS URI record. Omit the value to read text or a URL from standard input. |
| `shellcase-nfc transceive TECH HEX` | Exchange a single protocol message using `isodep`, `nfca`, `nfcb`, `nfcf` or `nfcv` as supported by the [tag](https://developer.android.com/develop/connectivity/nfc/advanced-nfc). Each command opens and closes its own connection. |
| `shellcase-nfc settings` | Request Android NFC settings. Confirm on the phone within 60 seconds. |

**Writes and protocol commands** wait for the next tap by default. To use the last tag while it is still in place, append `--tag HANDLE` using the handle returned by a scan. Review the payload on the phone and confirm within 60 seconds of the request. Keep the tag still until the command finishes. A new discovery invalidates the previous handle, even for the same [UID](https://developer.android.com/reference/android/nfc/Tag#getId()). The payload limit is 4,096 bytes. The device or tag may impose a smaller limit.

Only send commands you understand to tags you control. Protocol commands can cause permanent changes. If a write is interrupted, read the tag again before retrying. Shellcase does not offer tag formatting, permanent locking or card emulation.

### GPS

Open **Access → GPS** and grant precise location if prompted. GPS sharing starts off, even when Shellcase already has permission for Wi-Fi or cellular diagnostics. Choose a mode on the phone.

- **While open** stops when you close the GPS screen, leave Shellcase or lock the phone. Run commands from a connected T3 session.
- **On demand** asks for confirmation and keeps sharing through a dedicated [Android location foreground service](https://developer.android.com/develop/background-work/services/fgs/service-types#location). Notifications must be enabled. Tap **Stop GPS** in the notification or on the GPS screen to end sharing independently of T3. Restarting the app process never restores sharing.

**All Ubuntu processes and connected agents can use the receiver while sharing.** The receiver starts with the first data command and stops after the last one. Fix and satellite summaries reset when the receiver stops. Shellcase keeps no track history. A command that prints positions, NMEA or raw measurements can still put sensitive data into terminal output and agent transcripts. Use `shellcase-gps status` for a check without coordinates. It reports the age of the last fix, time to first fix and signal counts as they become available. Multiple frequencies can count as separate signals.

| Ubuntu command | Result |
| --- | --- |
| `shellcase-gps capabilities` | Receiver hardware and [GNSS capabilities](https://developer.android.com/reference/android/location/GnssCapabilities) where reported. This and `status` also work with sharing off. |
| `shellcase-gps fix --timeout 90` | Wait for a fresh GPS position. Returns latitude, longitude, timestamp, age, mock flag and available accuracy, altitude, speed and bearing fields. |
| `shellcase-gps monitor --interval 5 --count 3` | Stream three new fixes at least five seconds apart. The minimum interval is 1 second and the maximum is 60. |
| `shellcase-gps satellites` | Next satellite report with constellation, satellite ID, signal strength, azimuth, elevation, frequency when available and use in the fix. |
| `shellcase-gps nmea --count 10` | Plain NMEA sentences with CRLF line endings. |
| `shellcase-gps raw --count 1` | Receiver clock and [GNSS measurements](https://developer.android.com/develop/sensors-and-location/sensors/gnss) including timing, pseudorange rate and valid accumulated delta range. |
| `shellcase-gps navigation --count 1` | Navigation messages with Android type and status, satellite and message IDs and Base64 data. |
| `shellcase-gps settings` | Request Android Location settings. Confirm on the phone within 60 seconds. This never starts sharing. |

Output is one JSON object per line except for NMEA. Data commands wait up to 60 seconds for the **first** sample. Set `--timeout` to 1–300 seconds. Streams run until interrupted or sharing ends unless you give a count of 1–3,600. Slow consumers can miss samples. A clear view of the sky helps. Some receivers never deliver certain streams even when Android accepts the request.

The bridge uses Android's [LocationManager](https://developer.android.com/reference/android/location/LocationManager). It provides no RF samples or direct receiver control. Shellcase does not start a network listener. A desktop [gpsd](https://gpsd.gitlab.io/gpsd/gpsd.html) test accepted synthetic NMEA from the client through a raw pseudo-terminal. Running gpsd inside the phone's Ubuntu environment remains unverified.

### Sensors

Open **Access → Sensors → Sensor inventory** to see what Android exposes on this phone. Select a sensor for its ID, units, hardware and reporting mode. When sharing is on, the detail view also previews live values. Use the ID from the inventory or `shellcase-sensors list` in Ubuntu.

Sharing starts off. **While open** stops when you close Sensors or leave the app. **On demand** asks for confirmation and keeps a separate foreground service with an ongoing notification. Tap **Stop sensors** in the notification or the app to close subscriptions without interrupting T3 or GPS. Shellcase only requests samples for an active command or expanded preview.

Every Ubuntu process and connected agent can read shared sensors. **Steps** requires Android's physical activity permission and exposes step counts and events for this session. **Vendor sensors** enables experimental access to manufacturer-specific readings. Their meaning can be undocumented and Android may block individual sensors. Both choices reset after use. Framework heart rate, heartbeat and off-body sensors are excluded.

| Ubuntu command | Result |
| --- | --- |
| `shellcase-sensors status` | Sharing mode, optional groups, sensor count and active subscriptions. |
| `shellcase-sensors list` | JSON array of sensors including IDs, groups, units, hardware limits and reporting modes. |
| `shellcase-sensors info pressure` | Metadata for one sensor. All three discovery commands work with sharing off. |
| `shellcase-sensors read pressure` | Wait for one event and return a JSON object. Add `--format csv` for one row with a header. |
| `shellcase-sensors monitor gyroscope --hz 500 --count 5000` | Stream one JSON object per line. Use `--format json` for a single array, closed on normal completion. |
| `shellcase-sensors monitor accelerometer-uncalibrated --duration 10` | Request motion data with bias estimates where available. |

Record several sensors together from a connected terminal or agent session with sharing enabled.

```sh
shellcase-sensors monitor accelerometer gyroscope magnetic-field \
    --hz 100 --duration 30 --format csv > experiment.csv
```

Each row represents one event. Group by `sensor` and align on [Android event timestamps](https://developer.android.com/reference/android/hardware/SensorEvent#timestamp) in nanoseconds since boot. Sensors need not report at the same instant. `values` in JSON and `v0` through `v15` in CSV follow Android's sensor-specific component order. For example, the first three accelerometer values are X, Y and Z in m/s². Unavailable values are null or blank. Accuracy is Android's numeric status when reported.

- Monitor up to eight IDs. `--count` counts all events combined. `--duration` limits elapsed seconds. The first limit reached ends the stream. Omit both to run until interrupted or sharing stops. `--timeout` controls the wait for the first event across the entire request, 1–300 seconds, default 30.
- `--hz` requests 1–1,000 Hz for continuous sensors, default 50. Hardware limits, [Android rate limits](https://developer.android.com/develop/sensors-and-location/sensors/sensors_overview#sensors-rate-limiting) and other listeners affect delivery. On-change and trigger sensors report on events. Screen-off collection can pause if the phone sleeps.
- `actual_hz` is the average callback rate for that sensor using event timestamps. `dropped` counts events that could not enter that subscriber's bounded queue. It cannot detect losses before Android delivers an event. Shellcase keeps no recording unless a command saves its output.

### Screen requests

Run `shellcase-open --list` to discover destinations. `shellcase-open camera` opens the camera controls and `shellcase-open sensors` opens sensor sharing. With no argument, the command selects **Host**. Opening a screen never grants Android permissions, enables a tool or takes a photo.

When the main Shellcase window has focus and the phone is unlocked, the result is `opened`. With another app or dialog in front, or on a locked phone, the result is `notified`. Tap the notification and unlock normally to continue. A notification expires after two minutes, works once and replaces any earlier request. The command cannot wake or unlock the phone, launch arbitrary intents or dismiss the lock screen. Android controls [background activity starts](https://developer.android.com/guide/components/activities/secure-bal) and whether notifications appear on the lock screen. Enable **Agent screen requests** in Android notification settings if needed.

### Camera

1. Open **Access → Camera**, grant Android camera permission and select a lens. **Preview only** lets you check the framing without enabling Ubuntu capture.
2. Stop the preview and choose **While open** or **On demand**. While open sharing ends when you leave this screen. On-demand sharing requires confirmation and an ongoing [camera service notification](https://developer.android.com/develop/background-work/services/fgs/service-types#camera). It allows photos even when the phone is locked. Stop it in the app or notification.
3. Use a connected Ubuntu session for capture. **All guest processes and connected agents** can take repeated still photos with the selected camera until stopped. They can override the default format, resolution and capture settings. A logical rear camera may switch physical lenses as you zoom. Selecting another camera requires a new grant on the phone.

```sh
shellcase-camera status
shellcase-camera list
shellcase-camera info rear
shellcase-camera capture rear --format jpeg > photo.jpg
shellcase-camera capture rear --format dng --iso 200 --exposure-ms 20 > photo.dng
```

Discovery returns JSON. Use the IDs and supported sizes listed on your device. Some details require camera permission. [Physical lens routing](https://developer.android.com/media/camera/camera2/multi-camera) and [DNG](https://developer.android.com/reference/android/hardware/camera2/DngCreator) support vary by device. A listed camera can reject a particular stream configuration.

| Capture option | Meaning |
| --- | --- |
| `--format jpeg` or `--format dng` | Choose compressed JPEG or a RAW negative. The phone sets the default. |
| `--size 1920x1080` | Request a listed width and height for this format. Switching formats without a size uses the largest listed size for the new format. |
| `--zoom 2` | Request a zoom ratio in the camera's advertised range. |
| `--iso 200 --exposure-ms 12.5` | Set both sensitivity and exposure time together. Omit both for automatic exposure. |
| `--focus 0` | Set focus distance in diopters, with zero at infinity. Omit for automatic focus. |
| `--wb daylight` | Choose a supported white balance mode from `info`. Defaults to automatic. |

Capture writes binary data to a pipe or redirected file. Check the command's exit status and discard partial output on failure. Redirection can truncate an existing file even if access is denied. Shellcase keeps no photo history and does not add GPS coordinates. A program receiving the image can save or transmit it. Video capture is unsupported.

### Microphone

1. Open **Access → Microphone** or request it with `shellcase-open microphone`. Grant Android microphone access. Choose the input, profile, sample rate and channels. **Preview only** shows a local waveform and meters without sharing audio or levels. Stop the preview to change settings.
2. Leave **Agent access** on **Levels only** for aggregate peak and RMS readings. Select **Audio and levels** to allow **all Ubuntu processes and connected agents** to record, stream, save or transmit sound. Shellcase itself keeps no recording history.
3. Choose **While open** to stop when leaving the screen. **On demand** requires confirmation and an ongoing [microphone notification](https://developer.android.com/develop/background-work/services/fgs/service-types#microphone). It continues while the phone is locked. Stop from the screen or notification. The microphone opens for a reader and closes after the last reader leaves. The timer starts at approval and includes idle time. It defaults to 15 minutes and can be set to **Until stopped**. Agents cannot extend it.

```sh
shellcase-mic list
shellcase-mic info
shellcase-mic status
shellcase-mic levels --interval 500 --duration 10 --json
shellcase-mic record --duration 10 > clip.wav
shellcase-mic stream --rate 48000 --channels 1 |
  ffmpeg -f s16le -ar 48000 -ac 1 -i - clip.flac
```

`record` writes a WAV file to stdout. `stream` writes headerless signed 16-bit little-endian PCM. Both use the phone's settings. Optional `--rate` and `--channels` reject mismatches before output. Redirect binary output to a file or pipe. A stopped session, input change or slow reader can interrupt a stream. Check the exit status and discard partial recordings. Up to four readers can subscribe together.

`--duration` takes 1–3600 whole seconds. It is required for `record` and optional for `stream` and `levels`. Levels use 100–5000 ms windows in 100 ms increments. `--json` emits one object per window with elapsed milliseconds and peak and RMS in dBFS, combining both channels. The floor is −96 dBFS. These readings do not measure calibrated sound pressure.

Android decides the [actual recording route](https://developer.android.com/reference/android/media/AudioRecord#getPreferredDevice()). A listed input or format can fail. Shellcase stops if the routed device differs from your selection. **Speech recognition** selects Android's speech capture profile without transcribing anything. **Unprocessed** appears only on phones that [advertise support](https://developer.android.com/reference/android/media/AudioManager#PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED). The bridge does not provide call audio or system playback.

## Integration boundary

- [Gradle](../android/build.gradle) compiles the runtime, PTY, document path helper and native libraries from the [upstream Cortex 1.40.1 submodule](https://github.com/ssfuisu/cortex/tree/v1.40.1). Keeping the original Java packages preserves JNI lookup. Upstream's terminal activity, updater and tab lifecycle stay outside the APK.
- The [matching Cortex release](https://github.com/ssfuisu/cortex/releases/tag/v1.40.1) supplies the Ubuntu bootstrap and package archives. Gradle checks the APK's pinned SHA-256 before extraction and includes Cortex's license. To build offline after Gradle dependencies are cached, retain `build/downloads/cortex-1.40.1.apk`. Update the gitlink, Cortex version, digest and regression tests together.
- The [hook build](../scripts/build-cortex-hook.sh) uses the NDK's LLVM tools with Ubuntu's headers and glibc from those archives. [Cortex's Go support](https://github.com/ssfuisu/cortex/blob/v1.40.1/app/src/main/cpp/hook/go_programs.c) places a syscall handler in unused space in the executable or appends a segment when there is too little space. This modifies the installed executable on disk. Cortex can undo its patch. No Shellcase-specific Bash launcher is needed.
- The build applies a [local patch](../scripts/patches/cortex-go-stack.patch) to a temporary copy of the hook source. Cortex 1.40.1 can append a segment only if the empty `PT_GNU_STACK` header comes after the last `PT_LOAD`. For an earlier stack header, Shellcase moves the intervening headers together, preserving load order, and records the original position for undo. Retest [the ELF layout cases](../tests/test_cortex_go.py) and a real Antigravity Bash command before dropping the patch on a future upgrade.
- Shellcase refreshes the Cortex hook before launching tools in an existing Ubuntu installation. Cortex can update the hook without changing its bootstrap version. The installer compares the contents and replaces a changed library atomically.

To move an existing checkout from the fork to upstream, run `git submodule sync --recursive` followed by `git submodule update --init --recursive`.

### Android source map

The harness marks use the original SVG paths from the [OpenAI Codex header](https://developers.openai.com/codex/), [Claude wordmark](https://claude.com/product/claude-code) and [Google Antigravity favicon](https://antigravity.google/favicon.svg). The Android version uses linear gradients in place of Google’s filtered layers.

The [SVG sources](../android/src/main/svg) define the launcher, notification, tab icons and panel illustrations. The Gradle task `compileVectors` converts them to Android vector drawables with the Android build tools. Edit the SVGs directly. The generated XML lives under `android/build/svg-res`.

The [Android host](../android/src/main/kotlin/com/vordhosbn/shellcase) is one Gradle app module. The package boundaries follow the work each part owns.

| Package | Responsibility |
| --- | --- |
| [runtime](../android/src/main/kotlin/com/vordhosbn/shellcase/runtime) | Boot Ubuntu, refresh DNS on network changes, open a terminal process and stage verified tool downloads. This is the only Shellcase package that imports Cortex. |
| [server](../android/src/main/kotlin/com/vordhosbn/shellcase/server) | Pin [T3 0.1.16](https://github.com/pingdotgg/t3code/releases/tag/v0.1.16), start and monitor the loopback server, manage optional forwarding to it, and define pairing and T3 Connect commands. |
| [harnesses](../android/src/main/kotlin/com/vordhosbn/shellcase/harnesses/Harness.kt) | Define harnesses, pinned downloads, the shared Node dependency and account actions. |
| [harnesses/codex](../android/src/main/kotlin/com/vordhosbn/shellcase/harnesses/codex) | Pin [Codex 0.178.0](https://www.npmjs.com/package/@openai/codex/v/0.178.0-linux-arm64), define sign-in commands, detect the model cache and manage the optional agent notes. |
| [workspace](../android/src/main/kotlin/com/vordhosbn/shellcase/workspace/Workspace.kt) | Locate projects and tool homes under `~/.shellcase`. Refresh the managed scripts without overwriting projects or credentials. |
| [tools](../android/src/main/kotlin/com/vordhosbn/shellcase/tools) | Inspect Ubuntu, measure storage, run diagnostics and manage Android permission requests. |
| [usb](../android/src/main/kotlin/com/vordhosbn/shellcase/usb) | Track Android attachment permissions, manage serial ports and send approved handles to the [Ubuntu client](../android/src/main/c/shellcase-usb.c) over a local socket restricted to the app UID. |
| [bluetooth](../android/src/main/kotlin/com/vordhosbn/shellcase/bluetooth) | Check Android permissions and app-wide Bluetooth access, run discovery and serve Classic serial and BLE requests from [shellcase-bt](../android/src/main/c/shellcase-bt.c). |
| [wifi](../android/src/main/kotlin/com/vordhosbn/shellcase/wifi) | Serve link samples and scans to [shellcase-wifi](../android/src/main/c/shellcase-wifi.c), queue phone confirmations and own the local hotspot reservation. |
| [cellular](../android/src/main/kotlin/com/vordhosbn/shellcase/cellular) | Report Android telephony measurements to [shellcase-cell](../android/src/main/c/shellcase-cell.c) and run phone-approved connectivity tests on individual networks. |
| [nfc](../android/src/main/kotlin/com/vordhosbn/shellcase/nfc) | Manage foreground tag discovery, NDEF records and per-tap approvals for [shellcase-nfc](../android/src/main/c/shellcase-nfc.c). |
| [gps](../android/src/main/kotlin/com/vordhosbn/shellcase/gps) | Manage GPS sharing, the location service and GNSS subscriptions for [shellcase-gps](../android/src/main/c/shellcase-gps.c). |
| [sensors](../android/src/main/kotlin/com/vordhosbn/shellcase/sensors) | Discover Android sensors and stream timestamped readings to [shellcase-sensors](../android/src/main/c/shellcase-sensors.c). |
| [camera](../android/src/main/kotlin/com/vordhosbn/shellcase/camera) | Manage lens selection, Camera2 preview, sharing and still capture for [shellcase-camera](../android/src/main/c/shellcase-camera.c). |
| [microphone](../android/src/main/kotlin/com/vordhosbn/shellcase/microphone) | Run AudioRecord, enforce the phone's sharing and timeout settings and deliver levels or audio to [shellcase-mic](../android/src/main/c/shellcase-mic.c). |
| [access](../android/src/main/kotlin/com/vordhosbn/shellcase/access) | Report grant and usage state for the Access tab and [shellcase-access](../android/src/main/c/shellcase-access.c). Review requests on the phone and enforce single-command and timed grants. |
| [navigation](../android/src/main/kotlin/com/vordhosbn/shellcase/navigation) | Route [shellcase-open](../android/src/main/c/shellcase-open.c) requests to the foreground UI or a single-use notification. |
| [ui](../android/src/main/kotlin/com/vordhosbn/shellcase/ui) | Render the Host, Connect, Access and Tools tabs, Ubuntu status and the task console. |

When you tap the play icon on **Host**, [MainActivity](../android/src/main/kotlin/com/vordhosbn/shellcase/MainActivity.kt) sends a job to [HostService](../android/src/main/kotlin/com/vordhosbn/shellcase/HostService.kt). The service starts a [foreground notification](https://developer.android.com/develop/background-work/services/fgs/launch) and runs [HostRunner](../android/src/main/kotlin/com/vordhosbn/shellcase/HostRunner.kt) on a worker thread. The runner prepares Ubuntu and opens a terminal with the command defined by the T3 integration. The [launcher](../android/src/main/assets/shellcase) sets the physical home and working directory. [host.sh](../android/src/main/assets/host.sh) starts T3 directly or through the [Codex compatibility helper](../scripts/cortex-runtime.py) when Codex is installed. The host manages `~/provider.mjs`, `~/shellcase`, `~/host.sh`, `~/cortex-login.py` and `~/cortex-runtime.py`. Put personal scripts elsewhere.

[HostSessions](../android/src/main/kotlin/com/vordhosbn/shellcase/HostSessions.kt) allows one server and one compatible task at a time. Both the UI and service check the same rules. Stop the server to install packages. Direct pairing and the account controls for Claude Code and Antigravity require an online server. The app discards the server's pairing banner and expires completed command output from memory after five minutes. T3 and the harnesses maintain their own private state and logs.

Shellcase reads [T3 CLI](https://github.com/pingdotgg/t3code/blob/v0.1.16/apps/server/src/cli/connect.ts) status as JSON in a separate, interruptible check. A new task takes priority and checks leave previous command results intact. Provisioning can fail after sign-in. Shellcase checks the current server run's recent private trace for the relay's [host limit error](https://github.com/pingdotgg/t3code/blob/v0.1.16/packages/contracts/src/relay.ts#L521). Trace lines, account identifiers and relay URLs stay out of the card.

Closing the activity leaves the service running. Shellcase checks a healthy local T3 server every five seconds while visible and every 30 seconds in the background. Returning to the app or detecting a failed connection prompts a check. Startup and recovery retry after 1.5 seconds. A silent hang can therefore take about 25 seconds longer to show up in the background. See the [idle CPU measurements and reproduction steps](idle-cpu.md).

A force-stop or reboot requires another explicit start. Reopening the app reads installed files and checks live session state. Clearing app storage or uninstalling erases the private workspace and credentials.

For a new harness, add a `Harness` entry and wire its jobs into the runner, guest scripts and UI. Test its archive layout, launcher and sign-in flow. The runtime can install another tool without knowing its package name or version.

## What has been tested

A clean Gradle build, JVM tests and Android lint ran on JDK 17. The installer tests cover removal and reinstallation with shared tools, account files and project symlinks. The optional CLI tests use disposable homes. They exercise T3 pairing and restart, Codex app-server environment rules and Codex logout with a test credential. A local T3 server signs out fixture CLIs for Claude Code and Antigravity.

An isolated Linux network test ran T3 behind Shellcase's Kotlin forwarder with simulated Wi-Fi and VPN addresses. Pairing and authenticated WebSocket requests succeeded on both addresses and loopback. T3 rejected token reuse and unauthenticated ticket requests. Switching or stopping sharing closed existing external connections while the original loopback session stayed connected.

```sh
./gradlew :android:assembleDebug :android:testDebugUnitTest :android:lintDebug
SHELLCASE_TEST_T3="$(command -v t3)" SHELLCASE_TEST_CODEX="$(command -v codex)" python3 -m unittest discover -s tests
```

### Cortex 1.40.1 on Android 16 · 26 December 2026

The S22 Ultra retained the T3 environment ID after an in-place update from Shellcase 0.5.0. Ubuntu 26.04.1 passed the Bash, package tools, workspace and DNS diagnostics. A test package built with `dpkg-deb` installed into a temporary dpkg root. Hard links shared writes across processes, Python restarted through `/proc/self/exe`, and a static ARM64 Go program saw the Ubuntu user ID 1000 and ID 0 under guest sudo. All three of those checks failed on Cortex 1.30.11.

Playwright 1.66.1 launched headless Firefox 162.0.1, clicked a button on an in-memory page and verified the result. The browser and its Ubuntu dependencies were unpacked into a temporary directory and removed afterward. Shellcase does not bundle them.

The [earlier Antigravity fix](https://github.com/ssfuisu/cortex/issues/118) used padding in the executable. The ARM64 handler grew from 11,200 to 19,456 bytes in Shellcase's builds, exceeding the available 14,208 bytes. With unmodified 1.40.1, Antigravity reported a completed tool call despite a Bash permission error and a missing output file. On the desktop, the patched hook's file editor upgraded an executable prepared by 1.30.11, handled a changed runner path and restored the exact original SHA-256 on undo.

With the local patch, T3 Connect established four QUIC connections and the linked desktop read the phone's settings. Codex 0.178.0 retained its login, listed nine models and ran a Bash copy through its app-server. Antigravity 1.6.0 ran a copy through an authenticated ACP session with one approval. Both output files matched their inputs byte for byte. On a temporary copy of Antigravity, undo restored the pinned executable's SHA-256 and reapplying reproduced the installed binary exactly.

The short CPU samples included different foreground activity. They do not establish an idle CPU improvement.

### On-demand access on Android 16 · 22 December 2026

On the S22 Ultra, `shellcase-access request cellular` delivered a notification and left data access off. A duplicate request was rejected. **Allow once** authorized one seven-sample monitor. A second command was denied during the monitor and again afterward. The Access tab changed from **Ready** to **In use** and back to off.

With Shellcase visible, Android showed a GPS listener during an Ubuntu monitor. Terminating the monitor removed the listener and returned the grant to **Ready**. Turning off sharing blocked further reads. The test discarded the monitor output on the phone.

A one-minute **Levels only** grant left the mic idle. Android reported two separate recording intervals while the phone was locked, each about three seconds. The mic closed in between and the service stopped at the timer. The original command report expired before unlock. A fresh Ubuntu check confirmed zero temporary grants and a denied levels request after expiry. T3 Connect remained reachable. This test covered a short lock, with audio sharing off.

### Access on Android 16 · 22 December 2026

On the S22 Ultra, `shellcase-open access` opened the dashboard with no active temporary grants. `shellcase-access status` reported all ten features. The badge appeared on Host, Connect and Tools while sharing. Stopping basic Wi-Fi access left cellular sharing active. After enabling Wi-Fi access again, **Stop all sharing** cleared both grants and the badge. The CLI tracked each transition and the persistent file permission remained unchanged. T3 Connect was reachable after the signed update.

The Sensors sheet opened from Access with sharing off. **Tools → Run diagnostics** passed the Bash, package manager, workspace and DNS checks.

### Microphone on Android 16 · 22 December 2026

The S22 Ultra offered two microphone inputs and two profiles. The Ubuntu command lab used the default built-in input at 48 kHz mono. `shellcase-open microphone` opened the controls without starting capture. Sharing off and preview denied audio and levels. Levels-only sharing produced ten readings in one second and rejected both recording and streaming.

While open and background sharing each delivered 48,000 frames in a one-second WAV and 48,000 frames in a separate raw stream. All four contained nonzero samples. Each mode rejected a mismatched stereo request. Leaving the screen interrupted an active stream. In the background test, Shellcase was off screen during capture and the one-minute timer ended sharing. After a meter accessibility update, a separate levels-only background run verified that **Stop microphone** ended recording and left T3 online.

The checks kept audio in memory on the phone and discarded it. They did not evaluate sound quality, stereo capture, alternate inputs or locked-screen operation.

### Camera and screen requests on Android 16 · 22 December 2026

The S22 Ultra retained T3 Connect after the signed update. `shellcase-open camera` opened Camera with access off. The Ubuntu command lab listed seven camera entries including logical and physical configurations. The rear camera listed 18 JPEG sizes and one DNG size.

Capture was denied with sharing off and during local preview. While open sharing allowed a default rear JPEG, a 640×480 JPEG requested with ISO 200, 20 ms exposure, infinity focus and daylight white balance, and a DNG. The same grant denied a front camera request. Background sharing delivered a rear JPEG with Shellcase off screen. Closing the visible screen and stopping the background service both blocked later captures. The test checked file signatures and lengths in memory on the phone. It did not assess image quality, confirm effective manual settings from metadata or test each physical lens.

With the phone locked, `shellcase-open sensors` returned `notified` and left the lock screen in place. Tapping the notification and unlocking opened Sensors with sharing off. Camera sharing stayed off and T3 stayed online.

### Sensors on Android 16 · 22 December 2026

The S22 Ultra exposed 45 sensor entries, including 25 device-private types. The signed update preserved T3 Connect. The inventory showed accelerometer details with sharing off and a live preview with a measured rate while sharing. With step sharing and experimental vendor access off, the Ubuntu command lab read pressure and collected ten uncalibrated accelerometer events as a JSON array in both sharing modes.

Each three-second CSV run requested 100 Hz from the accelerometer, gyroscope and magnetometer. Each sensor averaged 99.8 Hz between its first and last events. A separate 500 Hz gyroscope request averaged 491.5 Hz while open and 490.9 Hz with Shellcase off screen. No bridge queue drops were reported. These short tests discarded the readings on the phone.

Closing the sensor screen in **While open** mode and tapping **Stop sensors** after a **Background** run each terminated a live stream and blocked subsequent reads. T3 stayed online. Step and vendor readings, extended screen-off recording and delivery during deep sleep remain untested.

### GPS on Android 16 · 22 December 2026

The S22 Ultra retained its T3 Connect pairing after the signed update. With precise location already granted, Ubuntu could read capabilities and status. All six receiver commands were denied until sharing started. The first **While open** check saw one signal and timed out waiting for a fix. A repeat with better reception returned a fresh fix, two monitoring updates, NMEA, navigation messages and 12 raw measurement reports. Closing the GPS screen ended a running monitor and reopening the screen left sharing off.

**Background** sharing required confirmation. With Shellcase off screen, Android showed a separate GPS foreground service and the Ubuntu command lab received a fresh fix, two monitoring updates, satellite status, NMEA and navigation messages. The request for ten raw reports did not finish within the test window. **Stop GPS** in the app ended the stream, removed the GPS service and blocked all six data commands again. T3 stayed online. The test discarded coordinates and message contents on the phone.

### NFC on Android 16 · 22 December 2026

The S22 Ultra kept its T3 Connect pairing after the signed update. The Ubuntu command lab could read NFC capabilities and status with the reader off. Scanning, reading and monitoring were denied. A running Ubuntu monitor exited cleanly when the reader stopped. Android recorded reader mode stopping when the NFC sheet closed, when the app went into the background and when **Stop reader** was tapped. Returning to the app left the reader off.

Local tests cover command framing, text decoding, repeated taps, expired or declined approvals and cancellation during I/O. Reading, writing and protocol exchanges with a physical tag have not been tested.

### Cellular on Android 16 · 22 December 2026

The signed in-place update kept the S22 Ultra’s T3 Connect pairing. The Ubuntu command lab could read capabilities with access off. Signal, monitoring and settings requests were denied until basic access was enabled. Three samples one second apart returned service and network information. The modem reported LTE power, quality, RSSI and signal-to-noise fields. The test recorded field names only.

Cell identities, subscriptions and connection tests stayed off. The test did not exercise 5G readings, mobile data routing or settings changes.

### Wi-Fi on Android 16 · 22 December 2026

The S22 Ultra kept its T3 Connect pairing after the signed update. In the Ubuntu command lab, access initially blocked monitoring and change requests. With basic access enabled, three one-second samples included signal, channel, frequency and both link speeds. Status included addresses, gateways and DNS. Network identifiers stayed hidden, and the bridge denied cached scan and channel requests.

After precise location approval, one foreground scan returned fresh results. The test reported only access point and frequency counts. Network details and Wi-Fi bridge access were then turned off.

The phone showed separate confirmations for the network picker and local hotspot. Duplicate requests were blocked. Both confirmations were declined. No networks were switched and no hotspot was started.

### Bluetooth on Android 16 · 22 December 2026

The signed in-place update preserved the S22 Ultra's T3 Connect route. A Full access Codex session ran `shellcase-bt status` with access off. Paired listing and GATT service discovery were blocked. After Android approval, Codex could read the radio state and count paired devices. The USB client still reached the Android bridge.

Local tests exercise device selection, unpairing, cancellation, UUID lookup and the native clients over simulated sockets. A physical serial adapter and a BLE peripheral are still needed to verify RFCOMM data transfer and GATT reads and notifications end to end.

### Upstream Cortex 1.30.11 · 21 December 2026

An in-place update from the Cortex 1.30.8 fork on a Galaxy S22 Ultra running Android 16 preserved the T3 environment ID. T3 Connect reconnected. T3 confirmed the Antigravity login and listed two models. Codex retained its login. The installed hook matched the library built from the upstream submodule. Ubuntu's Bash, APT, workspace and DNS diagnostics passed.

To retest [Cortex #118](https://github.com/ssfuisu/cortex/issues/118), an authenticated Antigravity 1.6.0 ACP session used the phone's existing T3 provider profile and a temporary workspace. After one approval, `cp test.txt result.txt` exited with code 0. An independent check confirmed the copied bytes. Antigravity still reported that its terminal sandbox was unavailable.

On a disposable copy of the CLI, starting the parent Bash process with `CORTEX_NO_GOSYS=1` restored the original executable's SHA-256 digest. Launching the copy again with Go support enabled reproduced the installed executable byte for byte.

### Ubuntu status on Android 16

On 20 December 2026, a Galaxy S22 Ultra reported Ubuntu 26.04.1 LTS, Bash 5.3.9 and Cortex 1.30.8. The shell, package, workspace and DNS checks passed with T3 stopped and again while T3 and a workspace command were running. Diagnostics preserved the command result. Refreshing storage tracked a temporary 2 MB file from creation through removal.

Android denied directory listings for `/storage` and `/sys` even though Bash's permission tests passed. The dashboard now checks whether Ubuntu can list each directory and discards all names. A readable directory does not imply access to its contents.

### T3 Connect status on Android 16

On 20 December 2026, the signed update on a Galaxy S22 Ultra preserved the account and environment ID. The card recognized the linked account while the server was stopped. Starting T3 from the card brought up four QUIC connections. Canceling the disconnect confirmation and refreshing manually or automatically left both the server and tunnel running.

A desktop Node client fetched the same environment ID over the public tunnel. Python's default urllib request received HTTP 403. A read-only client on the phone fetched a WebSocket ticket over the tunnel and successfully called `server.getConfig`.

One startup took longer than the original 45-second window. A regression test covers a missing connector at 54 seconds and recovery after a longer delay. The live test kept the account linked. Automated tests cover the tunnel limit and incomplete disconnects.

### Direct pairing on Android 16

On 20 December 2026, an in-place update on the Galaxy S22 Ultra offered private Wi-Fi and OpenVPN addresses and excluded mobile data. The desktop reached the same environment over both networks. Canceling the Wi-Fi confirmation kept the port closed.

Both pairing links advertised the selected address, worked once and rejected reuse. The Wi-Fi test used wireless ADB for credentials and authenticated requests to the phone's Wi-Fi address. The VPN test opened an authenticated WebSocket directly from the desktop over OpenVPN. Selecting **This device** closed each shared WebSocket without interrupting an existing local session. Both temporary clients were revoked and denied new tickets.

With both networks active, only the selected address accepted connections in addition to loopback. The desktop could reach the Wi-Fi address with OpenVPN off. With OpenVPN routing the LAN subnet through its tunnel, the phone still accepted local requests to the Wi-Fi address but the desktop timed out.

Turning Wi-Fi off during sharing returned the phone to **This device**. Reconnecting with the same Wi-Fi address left sharing off. Stopping T3 during VPN sharing also closed the listener. Restarting T3 preserved the environment ID and returned to **This device**.

### Cortex 1.30.8

On 19 December 2026, an in-place test APK update from Cortex 1.30.6 on the SM-S908B running Android 16 preserved the workspace and the existing Antigravity 1.6.0 installation. The installed hook matched the new APK after the first command. The same static Go test program ran nested Bash before and after the APK moved, preserved a quoted argument and returned the expected exit status.

The updated app installed T3 0.1.16, Claude Code 2.1.337 and Codex 0.178.0. APT installed Python, venv and Git. A new virtual environment passed `pip check`. The T3 environment endpoint returned HTTP 200 on a separate local port, Codex app-server and Antigravity ACP initialized, and Claude Code passed its version check.

For two live ACP tests, a disposable workspace used the test APK's runner, hook and startup script with a copy of the Antigravity CLI and the phone's existing T3 provider profile. Without a launcher, both a plain copy command and a nested Bash command failed with `fork/exec …/bin/bash: permission denied` after approval. Antigravity marked the calls completed, but neither created the expected file. The [upstream fix](https://github.com/ssfuisu/cortex/issues/101) was tested with a small cgo program. The ARM64 Antigravity 1.6.0 executable has only GNU notes in its ELF program headers, so it misses [Cortex's Go build-ID check](https://github.com/ssfuisu/cortex/blob/v1.30.8/app/src/main/cpp/hook/static_programs.c#L223-L243).

A separate control build restored Shellcase's Antigravity launcher on Cortex 1.30.8. The same nested Bash command ran Python and copied a file. An independent check confirmed the contents and the reported SHA-256 digest. Antigravity logged `Terminal sandbox unavailable` in all three sessions. Each test approved its specific command once.

With the fork's Go fallback and no launcher, two further on-device ACP tests passed using `bash` and `/bin/bash`. Each ran Python, copied a file and returned its expected digest. The file contents were checked separately. These tests used a development cross-build of the hook. The NDK-built hook passed the ARM64 Go and hook tests under QEMU.

### Multiple harnesses · 18 December 2026

The SM-S908B running Android 16 installed Node.js 22.24.0, Antigravity 1.6.0 and Claude Code 2.1.337. The in-place update preserved the T3 environment ID, the T3 and Codex binaries and all 62 existing workspace files. Google sign-in survived an app update and server restart. A desktop WebSocket over T3 Connect reported Codex and Antigravity ready and authenticated. Some requests to the relay returned HTTP 530 with Cloudflare error 1033 after server restarts.

Claude Code 2.1.345 and 2.1.352 crashed during the version check with Cortex 1.30.6's default settings. The pinned 2.1.337 build reached the browser handoff through T3. Stopping and reopening the flow worked on the phone. The desktop tests exercise the callback with a disposable CLI and a real T3 server. A live Claude subscription and Claude model turns remain untested.

### Android package refactor · 18 December 2026

The JVM tests cover session conflicts, cancellation during launch, protection of package transactions, expiry of old results and preservation of user files. Installer tests use local fixtures for both archive layouts and check that failed verification, extraction or execution leaves no partial installation.

An Android 15 emulator ran the original and refactored builds with the same single-CPU setting described under [Emulator checks](#emulator-checks). An in-place upgrade preserved a file in the private workspace and the T3 environment ID. The updated app generated a direct pairing link, ran the sample Bash command, added and removed the optional agent notes, served requests in the background and stopped on request. With the old T3 binary set aside, a new installation produced a byte-identical executable and served the same environment ID.

The SM-S908B running Android 16 received the refactored APK in place. The installed APK matched the local build. The environment ID, Shellcase label, both CLI binaries, notification and shared storage grants, and checksums of all 62 existing workspace files survived the update. The command lab ran on ARM64 and created, edited, read and removed temporary files in the private workspace and Downloads.

The phone reported a reachable T3 Connect route with four tunnel connections. From the desktop, a read-only WebSocket session over T3 Connect reported Codex ready and authenticated with nine models. The public descriptor matched the phone's environment ID and returned HTTP 200 while the app was in the background. Two separate probes using Python's default `urllib.request` client received Cloudflare HTTP 403 (1010). Python's `http.client` and Node's HTTPS client succeeded. This upgrade check did not run a model turn. The earlier live trials below used the previous build.

### Physical phone · 18 December 2026

The standalone debug build ran on a Samsung SM-S908B with Android 16 and native ARM64. It installed alongside stock Cortex with shared storage access left off. No emulator CPU adjustments were used.

- The app set up Ubuntu, downloaded and installed T3 0.1.16 and Codex 0.178.0, and installed Git 2.53.0, Python 3.14.4 and venv. The command lab created a disposable virtual environment and pip installed websockets 17.0.
- The Codex app-server ran Bash, edited a disposable file and read it back. Passing a guest path under `/home` as its working directory caused a spawn error. The physical path under `$SC_DIR/workspace` worked. Use the full path copied from **Host → Workspace** when adding a T3 project.
- The main T3 server generated a direct pairing link. After device sign-in, a provider refresh reported an authenticated Codex account with nine models. Stop/start preserved the environment ID and authentication. The active launcher loaded the direct-tool catalog and the hosted-search flag.
- A temporary T3 instance used the installed launcher and the same Codex account with its own T3 data directory. In Auto mode, GPT-6.3 Astra reproduced a failing arithmetic test, patched the implementation and reran the test successfully. A separate check verified the exact edit, the unchanged test, the random marker in the reply and a fresh passing run. The temporary server and checkout were removed.
- During ADB text injection, the keyboard inserted a space in a filename ending in `.py`. An extensionless diagnostic script worked. Check manual typing and paste separately.

### T3 Connect and network handoff · 18 December 2026

On Android 16, the CLI installed and validated cloudflared 2026.10.4. Account authorization succeeded. At the account’s three-tunnel limit, the CLI reported a pending environment and the server trace recorded the rejection. After an unused slot was released, restarting the server provisioned Shellcase under the desktop’s account. The tunnel registered four QUIC connections.

The Wi-Fi resolver initially returned NXDOMAIN for the new host even while public resolvers returned addresses. Using a one-off public lookup, a desktop client verified the tunnel's TLS certificate, matched the phone's environment ID and read the authenticated Codex provider status over a secure WebSocket with a short-lived read-only session. This tested the public route independently of the earlier desktop bridge.

The initial standalone app retained the Wi-Fi resolver after setup. An in-place update added DNS refreshes at command startup and when Android's default network changes. With Wi-Fi off, **Check connection** reported a reachable tunnel with four connections. A desktop probe saw brief 502 and 530 responses during the handoff, then successful responses. On returning to Wi-Fi the resolver file had been refreshed and the environment ID stayed the same.

After the negative DNS cache expired, the desktop fetched both the public environment descriptor and web app with HTTP 200 using normal Wi-Fi DNS. The descriptor matched the phone's local environment ID. A new read-only WebSocket session reported an authenticated Codex provider with nine models. The phone's status check then passed over Wi-Fi too. The desktop user confirmed the connection. The new environment was renamed from `localhost` to `Shellcase`. The old stock Cortex desktop entry was removed and its bridge disabled.

### Full access and package installation over T3 Connect · 18 December 2026

A desktop test client verified the public HTTPS endpoint against the standalone app's environment ID and started a live GPT-6.3 Astra turn over the relay's secure WebSocket. The client used a short-lived T3 session. Wireless ADB handled setup and independent verification. Android's All files access was already enabled. T3 recorded Full access with zero approval requests, and Codex recorded `danger-full-access` for the private test checkout.

- Codex read a disposable file in Downloads, appended a line with `apply_patch` and read it again. The original random marker was absent from the prompt. The reply included both lines and an independent Android read confirmed the exact bytes.
- Codex created a virtual environment and installed the hash-pinned `six==1.17.0` wheel with pip's cache disabled. APT installed GNU Make 4.4.1-3 for ARM64. A separate shell ran `pip check` and repeated `make verify` with the result `PASS aarch64 1.17.0 55`. The only files flagged by `dpkg --verify make` were eight documents excluded by the image's dpkg rules. All installed files with recorded checksums matched.
- Cleanup removed the Downloads file, virtual environment, Make package and cached archive. All 182 original packages and versions matched the baseline. The existing Cortex `coreutils-from-uutils` audit warning was unchanged. The test project and thread were retained for inspection.

### Background reliability on battery · 18 December 2026

The SM-S908B was unplugged. Android already listed Shellcase as exempt from battery optimization. The test left that setting, CPU affinity and power management unchanged. The T3 Connect client sent a live Codex turn in the existing verification thread. A single Python worker hashed 12 MiB every two seconds, recorded its allowed CPUs, process CPU time and elapsed time, and returned a fresh random marker. A desktop verifier recomputed every rolling checksum and compared the marker on disk with the agent's reply.

The test client disconnected during the command. Shellcase went to the background, the screen was locked and the foreground service stayed active. For over two minutes the test controller sent no ADB commands or relay probes. The command finished before the client reconnected. T3 showed one run and one successful command. All 76 samples matched over 150.8 seconds, with a longest gap of 2.23 seconds. A new command sent while the phone was still locked also completed and matched all five samples.

The worker initially had CPUs 0–7 available. After the screen turned off it had CPUs 0–2. Median CPU time per hash batch went from about 11 ms in the foreground to 70 ms while locked. This measures a short, single-threaded workload with pauses between batches. Android reported light idle at the end. Deep idle, extended suspend and the default battery policy still need separate tests.

A separate two-minute run finished on Wi-Fi. With Wi-Fi subsequently off and wireless ADB disconnected, a new authenticated T3 Connect client sent a command to the locked phone over mobile data. The command finished and its four checksums and marker matched after Wi-Fi returned.

For the timed handoff, the controller switched off Wi-Fi after sample 9 of 46, with the phone locked and the command still running. The original WebSocket closed. HTTPS probes recorded one timeout and one HTTP 502, with 6.03 seconds between successful environment checks. The same worker completed samples 11–13 during that gap. All 46 samples matched over 90.38 seconds, with a longest gap of 2.21 seconds between samples.

A fresh authenticated WebSocket found the same run in progress. The test client never resubmitted the command. T3 recorded a single run and a single command with exit code 0, and Codex returned its final marker over mobile data. After Wi-Fi returned, the desktop verified all 192 rolling checksums and all five result markers against the phone's files. The original host and relay processes were still running, with the same environment ID and four tunnel connections. The temporary workers, logs and session helper were removed. The verification thread was retained. Automatic reconnection in the desktop UI remains unverified.

### Emulator checks

**Android 15 emulator, Google APIs x86-64 image with ARM translation.** The app unpacked Ubuntu without shared storage access, ran the sample Bash command in the resolved workspace and added and removed the optional guidance. The T3 download passed its digest and version checks. The native Cortex tar reader succeeded where the guest's tar had reported bad file descriptors.

The emulator required the [Cortex test runner setup](https://github.com/ssfuisu/cortex/blob/v1.30.6/tests/e2e/run-emulator-test.sh) for translated executables. With four CPUs, T3 workers aborted. For the successful runs, the test harness limited the running app's threads to one CPU with `taskset -ap 1` before tapping **Start server**. This adjustment was external to the app and specific to the emulator. T3 reached HTTP 200 on the environment endpoint, continued serving in the background, produced a direct pairing link in the app and stopped on request. The final APK was installed over the earlier build and the server started again with the same environment ID. A client did not redeem the test token.

The Codex archive passed SHA-256 verification and unpacked. The ARM-translated program crashed with SIGSEGV on `codex --version` even with the CPU limit. An earlier build also stalled in an Ubuntu package pre-install script under translation. The installer now checks the CLI before starting apt and discards a failed staging directory. See the [earlier stock Cortex phone results](cortex-feasibility.md) for the separate setup.

## First milestone for the standalone app

Verify both workflows on an ARM64 Android phone.

1. Ask Codex through T3 Code to read and update a test file in Downloads. Verify the change in Android's file manager.
2. Clone a repository, ask Codex to make a change through T3 Code, run the tests, then inspect and commit the diff.

## Remaining phone checks

1. Exercise hosted search from a Codex turn in the standalone app.
2. Test longer screen-off work with the default battery policy, then a stop/start and a reboot. Check that the environment ID stays stable, paired clients reconnect, credentials survive and no stale server owns the port.
3. Check that revoking shared storage blocks access to a fresh test file. Compare Supervised and Auto approvals with the Full access result while the Android grant is enabled.
4. Test account disconnection and revocation in a disposable environment.
5. Consider more harnesses, profiles or local inference only after this path is reliable. A T3 mobile integration can later consume the host controls without inheriting the Ubuntu bootstrap and server lifecycle.
