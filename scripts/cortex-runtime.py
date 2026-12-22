#!/usr/bin/env python3
"""Run the Shellcase T3 server with Cortex DNS available to Codex."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import select
import shlex
import signal
import socket
import socketserver
import subprocess
import sys
import tempfile
import threading
import time

# Only these HTTPS destinations are available through this loopback listener.
HOSTS = {"auth.openai.com", "chatgpt.com", "api.openai.com", "ab.chatgpt.com", "ws.chatgpt.com"}


class Tunnel(socketserver.StreamRequestHandler):
    rbufsize = 0

    def handle(self):
        try:
            self.connection.settimeout(10)
            request = self.rfile.readline(512).split()
            destinations = {f"{host}:443".encode(): host for host in HOSTS}
            if len(request) != 3 or request[0] != b"CONNECT" or request[1] not in destinations:
                self.wfile.write(b"HTTP/1.1 403 Forbidden\r\nConnection: close\r\n\r\n")
                return
            for _ in range(32):
                header = self.rfile.readline(4096)
                if header == b"\r\n":
                    break
                if not header.endswith(b"\r\n"):
                    return
            else:
                return

            # Python uses Cortex's resolver. TLS remains between Codex and OpenAI.
            with socket.create_connection((destinations[request[1]], 443), timeout=12) as remote:
                self.wfile.write(b"HTTP/1.1 200 Connection established\r\n\r\n")
                peers = {self.connection: remote, remote: self.connection}
                while True:
                    readable, _, _ = select.select(list(peers), [], [], 300)
                    if not readable:
                        return
                    for peer in readable:
                        data = peer.recv(65536)
                        if not data:
                            return
                        peers[peer].sendall(data)
        except OSError:
            return


class Loopback(socketserver.ThreadingTCPServer):
    daemon_threads = True


def read_models(cache):
    # A session can arrive during a provider refresh. Retry an incomplete write
    # once, without polling a valid cache or publishing a broken catalog.
    for attempt in range(2):
        try:
            models = json.loads(cache.read_text())["models"]
            if isinstance(models, list) and models and all(isinstance(m, dict) for m in models):
                return models
            raise ValueError("invalid model list")
        except (OSError, ValueError, KeyError, TypeError) as error:
            if attempt:
                raise SystemExit(
                    "Cannot load the Codex model cache. Refresh providers after login and retry."
                ) from error
            time.sleep(0.1)


def direct_tool_args(folder, hosted_search=False):
    """Keep the original model cache and the user's Codex settings intact."""
    cache = Path(os.environ["CODEX_HOME"]) / "models_cache.json"
    models = read_models(cache)

    # Cortex's static runner makes Codex look beside the APK for its code-mode host.
    # Direct tools avoid that lookup. Responses Lite's standalone web.run is
    # rejected in direct mode, so hosted search needs the regular Responses path.
    # T3 can start separate app-servers for different Codex homes. Never share
    # one account's model capabilities with a concurrent launch for another.
    key = hashlib.sha256(os.fsencode(cache.absolute())).hexdigest()
    catalog = folder / f"models-{key}.json"
    for model in models:
        model["tool_mode"] = "direct"
        if hosted_search:
            model["use_responses_lite"] = False
    tmp = tempfile.NamedTemporaryFile(mode="w", dir=folder, delete=False)
    try:
        with tmp:
            json.dump({"models": models}, tmp)
        os.replace(tmp.name, catalog)
    finally:
        Path(tmp.name).unlink(missing_ok=True)
    search = (
        ["-c", "web_search=live", "-c", "features.standalone_web_search=false"]
        if hosted_search else ["-c", "web_search=disabled"]
    )
    return [*search, "-c", "model_catalog_json=" + json.dumps(str(catalog))]


def write_codex_wrapper(wrapper, command, proxy, *, session_command=None):
    # Only the static Codex client needs the DNS relay. Cortex commands can
    # resolve hosts themselves. Set these two keys separately so we preserve
    # existing shell environment filters and never put proxy secrets in argv.
    shell_args = [
        "-c", 'shell_environment_policy.set.HTTPS_PROXY=""',
        "-c", 'shell_environment_policy.set.https_proxy=""',
    ]
    # T3 0.1.16 sets MISE_OFFLINE only on background probes. Match the rest
    # of its launch signature too. Unknown launches keep direct tools.
    select_command = ""
    if session_command:
        select_command = (
            'if [[ "$#" == 1 && "$1" == --version ]] ||\n'
            '   [[ "$#" == 2 && "$1" == app-server && "$2" == --help ]] ||\n'
            '   [[ "$MISE_OFFLINE" == 1 && "$CODEX_INTERNAL_ORIGINATOR_OVERRIDE" == "T3 Code" &&\n'
            '      "$#" == 3 && "$1" == app-server && "$2" == -c && "$3" == thread_unload_delay_secs=0 ]]; then\n'
            f'    exec {shlex.join(command)} "${{policy[@]}}" "$@"\n'
            'fi\n'
        )
        command = session_command
    wrapper.write_text(
        "#!/bin/bash\n"
        "policy=()\n"
        'if [[ -z "$HTTPS_PROXY" && -z "$https_proxy" ]]; then\n'
        f"    export HTTPS_PROXY={shlex.quote(proxy)} https_proxy={shlex.quote(proxy)}\n"
        f'    policy=({shlex.join(shell_args)})\n'
        "fi\n"
        f'{select_command}exec {shlex.join(command)} "${{policy[@]}}" "$@"\n'
    )
    wrapper.chmod(0o700)


def run(root, port, direct_tools, hosted_search=False, native_discovery=False):
    with Loopback(("127.0.0.1", 0), Tunnel) as relay, tempfile.TemporaryDirectory(
        dir=root / "tmp", prefix="provider-"
    ) as folder:
        proxy = f"http://127.0.0.1:{relay.server_address[1]}"
        wrapper = Path(folder) / "codex"
        command = [str(root / "codex/bin/codex")]
        session_command = None
        if native_discovery and os.environ.get("MISE_OFFLINE") != "1":
            # Only the probe should use Codex's online catalog. Rebuild the
            # compatible catalog at session launch from the latest cache.
            session_command = [
                sys.executable, "-I", str(Path(__file__).absolute()), "--launch-session",
                folder, str(int(hosted_search)), *command,
            ]
        elif direct_tools:
            command.extend(direct_tool_args(Path(folder), hosted_search))
        write_codex_wrapper(wrapper, command, proxy, session_command=session_command)
        env = dict(os.environ, PATH=folder + os.pathsep + os.environ["PATH"])
        threading.Thread(target=relay.serve_forever, daemon=True).start()
        try:
            cmd = [str(root / "t3/t3"), "serve", "--host", "127.0.0.1",
                   "--port", str(port), "--no-browser"]
            with subprocess.Popen(cmd, env=env) as t3:
                def stop(*_):
                    if t3.poll() is None:
                        t3.terminate()
                signal.signal(signal.SIGTERM, stop)
                signal.signal(signal.SIGHUP, stop)
                signal.signal(signal.SIGINT, stop)
                return t3.wait()
        finally:
            relay.shutdown()


def main():
    if sys.argv[1:2] == ["--launch-session"]:
        folder, search, binary, *args = sys.argv[2:]
        options = direct_tool_args(Path(folder), search == "1")
        os.execv(binary, [binary, *options, *args])

    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", type=int, default=39843)
    parser.add_argument(
        "--direct-tools", action="store_true",
        help="Use direct Codex tools. Web search is off unless --hosted-search is set. "
             "Open projects by their resolved /data/data paths for approved patches.",
    )
    parser.add_argument(
        "--hosted-search", action="store_true",
        help="Enable live hosted search with --direct-tools using the standard Responses API.",
    )
    parser.add_argument(
        "--native-discovery", action="store_true",
        help="Let T3 0.1.16 provider probes refresh Codex models before starting direct-tool sessions.",
    )
    args = parser.parse_args()
    if args.hosted_search and not args.direct_tools:
        parser.error("--hosted-search requires --direct-tools")
    if args.native_discovery and not args.direct_tools:
        parser.error("--native-discovery requires --direct-tools")
    launcher = Path.home() / "shellcase"
    if not os.environ.get("CORTEX_ROOT") or not launcher.is_file():
        parser.error("Run this in Cortex with the Shellcase launcher installed.")
    if "SC_DIR" not in os.environ:
        os.execvp("bash", ["bash", str(launcher), "python3", str(Path(__file__).absolute()), *sys.argv[1:]])
    return run(Path(os.environ["SC_DIR"]), args.port, args.direct_tools, args.hosted_search,
               args.native_discovery)


if __name__ == "__main__":
    raise SystemExit(main())
