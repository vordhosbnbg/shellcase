#!/usr/bin/env python3
"""Compare serial T3 descriptor polling in a disposable Linux home (Python 3.11+, Node 22+, Git)."""
import argparse
import ctypes
import http.client
import json
import os
from pathlib import Path
import select
import shutil
import socket
import statistics
import struct
import subprocess as sp
import tempfile
import time

# A metadata-only app-server. No actual provider, credentials or model calls.
CODEX = '''#!/usr/bin/env python3
import json, os, sys
if "--version" in sys.argv:
    print("codex-cli 0.178.0")
    sys.exit()
if "app-server" not in sys.argv:
    sys.exit(1)
home = os.environ["CODEX_HOME"]
model = dict(id="gpt-test", model="gpt-test", displayName="Test", description="Test",
             hidden=False, isDefault=True, supportedReasoningEfforts=[], defaultReasoningEffort="medium",
             additionalSpeedTiers=[], serviceTiers=[], inputModalities=["text"], supportsPersonality=False)
for line in sys.stdin:
    msg = json.loads(line)
    if "id" not in msg:
        continue
    method = msg["method"]
    with open(os.path.join(os.environ["HOME"], "calls"), "a") as log:
        print(method, file=log)
    data = {
        "initialize": dict(codexHome=home, platformFamily="unix", platformOs="linux", userAgent="codex/0.178.0"),
        "account/read": dict(account=dict(type="chatgpt", email="test@example.invalid", planType="pro"), requiresOpenaiAuth=True),
        "skills/list": dict(data=[]),
        "model/list": dict(data=[model], nextCursor=None),
        "config/read": dict(config={}, origins={}, layers=None),
        "account/rateLimits/read": dict(rateLimits=dict(limitId="codex", limitName=None, primary=None,
            secondary=None, credits=None, planType="pro"), rateLimitsByLimitId=None),
    }
    reply = {"result":data[method]} if method in data else {"error":{"code":-32601,"message":"fixture"}}
    print(json.dumps({"id":msg["id"], **reply}),flush=True)
'''
GIT = '''#!/bin/sh
echo "$@" >> "$HOME/git-calls"
exec "$BENCH_GIT" "$@"
'''


class CacheOpens:
    """Watch the directory so atomic replacement does not lose the watch."""
    def __init__(self, path):
        libc = ctypes.CDLL(None, use_errno=True)
        self.fd = libc.inotify_init1(os.O_NONBLOCK | os.O_CLOEXEC)
        if self.fd < 0:
            raise OSError(ctypes.get_errno(), "inotify")
        self.name = os.fsencode(path.name)
        # IN_OPEN plus both close events so successive opens do not coalesce.
        if libc.inotify_add_watch(self.fd, os.fsencode(path.parent), 0x20 | 0x10 | 0x08) < 0:
            error = ctypes.get_errno()
            os.close(self.fd)
            raise OSError(error, "inotify_add_watch")
        self.count = 0

    def close(self):
        os.close(self.fd)

    def read(self):
        while select.select([self.fd], [], [], 0)[0]:
            data = os.read(self.fd, 65536)
            offset = 0
            while offset < len(data):
                _, mask, _, size = struct.unpack_from("iIII", data, offset)
                offset += 16
                if mask & (0x4000 | 0x8000):
                    raise RuntimeError("lost inotify events")
                if mask & 0x20 and data[offset:offset + size].rstrip(b"\0") == self.name:
                    self.count += 1
                offset += size
        return self.count


def cpu(pid):
    fields = Path(f"/proc/{pid}/stat").read_text().rsplit(")", 1)[1].split()
    return (int(fields[11]) + int(fields[12])) / os.sysconf("SC_CLK_TCK")


def probe(port):
    http_client = http.client.HTTPConnection("127.0.0.1", port, timeout=1.5)
    try:
        http_client.request("GET", "/.well-known/t3/environment")
        r = http_client.getresponse()
        return r.status == 200 and bool(json.load(r)["environmentId"])
    except (OSError, ValueError, TypeError, KeyError, http.client.HTTPException):
        return False
    finally:
        http_client.close()


def executable(name):
    path = shutil.which(name)
    if not path:
        raise SystemExit(f"Cannot find {name}")
    return os.path.abspath(path)


def stop(proc):
    if proc is not None and proc.poll() is None:
        proc.terminate()
        try:
            proc.wait(timeout=10)
        except sp.TimeoutExpired:
            proc.kill()
            proc.wait()


def run(args, home, codex_cli=CODEX):
    t3 = executable(args.t3)
    git = executable("git")
    node = executable("node") if args.connected else None
    work = home / "repo"
    base = home / "t3"
    codex = home / "codex"
    for folder in (work, base / "userdata", codex, home / "bin", home / "tmp"):
        folder.mkdir(parents=True)
    env = dict(HOME=str(home), T3CODE_HOME=str(base), CODEX_HOME=str(codex), BENCH_GIT=git,
               PATH=f"{home}/bin:/usr/bin:/bin", TMPDIR=str(home / "tmp"), LANG="C.UTF-8",
               GIT_CONFIG_NOSYSTEM="1", GIT_TERMINAL_PROMPT="0", DISABLE_AUTOUPDATER="1")
    for name, script in [("codex", codex_cli), ("git", GIT)]:
        path = home / "bin" / name
        path.write_text(script)
        path.chmod(0o700)
    settings = {"backgroundActivity": {"schemaVersion": 1, "profile": args.profile, "overrides": {}}}
    (base / "userdata/settings.json").write_text(json.dumps(settings))
    cache = codex / "models_cache.json"
    cache.write_text(json.dumps({"fetched_at": "2020-01-01T00:00:00Z", "models": [], "pad": "x" * 669000}))
    for cmd in (["init", "-q", "-b", "main"], ["-c", "user.name=Test", "-c", "user.email=t@example.invalid",
                                            "commit", "-q", "--allow-empty", "-m", "Fixture"]):
        sp.run([git, *cmd], cwd=work, env=env, check=True)
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        port = sock.getsockname()[1]
    opens = CacheOpens(cache)
    log = (home / "server.log").open("w")
    start = time.monotonic()
    proc = client = None

    def check():
        if proc.poll() is not None or (client and client.poll() is not None):
            raise RuntimeError("Server or client exited")

    def exchange(line, expected):
        client.stdin.write(line.strip() + b"\n")
        client.stdin.flush()
        if not select.select([client.stdout], [], [], 60)[0] or client.stdout.readline().strip() != expected:
            raise RuntimeError(f"Client did not confirm {expected!r}")

    def snapshot():
        def lines(name):
            path = home / name
            return path.read_text().splitlines() if path.exists() else []
        calls = lines("calls")
        git_calls = lines("git-calls")
        return dict(cpu=cpu(proc.pid), cache=opens.read(), providers=calls.count("initialize"),
                    lists=calls.count("model/list"), git=len(git_calls),
                    worktrees=sum("--is-inside-work-tree" in s for s in git_calls),
                    fetches=sum("fetch" in s.split() for s in git_calls))

    try:
        proc = sp.Popen([t3, "serve", "--host", "127.0.0.1", "--port", str(port), "--no-browser"],
                        cwd=work, env=env, stdout=log, stderr=log, stdin=sp.DEVNULL, start_new_session=True)
        while not probe(port):
            check()
            if time.monotonic() - start > 100:
                raise RuntimeError("Startup timeout")
            time.sleep(1.5)
        startup = time.monotonic() - start
        if args.connected:
            token = sp.check_output([t3, "auth", "session", "issue", "--base-dir", str(base),
                                     "--label", "Fixture", "--ttl", "2h", "--scope", "orchestration:read",
                                     "--token-only"], cwd=work, env=env, stderr=log, timeout=60)
            client = sp.Popen([node, Path(__file__).with_name("bench-client.mjs").resolve(),
                               f"http://127.0.0.1:{port}", args.profile],
                              cwd=work, env=env, stdin=sp.PIPE, stdout=sp.PIPE, stderr=log)
            exchange(token, b"ready")
        time.sleep(args.warm)
        check()
        print(json.dumps(dict(profile=args.profile, connected=args.connected, startup=startup,
                              warm=snapshot(), pid=proc.pid, time=time.time())), flush=True)
        for i, interval in enumerate(args.intervals):
            before = snapshot()
            since = time.monotonic()
            latencies = []
            next_probe = since
            while next_probe < since + args.seconds:
                time.sleep(max(0, next_probe - time.monotonic()))
                check()
                started = time.monotonic()
                if not probe(port):
                    raise RuntimeError("Lost readiness")
                latencies.append(time.monotonic() - started)
                next_probe = time.monotonic() + interval
            time.sleep(max(0, since + args.seconds - time.monotonic()))
            check()
            elapsed = time.monotonic() - since
            delta = {key: value - before[key] for key, value in snapshot().items()}
            print(json.dumps(dict(window=i, interval=interval, seconds=elapsed, probes=len(latencies),
                                  pct=100 * delta["cpu"] / elapsed, time=time.time(),
                                  median_ms=1000 * statistics.median(latencies), **delta)), flush=True)
        if args.branch_burst:
            before = snapshot()
            exchange(str(args.branch_burst).encode(), b"refreshed")
            delta = {key: value - before[key] for key, value in snapshot().items()}
            print(json.dumps(dict(refreshes=args.branch_burst, **delta)), flush=True)
    finally:
        opens.close()
        stop(client)
        if client:
            client.stdin.close()
            client.stdout.close()
        stop(proc)
        log.close()


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--t3", default="t3")
    parser.add_argument("--profile", choices=["balanced", "battery-saver"], default="balanced")
    parser.add_argument("--connected", action="store_true")
    parser.add_argument("--branch-burst", type=int, default=0,
                        help="After connected idle, send this many concurrent branch refreshes")
    parser.add_argument("--warm", type=int, default=30)
    parser.add_argument("--seconds", type=int, default=310)
    parser.add_argument("--intervals", nargs="+", type=int, default=[5, 30, 5, 30, 5, 30])
    args = parser.parse_args()
    if min(args.seconds, *args.intervals) <= 0 or args.warm < 0:
        parser.error("Use positive intervals and duration and a nonnegative warmup")
    if args.branch_burst and (not args.connected or not 1 <= args.branch_burst <= 32):
        parser.error("--branch-burst requires --connected and a count from 1 to 32")
    with tempfile.TemporaryDirectory(prefix="sc-idle-") as root:
        run(args, Path(root).resolve())
