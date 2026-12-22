# T3 idle CPU on Android

Shellcase downloads the verified [T3 v0.1.16 ARM64 binary](../android/src/main/kotlin/com/vordhosbn/shellcase/server/T3Server.kt). The checkout includes Cortex v1.30.11 as a submodule. T3 itself is built upstream. The upstream references below use [the source tag for that binary](https://github.com/pingdotgg/t3code/tree/v0.1.16).

## What changed

[HealthMonitor](../android/src/main/kotlin/com/vordhosbn/shellcase/server/HealthMonitor.kt) waits five seconds after a healthy response while a Shellcase activity is visible and 30 seconds in the background. The first request runs immediately. Startup, HTTP 503 and failed checks retry after 1.5 seconds. A previously online server can report **No response** on its first failed check. The initial nine-attempt startup grace period applies only before first readiness.

Shellcase checks immediately on return to the app. It also checks when a direct forward cannot connect to loopback, a task requiring T3 fails or Connect reports a failure. An in-flight check serves concurrent requests. Stopping cancels the timer, and a restart discards the old response before probing the new process. A failed relay alone cannot mark the local server offline. Shellcase cannot observe every remote client disconnect. T3 continues handling requests independently of the monitor.

Every probe still validates the environment ID. The [HTTP route](https://github.com/pingdotgg/t3code/blob/v0.1.16/apps/server/src/http.ts#L576-L589) calls [getDescriptor](https://github.com/pingdotgg/t3code/blob/v0.1.16/apps/server/src/environment/ServerEnvironment.ts#L328-L397). Identity and most fields are cached, but runtime fields read three [publishing and relay settings](https://github.com/pingdotgg/t3code/blob/v0.1.16/apps/server/src/cloud/config.ts#L52-L79) and [uptime history](https://github.com/pingdotgg/t3code/blob/v0.1.16/apps/server/src/cloud/alwaysOn.ts#L82-L88) via the [file-backed store](https://github.com/pingdotgg/t3code/blob/v0.1.16/apps/server/src/auth/ServerSecretStore.ts#L194-L209). Concurrent callers can share a pending read. Widely spaced probes start new reads.

### Codex discovery and the default Phone profile

The [Android launcher](../android/src/main/assets/host.sh) checks the installed T3 version when a Codex cache exists. On T3 v0.1.16 the [provider probe](https://github.com/pingdotgg/t3code/blob/v0.1.16/apps/server/src/provider/CodexProvider.ts#L1204-L1236) uses a [probe environment](https://github.com/pingdotgg/t3code/blob/v0.1.16/packages/provider-core/src/server/snapshotProbe.ts#L136-L138) that sets `MISE_OFFLINE=1`. The [session adapter](https://github.com/pingdotgg/t3code/blob/v0.1.16/apps/server/src/orchestration-v2/Adapters/CodexAdapterV2.ts#L2243-L2265) does not set it. Both identify as `T3 Code`.

The [wrapper](../scripts/cortex-runtime.py) lets that exact probe (`app-server -c thread_unload_delay_secs=0`) use Codex’s native catalog. A [configured catalog](https://github.com/openai/codex/blob/rust-v0.178.0/codex-rs/model-provider/src/provider.rs#L765-L779) makes Codex use a static model list, so an ordinary refresh could never produce the fresh cache stamp T3 was waiting for. Version and help commands also skip the catalog. Sessions get a private, atomically replaced direct-tool catalog made from the latest cache for that Codex home. A failed read gets one 100 ms retry. Existing processes retain their loaded catalog. The DNS relay and hosted search settings still apply.

The probe signature is an implementation detail. If the installed T3 version is unfamiliar, the version check fails or the server inherits `MISE_OFFLINE=1`, Shellcase keeps the previous startup catalog. Custom arguments also keep direct tools. Recheck both launch paths when changing the T3 pin. Avoid setting `MISE_OFFLINE=1` on an individual session with the same arguments and originator. A network failure, a user-supplied static catalog or a delayed response can still leave T3 polling until its deadline.

The [Phone profile](android-host.md#background-activity) changes two of T3’s [Balanced defaults](https://github.com/pingdotgg/t3code/blob/v0.1.16/packages/shared/src/backgroundActivitySettings.ts#L35-L56). It extends provider checks to 15 minutes and disables automatic Git fetches. Host monitoring and pause rules stay the same. Shellcase applies Phone once when installing T3 into a new home. Upgrades and restarts keep the user's choice. No global timers, file reads, Git commands or server binaries are intercepted.

On the Galaxy S22 Ultra, Phone averaged **3.36% of one core** during connected idle and Balanced averaged **3.92%**. Each profile was measured for 31 minutes on USB power with Android awake, Shellcase in the background and an idle client subscribed to provider status. The server used 62.58 CPU seconds on Phone and 72.87 on Balanced. Codex updated the model cache on every check, twice on Phone and six times on Balanced. Git activity varied, and the measurements exclude provider processes and the tunnel. This comparison does not establish battery savings.

## Codex refresh measurements

On the Galaxy S22 Ultra, the installed ARM64 versions of T3 (0.1.16) and Codex (0.178.0) ran in a separate test application. A local HTTPS fixture supplied a disposable account and a newer synthetic model. Six explicit refreshes per launcher returned the old model six times with the startup catalog and the new model six times with native discovery. The original signed installation stayed online.

| Per refresh | Startup catalog | Native discovery |
|---|---:|---:|
| Median T3 RPC duration | 3.51 s | 0.50 s |
| Median cache opens, all processes | 27 | 4 |
| Mean server CPU per 9 s window | 1.48 s | 0.86 s |
| Server CPU range | 1.28–1.62 s | 0.34–1.79 s |
| Requests to the local model endpoint | 0 | 1–2 |

This measures a forced refresh. The local endpoint has little network latency, and the server CPU counter excludes Codex, TLS service and client CPU. Garbage collection can move work between windows. In two starts per launcher, the descriptor became ready after 5.28 and 5.52 s with the old launcher and 6.08 and 5.59 s with the new one. The new path checks the installed version once at startup. The sample is too short to establish a startup regression or a new connected idle average. Real refreshes can use additional data and energy.

In a separate check, Codex started through the session wrapper, listed the new model and executed `/usr/bin/true` using `command/exec`. The catalog specified direct tools and the regular Responses format. Codex reported live search enabled and standalone search disabled. No live model or web search request was made. T3’s `server.getSettings` confirmed the Phone overrides and the restored Performance profile. An unrelated setting survived both edits.

To reproduce, use the isolated setup below and compare the launchers at `4b0e85e` with the updated files. Run four fresh Balanced homes in new, old, old, new order. Bind an HTTPS fixture to loopback, use temporary trust only for the test process and point both `chatgpt_base_url` and `openai_base_url` at it. Supply the [test account response](https://github.com/openai/codex/blob/rust-v0.178.0/codex-rs/app-server/tests/common/auth_fixtures.rs) with the local origin and serve one model from `/backend-api/codex/models`. Block external requests. Use different slugs for the old and new models and pad each catalog to about 669 KB. After startup, connect a local fixture client, wait eight seconds, then run three `server.refreshProviders` calls with `instanceId=codex` and `fresh=true`. Restore a stale 2020 cache before each call. Wait 250 ms, measure T3 process CPU and directory inotify opens for nine seconds starting with the request, then check the new slug. Avoid reading the cache during the measurement.

For the smaller automated check, set `SHELLCASE_TEST_T3` to an absolute path to the pinned T3 executable and run `python3 -B -m unittest discover -s tests -p test_android_host.py -k native_discovery`. This uses a metadata-only provider and exercises T3’s real probe, atomic replacement and the next session’s launch arguments without a model service.

## Health monitor measurements

Galaxy S22 Ultra, 22 December 2026. **Connected Balanced averaged 3.85% of one core, down from 6.27%**. The under-3% target remains open. Battery Saver averaged just under 3%, but reached 3.77% in the window with a refresh. The installed app, projects, credentials and profile were left alone.

| Idle condition | CPU at 5 s | CPU at 30 s | Reduction (percentage points) | Probes, 5 s → 30 s | Cache opens, 5 s → 30 s | Provider checks, 5 s → 30 s |
|---|---:|---:|---:|---:|---:|---:|
| Balanced, connected | 6.27% | 3.85% | 2.42 | 184 → 33 | 73 → 71 | 3 → 3 |
| Balanced, disconnected | 5.11% | 2.23% | 2.88 | 185 → 33 | 0 → 0 | 0 → 0 |
| Battery Saver, connected | 5.77% | 2.97% | 2.80 | 185 → 33 | 24 → 25 | 1 → 1 |

Each cell covers three 310-second windows per interval, 930 seconds in all. The connected Balanced process consumed 58.34 vs 35.84 CPU seconds, a 38.6% drop. It ranged from 5.89–6.49% at five seconds and 2.81–4.61% at 30 seconds. Each window starts with a probe, giving 11.9 vs 2.13 probes/minute. Every idle window recorded **zero Git commands**, including worktree checks and fetches. Each connected client ran four Git commands, including two worktree checks, during initial subscription.

Three isolated servers ran concurrently in a disposable app. Each stayed warm while a Python driver alternated the old and new HTTP request intervals. This isolates the effect of the schedule on the same prebuilt T3 server. The phone was awake and USB powered at every 30-second sample. There was no active agent, tunnel or real account. Shared CPU frequency, concurrent processes and startup order can affect these results. These results cannot be directly compared with the earlier 7.83% live sample that included a working agent. Screen-off standby and battery drain remain unmeasured.

A shorter cross-check ran the **actual Kotlin loops** against two more warmed Balanced servers in the disposable APK. Each loop ran for one minute per server, in opposite orders. I counted 12 requests from the previous loop and two from the new background monitor on each server. Connected CPU was 6.35% → 3.23%, disconnected 6.22% → 3.02%. These windows contained no periodic provider refresh, cache open or Git command. They confirm the scheduling change and are too short to establish sustained CPU. The temporary app and all its data were removed.

### Latency

Fresh isolated T3 processes took 21.40–23.97 seconds from launch to the first valid descriptor. Those timings include 1.5-second polling granularity. The interval alternation begins after readiness, so the long run cannot estimate a startup gain.

A separate phone test ran the previous loop and the new Android monitor against three ephemeral loopback fixtures. Each replied 503 once, then 200, then accepted a request without answering, then returned 200 again. Times below are single observations in seconds.

| Event | Previous loop | Visible | Background |
|---|---:|---:|---:|
| Start to first online response | 1.551 | 1.547 | 1.548 |
| Last success to detecting the silent hang | 6.520 | 6.518 | 31.543 |
| Detected failure to online again | 1.529 | 1.531 | 1.527 |

For a hang starting just after success, the cost is about **25 seconds of extra detection delay**. This includes a 1.5-second read timeout. The old loop displayed Starting during this early failure. The new one displayed No response. After recovery, injecting a connection failure or foreground event started a fresh request within 17 or 20 ms respectively. To repeat, use a [loopback fixture](../android/src/test/kotlin/com/vordhosbn/shellcase/server/T3ServerTest.kt) with the response sequence above and timestamp [monitor](../android/src/test/kotlin/com/vordhosbn/shellcase/server/HealthMonitorTest.kt) transitions on Android with uptime. Android suspend or a blocked main thread can extend elapsed delays. Process exit is observed independently.

## Reproduce the comparison

Use a separate debug install with its own Ubuntu home. Leave the normal Host server stopped in that test install. Install T3 there, provide Git, Python 3.11+ and Node 22+ on PATH, and copy [bench-idle.py](../scripts/bench-idle.py) and [bench-client.mjs](../scripts/bench-client.mjs) into one directory. The scripts also work on Linux with the matching T3 CLI. Use the same power source, screen state and build throughout. The following commands run the three conditions together, with staggered starts and roughly aligned measurement windows.

```bash
python3 -B bench-idle.py --profile battery-saver --connected --warm 160 >saver.jsonl &
saver=$!
sleep 50
python3 -B bench-idle.py --connected --warm 110 --intervals 30 5 30 5 30 5 >connected.jsonl &
connected=$!
sleep 50
python3 -B bench-idle.py --warm 60 >disconnected.jsonl &
disconnected=$!
wait "$saver" "$connected" "$disconnected"
```

Each process starts an isolated server on an ephemeral loopback port with a new Git repository, no remotes, a metadata-only Codex fixture, and a stale 669 KB cache. The connected client uses a temporary read-only session, subscribes to server configuration and branch updates and renews its activity report every 20 seconds. No model, account login or tunnel is required. Homes are removed on exit. Keep only the aggregate JSON lines.

The first line reports startup and warmup totals. Each subsequent idle line gives a window delta. Group by `interval` and compute `100 × sum(cpu) / sum(seconds)`. CPU is user plus system time for the server PID across all threads from `/proc/PID/stat`. Client, provider, Git and other child CPU are excluded. The cache counter uses inotify opens on the fixed fixture as a proxy for full reads. Git counts come from a PATH wrapper. Neither counter estimates CPU attribution.

For a separate branch exercise, append `--branch-burst 8` to a connected run. The final line then measures eight concurrent refreshes outside idle. Test the scheduler and the pinned binary from the checkout with the following commands.

```bash
./gradlew :android:testDebugUnitTest
SHELLCASE_TEST_T3="$(command -v t3)" python3 -B -m unittest discover -s tests -p test_idle.py
```

## Remaining work in T3

### One-second activity

In isolated Linux desktop T3 v0.1.16 processes, I varied one call site at a time in memory. Each set ran five times for 150 seconds after 45 seconds of warmup, with no clients, descriptor polling or installed provider CLI. I measured process CPU and counted callbacks. The figures below apply to this desktop experiment only.

| Target changed from 1 s to 5 s | Home | Original CPU | Experimental CPU | Difference in percentage points |
|---|---|---:|---:|---:|
| Heap sampling only | Codex directory present | 0.248% | 0.230% | −0.018 |
| Theme identity only | Codex directory present | 0.248% | 0.204% | −0.044 |
| Missing Codex retry only | Codex directory absent | 0.293% | 0.252% | −0.041 |

To repeat, use the tagged desktop server and a fresh home per process. Run the normal server with and without the Codex directory. In separate disposable variants change only the sample sleep, the theme identity stream tick or the missing-home retry spacing at the sites below. Run the five cases together and record process CPU deltas across each window. The targeted job ran 30 times instead of 149–150. Other jobs retained their cadence. No workflow directory tick appeared in this fixture. The heap effect was small and inconsistent across repeats. No T3 timers were changed in Shellcase.

On the configured phone fixtures, the server's inotify descriptors matched both the Codex and theme directory inodes. In a separate disposable ARM64 process I counted built-in calls for 45 seconds during warmup, without changing timers. There were 45 theme directory lstat calls, 45 calls from a periodic heap-statistics site (median spacing 1,005 ms), and zero Codex-home access retries. Other heap calls also ran around traced work. This confirms activity, without assigning the desktop CPU deltas to Android.

- [Heap attribution](https://github.com/pingdotgg/t3code/blob/v0.1.16/apps/server/src/observability/HeapAttribution.ts#L59-L102) checks for 128 MiB of growth over ten samples and cools down for 60 samples. Leave that safeguard intact. A slower tick would change both windows. Profile the sampling overhead separately from span attribution and the [event-loop histogram](https://github.com/pingdotgg/t3code/blob/v0.1.16/apps/server/src/observability/EventLoopMonitor.ts#L20-L28).
- [Themes](https://github.com/pingdotgg/t3code/blob/v0.1.16/apps/server/src/environmentTheme.ts#L377-L410) use filesystem notifications plus a [one-second identity check](https://github.com/pingdotgg/t3code/blob/v0.1.16/apps/server/src/watchDirectoryReplacements.ts#L141-L192). Watch reacquisition already backs off, but the identity check continues. Prefer notifications and a slower bounded audit for stable, watched directories. Keep fast rechecks on missed events, replacement, symlink changes or watch failure. The [workflow watcher](https://github.com/pingdotgg/t3code/blob/v0.1.16/apps/server/src/workflows/WorkflowRuntime.ts#L645-L671) shares this helper.
- [Codex authentication](https://github.com/pingdotgg/t3code/blob/v0.1.16/apps/server/src/provider/Drivers/CodexDriver.ts#L458-L495) retries a missing directory every second. [Shellcase creates it before launch](../android/src/main/assets/shellcase#L5-L16). Prefer a parent watch with bounded exponential retry on failure. Recheck after the child watch is armed to cover login during creation.

### Codex catalog

[ChatGPT discovery](https://github.com/pingdotgg/t3code/blob/v0.1.16/apps/server/src/provider/CodexProvider.ts#L538-L605) lists models, reads and decodes the cache every 100 ms for up to three seconds, then lists again if `fetched_at` is at least the spawn time. The Shellcase launcher lets Codex supply a fresh stamp. The polling implementation remains in T3.

Within one discovery attempt, reuse a valid parsed stamp only when device, inode, size, mtime and ctime match at the best available precision. Check the opened file before and after reading, and recheck the path for replacement. Retry missing, partial and malformed files. Reserve time **inside** the existing deadline for one unconditional read even with identical metadata. Retain the initial model list on timeout. [The optional integration test](../tests/test_idle.py) checks the current behavior on stale data, atomic rename, equal-size writes with restored mtime, and deletion followed by partial and then complete JSON. An upstream change should also test indistinguishable metadata and a write just before the deadline.

### Provider and Git refreshes

[Managed providers](https://github.com/pingdotgg/t3code/blob/v0.1.16/packages/provider-core/src/server/managedProvider.ts#L640-L729) check demand and provider state before periodic refresh. [Balanced and Battery Saver](https://github.com/pingdotgg/t3code/blob/v0.1.16/packages/shared/src/backgroundActivitySettings.ts#L35-L56) use five and fifteen minutes respectively. Battery Saver disables automatic fetch and can pause work on battery. Local branch checks remain possible. Keep the chosen profile and explicit refreshes.

Desktop [sidebar rows](https://github.com/pingdotgg/t3code/blob/v0.1.16/apps/web/src/components/sidebar/SidebarThreadRow.tsx#L905-L911) subscribe to [debounced window returns](https://github.com/pingdotgg/t3code/blob/v0.1.16/apps/web/src/state/vcs.ts#L53-L57). The [client RPC](https://github.com/pingdotgg/t3code/blob/v0.1.16/packages/client-runtime/src/rpc/client.ts#L622-L638) reaches [vcs.refreshBranch](https://github.com/pingdotgg/t3code/blob/v0.1.16/apps/server/src/ws.ts#L4161-L4164). [Branch-only reads](https://github.com/pingdotgg/t3code/blob/v0.1.16/apps/server/src/vcs/VcsStatusBroadcaster.ts#L1242-L1284) serialize under a worktree lock, but each can run Git. [Detailed subscriptions](https://github.com/pingdotgg/t3code/blob/v0.1.16/apps/server/src/vcs/VcsStatusBroadcaster.ts#L1610-L1634) can also read HEAD before taking the lock.

After the short phone run, eight simultaneous refresh RPCs for one subscribed worktree caused **eight Git invocations** and used 0.56 server CPU seconds. There were no fetches or worktree probes during that burst. The desktop reproduced eight calls on both profiles, with the Battery Saver trace showing `symbolic-ref --quiet HEAD`. This demonstrates duplicate work under concurrency. It does not show how often the earlier live requests overlapped.

Adapt the [full-status queue](https://github.com/pingdotgg/t3code/blob/v0.1.16/apps/server/src/vcs/VcsStatusBroadcaster.ts#L1197-L1241) for branch refreshes. Share concurrent reads per normalized worktree, preserving distinct linked worktrees and subscriber semantics. Coalesce invalidations arriving during a read into one trailing refresh. Explicit refreshes and observed changes must see a sufficiently new result. Keep observation ordering and clear pending work on errors. Test concurrent callers, cancellation, failure, detached HEAD, worktree deletion, external checkout during a read and a detailed subscriber joining mid-flight.

### Further upstream proposals

On the connected phone, 24 branch refreshes produced 48 worktree probes. [The null-branch fallback](https://github.com/pingdotgg/t3code/blob/v0.1.16/apps/server/src/vcs/VcsStatusBroadcaster.ts#L1242-L1248) asks for a root after [currentBranch](https://github.com/pingdotgg/t3code/blob/v0.1.16/apps/server/src/git/GitWorkflowService.ts#L403-L419) already checked the repository. Return repository status and branch together before trying to share reads across requests. Keep detached HEAD distinct from a missing checkout. The measured counts do not establish that the requests shared a worktree.

Profile allocations during simultaneous provider checks, snapshot construction, serialization and broadcast. Record GC events alongside CPU in a disposable build. Worker CPU alone cannot identify GC. Test staggering scheduled checks only if it reduces contention while keeping manual checks immediate and active sessions responsive. Keep heap and host pressure warnings enabled.

## Files changed in Shellcase

| Area | Files |
|---|---|
| Android lifecycle and failure signals | [ShellcaseApp.kt](../android/src/main/kotlin/com/vordhosbn/shellcase/ShellcaseApp.kt), [HostService.kt](../android/src/main/kotlin/com/vordhosbn/shellcase/HostService.kt), [HostSessions.kt](../android/src/main/kotlin/com/vordhosbn/shellcase/HostSessions.kt) |
| [Server integration](../android/src/main/kotlin/com/vordhosbn/shellcase/server) | `T3Server.kt`, `HealthMonitor.kt`, `SharingNetworks.kt`, `TcpForwarder.kt` |
| [Android tests](../android/src/test/kotlin/com/vordhosbn/shellcase) | `HostSessionsTest.kt`, `server/HealthMonitorTest.kt`, `server/T3ServerTest.kt`, `server/TcpForwarderTest.kt` |
| Measurement and cache tests | [bench-idle.py](../scripts/bench-idle.py), [bench-client.mjs](../scripts/bench-client.mjs), [test_idle.py](../tests/test_idle.py) |
| Profile and launcher | [BackgroundActivity.kt](../android/src/main/kotlin/com/vordhosbn/shellcase/server/BackgroundActivity.kt), [HostScreen.kt](../android/src/main/kotlin/com/vordhosbn/shellcase/ui/HostScreen.kt), [Sheets.kt](../android/src/main/kotlin/com/vordhosbn/shellcase/ui/Sheets.kt), [host.sh](../android/src/main/assets/host.sh), [cortex-runtime.py](../scripts/cortex-runtime.py) |
| Profile and launcher tests | [BackgroundActivityTest.kt](../android/src/test/kotlin/com/vordhosbn/shellcase/server/BackgroundActivityTest.kt), [test_android_host.py](../tests/test_android_host.py), [test_cortex_runtime.py](../tests/test_cortex_runtime.py) |
| Documentation | This report, [Android host](android-host.md), [changelog](../CHANGELOG.md) |
