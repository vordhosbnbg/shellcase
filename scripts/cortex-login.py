#!/usr/bin/env python3
"""Sign in to the Shellcase Codex profile using Cortex's working DNS resolver.

Run inside Cortex with python3 ~/cortex-login.py. The optional --browser flag
selects the browser callback flow. This helper never reads the sign-in code,
account credentials, or TLS contents. It stops when the login command exits.
"""

import argparse
import os
from pathlib import Path
import select
import socket
import socketserver
import subprocess
import threading


class AuthTunnel(socketserver.StreamRequestHandler):
    """Forward only an HTTPS CONNECT to the Codex login service."""

    rbufsize = 0  # Leave any TLS bytes after the headers on the socket.

    def handle(self):
        self.connection.settimeout(10)
        try:
            request = self.rfile.readline(512).split()
            if len(request) != 3 or request[:2] != [b"CONNECT", b"auth.openai.com:443"]:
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

            # Cortex's Python resolves the name. Codex still handles TLS,
            # including validation of the real server's certificate.
            with socket.create_connection(("auth.openai.com", 443), timeout=12) as remote:
                self.wfile.write(b"HTTP/1.1 200 Connection established\r\n\r\n")
                peers = {self.connection: remote, remote: self.connection}
                while True:
                    readable, _, _ = select.select(list(peers), [], [], 90)
                    if not readable:
                        return
                    for peer in readable:
                        data = peer.recv(65536)
                        if not data:
                            return
                        peers[peer].sendall(data)
        except OSError:
            return


class LocalServer(socketserver.ThreadingTCPServer):
    daemon_threads = True


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--browser", action="store_true", help="use the browser callback")
    args = parser.parse_args()
    launcher = Path.home() / "shellcase"
    if not os.environ.get("CORTEX_ROOT") or not launcher.is_file():
        parser.error("Run this in Cortex with the Shellcase test launcher installed.")
    login = ["bash", str(launcher), "codex", "login"]
    # A new login can clear an existing session. Leave signed-in profiles alone.
    status = subprocess.run([*login, "status"], capture_output=True)
    if status.returncode == 0:
        print("Codex is already signed in.")
        return 0
    # A launcher or configuration error can also exit with status 1.
    if status.returncode != 1 or b"Not logged in" not in (status.stdout + status.stderr).splitlines():
        parser.error("Cannot confirm sign-out. Check bash ~/shellcase codex login status.")
    if not args.browser:
        login.append("--device-auth")

    with LocalServer(("127.0.0.1", 0), AuthTunnel) as server:
        proxy = f"http://127.0.0.1:{server.server_address[1]}"
        env = os.environ.copy()
        env.update(HTTPS_PROXY=proxy, https_proxy=proxy)
        env["NO_PROXY"] = env["no_proxy"] = "localhost,127.0.0.1,::1"
        threading.Thread(target=server.serve_forever, daemon=True).start()
        try:
            return subprocess.call(login, env=env)
        finally:
            server.shutdown()


if __name__ == "__main__":
    raise SystemExit(main())
