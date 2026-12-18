# Can Cortex host Shellcase?

17 December 2026 · Level 1 investigation · Physical phone tested

**Cortex is a viable host for a Level 1 prototype.** On an ARM64 phone, Codex ran a failing test, edited a file with `apply_patch` and reran the test successfully through T3. The run required a DNS workaround, direct tools and a resolved project path. Project isolation and the mobile review and commit steps of the [first milestone](android-host.md#first-milestone-for-the-standalone-app) remain open.

## Physical phone results

The test used a Samsung SM-S908B running Android 16 (API 36, ARM64, 4 KiB pages). I installed the stock signed APK. I used wireless ADB to stage the verified archives through a temporary tunnel and entered commands in Cortex's own terminal. No Android root or Termux components were required. Ubuntu reported 26.04.1 LTS.

- **Package management and Git worked.** Ubuntu installed Git 2.53.0, Python 3.14.4 and venv. The environment's pip 25.1.1 installed websockets 17.4. A script created a local Git fixture, cloned it, reproduced a failing Python test, corrected the addition function, verified the diff and committed the fix locally. Codex's bundled ripgrep found the test marker.
- **T3 worked across a clean restart.** The server listened on phone loopback. Its environment descriptor reported Linux ARM64 and T3 0.1.16. Both HTTP checks passed. The CLI added the clone as a project. A test client using the [T3 RPC protocol](https://github.com/pingdotgg/t3code/blob/v0.1.16/packages/contracts/src/rpc.ts) opened an integrated terminal in that clone, read the commit, ran the Python test and printed the Codex version. The same checks passed after stopping and restarting the server with the same data directory.
- **The desktop controlled the phone over Wi-Fi with ADB disconnected.** The original test used an ADB forward. A second test used the [mutual TLS bridge](desktop.md). The desktop verified the phone's T3 environment ID, opened a WebSocket with a temporary T3 session and confirmed that Codex was ready and authenticated. A new integrated terminal in the existing project reported `aarch64`, passed the Python test and returned the expected SHA-256 of a fresh challenge. The test passed again after desktop socket activation restarted the bridge. The phone rejected clients with missing or unrelated certificates.
- **Codex started and the policy mattered.** The 0.178.0 app-server initialized over stdio. A fixed `command/exec` request for `/bin/pwd` with `readOnly` failed when bubblewrap could not create a namespace. A separate request for that same command with `externalSandbox` and network enabled returned the expected workspace and exit code 0. That request relied on Android's app isolation alone. It made no persistent change to the Codex configuration and no model selected commands.
- **Codex ran commands, edited a file and searched the web in a single turn.** The combined test passed in Auto on an isolated server and in Supervised on the paired server. The test controller used T3's WebSocket API to inspect and approve individual operations in Supervised mode. It did not exercise the mobile approval UI.
- **Full access worked in Downloads.** With Android's all-files permission enabled for Cortex, Codex read and edited a disposable file outside the private Git checkout. T3 recorded zero approval requests. The [shared storage test](#full-access-in-downloads) used a temporary server and left the paired server's settings unchanged.

The phone test leaves screen-off reliability and recovery from an interrupted startup open.

### Reopening the test on this phone

In Cortex, run `python3 ~/cortex-runtime.py --direct-tools --hosted-search` to serve T3 on `127.0.0.1:39843` with Codex DNS, tools and live search. Keep that tab running. Stop the foreground server with Ctrl+C. Omit `--hosted-search` to turn off search or omit both flags for DNS only. The previous launchers are saved as `~/cortex-runtime-direct.py` and `~/cortex-runtime-dns.py`.

The runtime launcher uses the original `~/shellcase` script to select the test's T3 and Codex homes. That script still accepts commands such as `bash ~/shellcase git status` or `bash ~/shellcase codex --version`. Commands run directly through the original script do not get the DNS workaround.

### Codex login on the phone

The browser callback reached the CLI. The [token exchange](https://github.com/openai/codex/blob/rust-v0.178.0/codex-rs/login/src/server.rs#L501-L573) then reported a connection failure. The [device flow](https://github.com/openai/codex/blob/rust-v0.178.0/codex-rs/login/src/device_code_auth.rs#L63-L96) hit the same problem while requesting the initial code. Both operations need `auth.openai.com`.

Python in Cortex resolved the host and received HTTP 200 over verified TLS. A separate static ARM64 Rust/musl probe could not see `/etc/resolv.conf` and failed to resolve that name after five seconds. It connected to port 443 using the address that Python resolved. This is consistent with the [Cortex resolver hook](https://github.com/ssfuisu/cortex/blob/v1.30.6/app/src/main/cpp/hook/net.c#L1493-L1502) covering glibc calls while the static CLI uses its own resolver.

The optional [login helper](../scripts/cortex-login.py) uses a temporary loopback proxy that accepts only HTTPS CONNECT to `auth.openai.com:443`. Python makes the connection and Codex verifies the server's certificate. The helper starts the existing launcher, so T3 and the CLI use the same Codex profile. It does not configure a system proxy. In a separate, empty test profile it reached the device-code prompt. The test stopped there, before user authorization.

1. The test phone already has `~/cortex-login.py` in Cortex. Its SHA-256 matched the repository copy. The installed helper reached the device-code prompt in a disposable profile, left no test credentials and preserved `~/shellcase`. On a new installation, copy the helper to the same location alongside the launcher.
2. Check [OpenAI's device login setting](https://learn.chatgpt.com/docs/auth#login-on-headless-devices), then run `python3 ~/cortex-login.py` in a second Cortex tab. Follow the prompt in your own browser. The optional `--browser` mode selects the callback flow.
3. Check `bash ~/shellcase codex login status`. The login helper stops with the login process. Use the runtime helper below for T3's provider requests.

### Authenticated Codex requests and T3 provider discovery

The phone reported a valid ChatGPT login. With the original environment, `codex app-server` returned “workspace routing discovery timed out” from `account/read` after 15 seconds. The CLI also failed to complete a small prompt within 38 seconds. [Codex workspace discovery](https://github.com/openai/codex/blob/rust-v0.178.0/codex-rs/app-server/src/request_processors/account_processor/workspace_routing.rs#L439-L451) needs to contact the [ChatGPT backend](https://github.com/openai/codex/blob/rust-v0.178.0/codex-rs/cloud-config/src/backend.rs#L102-L111). The login-only helper covers the authorization host and exits after sign-in.

Using Cortex's resolver for those connections, `account/read` returned an authenticated account in 1.3 seconds. A read-only, ephemeral `codex exec` request in a disposable directory returned exactly `SHELLCASE_OK` in 4 seconds. No tools were requested. The [runtime launcher](../scripts/cortex-runtime.py) passed a separate T3 test with a temporary T3 data directory and the existing Codex profile. A fresh provider check completed in 3.7 seconds.

I installed the DNS-only version of the launcher at `~/cortex-runtime.py` in Cortex. After a graceful restart on port 39843, the paired server kept its environment ID. A fresh Codex provider check on that server took 1.7 seconds and reported ready, authenticated and nine models. To revert, stop the server with Ctrl+C and run `bash ~/shellcase` again.

The launcher adds a temporary Codex wrapper to the server's command search path. The loopback relay accepts a short list of OpenAI hosts only. Codex still verifies TLS. This does not change Android permissions or enable the Linux sandbox.

### Package downloads from Codex

The original wrapper exported `HTTPS_PROXY` and `https_proxy` to Codex. Its shell commands inherited those values. An HTTPS package download then sent a CONNECT request for the package mirror to the OpenAI relay, which returned HTTP 403 before contacting the mirror.

The updated [launcher](../scripts/cortex-runtime.py) uses Codex's [shell environment policy](https://learn.chatgpt.com/docs/config-file/config-advanced#shell-environment-policy) to give those two variables empty values in spawned commands. The provider keeps the relay. The wrapper leaves an existing nonempty HTTPS proxy alone and preserves the user's proxy bypass list. Setting individual keys keeps existing shell filters intact. This is a per-launch change, so restart the T3 launcher after replacing it. The desktop bridge can stay running.

On Linux x86-64, Codex 0.178.0 reproduced the 403 with Ubuntu 26.04's APT 3.2.0. With the fix, `apt-get download make` produced the same bytes as a direct download. GNU Make 4.4.1 ran from a temporary extraction. A hash-pinned `pip install --target` of `six==1.17.0` succeeded and the installed module imported. The comparison covered app-server `command/exec` and the agent's `exec_command` tool with a local model fixture. A separate mirror connection failure also occurred outside Codex. Check the same package and mirror in Cortex when diagnosing a download failure.

On 18 December 2026 the ARM64 phone reproduced the same problem. Cortex reached PyPI and downloaded Make directly. Codex with the old wrapper received 403 from the proxy on both requests. The candidate passed both tests. I backed up the old launcher as `~/cortex-runtime-pre-proxy-fix.py`, installed the update as `~/cortex-runtime.py` and restarted the paired server under its existing environment ID. A provider refresh reported ready and authenticated.

Using the newly generated wrapper, Codex app-server reached PyPI with HTTP 200, downloaded Make through APT, ran the extracted binary and installed and imported the pinned Python package in a temporary directory. A local model fixture then exercised the actual `exec_command` tool with the same wrapper. Both GNU Make 4.4.1 and `six` 1.17.0 ran again. The tests used real package downloads, removed their temporary directories and left the system package database unchanged.

To run the offline tests, set `SHELLCASE_TEST_CODEX` to the absolute path of a Codex 0.178.0 binary and run `python3 -B -m unittest discover -s tests -v`. The app-server test uses a disposable home and skips when the variable is unset.

### Supervised shell commands and edits through T3

The first request through the paired server reached Codex but failed before any approval request. Codex 0.178.0 [looks for its code-mode host beside the executable](https://github.com/openai/codex/blob/rust-v0.178.0/codex-rs/install-context/src/lib.rs#L175-L205). On this phone it looked under the APK's `lib/arm64` directory. The bundled `codex-code-mode-host` passed a standalone startup check in the Codex package's `bin` directory.

The [launcher](../scripts/cortex-runtime.py) has an opt-in `--direct-tools` flag. It reads the signed-in profile's model cache, writes a temporary catalog with [direct tool calls](https://github.com/openai/codex/blob/rust-v0.178.0/codex-rs/core/src/tools/mod.rs#L82-L104) and defaults to search off. The wrapper leaves the model cache, persistent settings and approval policy intact. The model list is a snapshot for that launch.

To repeat with the updated script in Cortex, start with a successful provider refresh in the default mode. Then stop that foreground server, run `python3 ~/cortex-runtime.py --direct-tools`, and choose **Supervised** in T3. Add the test checkout by its resolved Android path. On this phone `/data/user/0` led through a symlink. With that spelling a shell edit succeeded but an approved `apply_patch` failed with `Not a directory`. Opening the checkout under `/data/data/org.cortex.terminal/files/cortex/home/` let the approved patch succeed. Resolve the actual path on other devices.

The successful test used a fresh local Git clone with two Python files and a random success string omitted from the prompt. T3 ran GPT-6.3 Astra with [per-operation approvals](https://github.com/pingdotgg/t3code/blob/v0.1.16/apps/server/src/orchestration-v2/Adapters/CodexAdapterV2.ts#L894-L902). The controller granted one-time approvals only for the exact command in the test directory and the update to `arithmetic.py`.

1. Codex ran `python3 -B check.py`. The first assertion failed with exit code 1.
2. Codex used `apply_patch` to replace `return a - b` with `return a + b`. T3's checkpoint listed only `arithmetic.py`.
3. Codex repeated the command. It exited 0. The output and model reply contained the expected random string. A separate rerun matched it, the test file was unchanged and `git diff --check` passed. The edit was left unstaged for review.

After the isolated tests, I installed the verified launcher and restarted the paired server on its original port. The environment ID stayed the same and a fresh provider check reported ready, authenticated and nine models. In the **Shellcase • Phone verification** project, the controller observed all three approvals, the passing output in both T3 and the Codex response, and a single-file checkpoint. The independently verified diff is unstaged. The direct tool mode is experimental. It does not enable Linux namespaces or enforce a boundary around a project.

### Reducing approvals

The mobile app offers [runtime choices](https://github.com/pingdotgg/t3code/blob/v0.1.16/apps/mobile/src/features/threads/thread-settings-options.ts#L13-L39) in the thread settings under **Runtime**. On this phone, two short tests on an isolated T3 server used a Python script that printed a random marker.

- **Auto** ran the script twice without prompting the user. Codex reported that bubblewrap failed with permission denied before the retries succeeded. T3 uses [automatic review](https://github.com/pingdotgg/t3code/blob/v0.1.16/apps/server/src/orchestration-v2/Adapters/CodexAdapterV2.ts#L909-L917) for this mode. Other requests may still need a decision.
- **Supervised** with [Allow session](https://github.com/pingdotgg/t3code/blob/v0.1.16/apps/mobile/src/features/threads/PendingApprovalCard.tsx#L32-L45) ran the command and a second invocation with different arguments after one approval. T3 remembers the [request category](https://github.com/pingdotgg/t3code/blob/v0.1.16/apps/server/src/orchestration-v2/Adapters/CodexAdapterV2.ts#L2721-L2762) for the thread's current session. A command approval covers other commands too. The file-change tool has a separate category, and shell commands can themselves edit files.

Automatic review and session approvals provide no additional Android isolation. Use per-action approvals for untrusted projects, particularly while Cortex has all-files access.

### Full access in Downloads

Android created a uniquely named text file in `/storage/emulated/0/Download/` with a random first line. The T3 project was an empty Git repository in Cortex's private storage. The prompt gave Codex the absolute path and the line to append. It omitted the original marker.

T3 reported `full-access` and the Codex turn recorded `danger-full-access`. Codex read the file with `cat`, appended the requested line with `apply_patch` and read it again. Both commands exited 0. The reply included both lines. T3 recorded no approval requests and the controller submitted no approval decisions.

An independent read through Android verified the exact two lines, including the original marker. The private checkout stayed clean. The test controller removed the disposable file, verified its absence and stopped the temporary server. The paired server kept its environment ID. This confirms direct access to a file in Downloads with the existing Android grant. Other storage locations and operations were outside the test.

### Hosted web search

With direct tools and the default GPT-6.3 Astra catalog, the service rejected the `web.run` definition with HTTP 400 before the turn could start. Even a Python-only task failed. The phone's model entry used Responses Lite, which [selects standalone search](https://github.com/openai/codex/blob/rust-v0.178.0/codex-rs/core/src/tools/spec_plan.rs#L1470-L1478) and [omits hosted tools](https://github.com/openai/codex/blob/rust-v0.178.0/codex-rs/core/src/tools/spec_plan.rs#L936-L959).

The optional `--hosted-search` flag requires `--direct-tools`. It sets `use_responses_lite` to false in the temporary catalog and passes `web_search=live` and `features.standalone_web_search=false` to Codex. A temporary T3 server recorded a completed web search with this combination and the model cited the official Python PEP 8 page. This experiment used GPT-6.3 Astra on Codex 0.178.0. Other models and existing conversations have not been verified.

With the updated [launcher](../scripts/cortex-runtime.py), the isolated Auto test completed the failing test, patch, passing rerun and web search without a manual approval. I then installed the same script on the phone, verified its SHA-256 and restarted the paired server with both flags. The environment ID stayed the same. The Codex provider reported ready, authenticated and nine models.

The paired server repeated the combined test in **Shellcase • Search verification** with three one-time approvals in Supervised mode. The server recorded a completed web search and Codex cited the official Python PEP 8 page. The command output and reply contained the fresh test marker. An independent rerun passed, `git diff --check` was clean and only `arithmetic.py` had an unstaged change. The launcher leaves thread approval settings unchanged.

## Earlier emulator and host checks

I checked the SHA-256 digests of the ARM64 [Cortex 1.30.6 APK](https://github.com/ssfuisu/cortex/releases/tag/v1.30.6), [T3 Code 0.1.16 Linux archive](https://github.com/pingdotgg/t3code/releases/tag/v0.1.16) and [Codex 0.178.0 Linux musl package](https://github.com/openai/codex/releases/tag/rust-v0.178.0) against their release metadata. These were local tests with disposable data and no account credentials.

- **Stock Cortex on Android 16.** Ubuntu 26.04.1 booted. Codex's bundled ripgrep 16 found a marker in a private workspace file. `cortex-api battery` returned Android battery data. T3 ran on loopback. During database migration it returned HTTP 503, then HTTP 200 from both `/.well-known/t3/environment` and `/`. The descriptor reported Linux ARM64 and server version 0.1.16. Serving HTML establishes startup only. This emulator run did not exercise the integrated terminal or agent turns.
- **Separate Android app.** I built an ARM64 debug APK with application ID `org.shellcase.probe.debug` and the original Kotlin namespace. It installed alongside stock Cortex. With all-files access declined, it created its own Ubuntu home, read and wrote the test file and returned battery data. The file survived a reboot.
- **T3 startup was unreliable.** The debug build had repeated Node worker aborts with a futex error. After an interrupted startup, T3 rejected its saved environment key as invalid JSON. A fresh `T3CODE_HOME` got past that error but hit another futex failure during migration. On the emulators, only stock Cortex reached verified HTTP 200 responses. The cause of the different outcomes remains open.
- **Codex failed under translation.** On the Android 14 and 16 emulators, invoking `codex --version` by name or Ubuntu path failed to resolve the path. Supplying the full Android path reached a segmentation fault. The separate app-server binary also crashed on the Android 16 emulator. The phone did not reproduce these failures.
- **Android 14 had another failure.** T3 printed its version but the ARM translator rejected a timer instruction during startup. A tiny Android program using that instruction reproduced the failure outside Cortex. The same program ran on Android 16.

Both Android images were x86-64 emulators with ARM translation. I used [Cortex's test harness](https://github.com/ssfuisu/cortex/blob/v1.30.6/tests/e2e/run-emulator-test.sh) for setup. It requires root on the emulator to configure translation. I also used ADB to stage the tool archives. Commands ran in the app's terminal under its Android UID with emulator CPU overrides for OpenSSL, GnuTLS and Nettle. This did not test installation of the toolchain through a phone-only onboarding flow.

As a control, I ran the same ARM64 tools with QEMU user mode on Linux. T3 served both endpoints. Codex's [app-server](https://developers.openai.com/codex/app-server/) initialized and executed `/bin/pwd` via `command/exec` in a network-isolated test environment with an external sandbox. The Codex binary processed by Cortex also printed its version through Cortex's ELF runner under QEMU. These controls narrow the failure to the Android execution path or translation. The successful phone run shows why emulator failures alone were inconclusive.

On the development host, 183 shell checks and 32 package overlay tests passed. The native suite passed all 1,233 assertions with Dash as `/bin/sh`. The host's default Bash failed one assertion about ignored signals, also reproducible outside Cortex.

## What we would inherit

[Cortex's runtime](https://github.com/ssfuisu/cortex/blob/v1.30.6/docs/TECHNICAL.md) loads Ubuntu ARM64 programs directly on Android's kernel. A glibc hook maps paths and adapts calls to Android restrictions. Static programs need separate handling because they can issue system calls directly. This avoids PRoot's tracing overhead on the usual path. No physical-device performance measurement was made.

The payoff is Ubuntu's existing package archive. The [upstream Android 14 test run](https://github.com/ssfuisu/cortex/blob/8956579156bbcca490a0433256aba02fd67216e4/docs/compat.json) passed 30 of 34 checks, including Git, Python, venv, pip, Node and npm. Rust, Go, Java and the distribution's ripgrep test failed. Test alternate Python interpreters and project-specific native wheels separately. A usable default Python does not guarantee every version or extension will work.

The maintenance cost is keeping the loader, hook, bootstrap and agent binaries compatible. [Cortex 1.30.5](https://github.com/ssfuisu/cortex/releases/tag/v1.30.5) reports a fix for [Codex starting child shells](https://github.com/ssfuisu/cortex/issues/99). The report concerns `codex exec`. [T3's provider](https://github.com/pingdotgg/t3code/blob/v0.1.16/apps/server/src/provider/CodexProvider.ts#L644-L674) probes the executable and launches `codex app-server`. Pin all three versions and test that exact path on upgrades.

## How to build Level 1

1. **Start in stock Cortex.** Let Codex work with files in shared storage by their existing paths. Keep the toolchain, credentials and service state in private storage. For Git projects in `$HOME/workspace`, use the same resolved path for the terminal, Git, T3 and Codex. Put the pinned tool directories on the service's `PATH` and use T3's existing Codex provider.
2. **After a supervised agent turn, consider a small fork.** Cortex is an Android app. Its [manifest](https://github.com/ssfuisu/cortex/blob/v1.30.6/app/src/main/AndroidManifest.xml) has a private terminal service and no public command launcher for another app. Retain the native bindings and runtime together, give Shellcase its own identity and signing key, and replace the [upstream updater](https://github.com/ssfuisu/cortex/blob/v1.30.6/app/src/main/java/org/cortex/terminal/update/UpdateManager.kt). Keep the terminal for setup and recovery. Defer desktop features and a standalone runtime library.
3. **Let the Android foreground service own T3.** Use [BootstrapManager](https://github.com/ssfuisu/cortex/blob/v1.30.6/app/src/main/java/org/cortex/terminal/runtime/BootstrapManager.kt#L1734-L1764) for one-off setup. For the long-lived server, keep a [PtyProcess](https://github.com/ssfuisu/cortex/blob/v1.30.6/app/src/main/java/org/cortex/terminal/pty/PtyProcess.kt) handle with [Cortex's environment](https://github.com/ssfuisu/cortex/blob/v1.30.6/app/src/main/java/org/cortex/terminal/runtime/Environment.kt). Drain output, protect pairing secrets and handle stop, restart and child cleanup. [CortexService](https://github.com/ssfuisu/cortex/blob/v1.30.6/app/src/main/java/org/cortex/terminal/service/CortexService.kt#L400-L416) currently checks terminal tabs when the task is dismissed. Count the server independently so closing the last tab can leave it running.
4. **Use T3's web client first.** Launch `t3 serve --host 127.0.0.1 --port 39843 --no-browser` with a private T3 home. Treat 503 as startup in progress. Wait for a valid environment descriptor, then open the local client with T3's authentication flow. Offer an explicit stop action. Verify pairing separately before offering connections from other devices.
5. **Offer explicit desktop sharing.** Keep T3 on phone loopback. The [desktop prototype](desktop.md) exposes a separate mutual TLS listener on the phone's Wi-Fi address while its Cortex tab runs. The desktop connects through a local socket and uses [T3's existing pairing flow](https://github.com/pingdotgg/t3code/blob/v0.1.16/docs/user/remote-access.md#pair-over-a-lan-or-private-network). An app should surface an explicit stop control and handle Wi-Fi address changes.

## Permissions and distribution

Android isolates the app from other apps' private data. [Programs in Cortex share the app's permissions](https://github.com/ssfuisu/cortex/blob/v1.30.6/SECURITY.md), including access to the app's own secrets. Upstream reports that Codex's usual Linux sandbox needs namespaces unavailable to ordinary Android apps. A checkout directory is not an enforced boundary. Keep approvals explicit, test what the active policy enforces and report unsupported isolation to the user. Never silently disable protections.

Direct access to shared storage is a Level 1 goal. Android's [All files access](https://developer.android.com/training/data-storage/manage-all-files) lets Cortex work with files in Downloads, Documents and other shared folders. Other apps' private data stays protected. T3's [runtime mode](https://github.com/pingdotgg/t3code/blob/v0.1.16/apps/mobile/src/features/threads/thread-settings-options.ts#L13-L39) controls Codex's sandbox and approvals. Keep the Android grant enabled when comparing modes so the test measures which actions Codex can complete and which require review.

Leave APK installation out of Level 1. For later Android tools, [ApiServer](https://github.com/ssfuisu/cortex/blob/v1.30.6/app/src/main/java/org/cortex/terminal/api/ApiServer.kt) and [ApiCommands](https://github.com/ssfuisu/cortex/blob/v1.30.6/app/src/main/java/org/cortex/terminal/api/ApiCommands.kt) already implement battery, clipboard, notifications, sharing and more. The token is readable from the Ubuntu environment. Disable unneeded actions and require approval in Android for sensitive operations. Broader app automation remains separate work.

The debug experiment used [source revision 8956579](https://github.com/ssfuisu/cortex/tree/8956579156bbcca490a0433256aba02fd67216e4), Gradle 8.12 and NDK 30. It rebuilt the Android app, PTY and ELF runner, reusing the release APK's Ubuntu bootstrap, glibc hook and package archives. A distributable fork needs its own [asset build pipeline](https://github.com/ssfuisu/cortex/blob/v1.30.6/.github/workflows/build-release.yml), preservation of [Cortex's Apache 2.0 notices](https://github.com/ssfuisu/cortex/blob/v1.30.6/LICENSE) and a review of [Ubuntu](https://ubuntu.com/legal/intellectual-property-policy) and bundled tool redistribution terms.

## What still determines adoption

1. **Compare shared storage approvals.** Repeat the Downloads test with fresh files in Supervised and Auto modes. Record which operations require approval and compare them with the Full access result.
2. **Finish the mobile workflow.** Repeat the supervised edit through the mobile client, review approval cards and the diff there, then commit locally. The successful test drove the T3 protocol and left the edit unstaged.
3. **Test lifecycle and remote access.** Check screen-off behavior, interruption during startup, reopening the same project and cleanup of child processes. Verify actual desktop app pairing on an opt-in private network separately from the ADB test.

Keep the current Termux plan available while validating the permission model and the authenticated workflow. A permanent fork is a separate decision.
