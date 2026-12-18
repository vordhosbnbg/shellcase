#!/usr/bin/env python3
"""Connect one desktop to the phone's loopback T3 server over mutual TLS."""

import argparse
import asyncio
import ipaddress
import os
from pathlib import Path
import socket
import ssl
import subprocess
import sys


STATE = Path.home() / ".shellcase-desktop"
LOCAL = "127.0.0.1"
BRIDGE_PORT = 39844
T3_PORT = 39843
PHONE_NAME = "shellcase-phone"


def wifi_address(value):
    ip = ipaddress.IPv4Address(value)
    if not any(ip in ipaddress.ip_network(net) for net in
               ("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16")):
        raise argparse.ArgumentTypeError("Use the phone's private Wi-Fi IPv4 address")
    return str(ip)


def initialize(role):
    # Never replace the identity that the other end already trusts.
    STATE.mkdir(mode=0o700)
    name = "shellcase-" + role
    usage = "serverAuth" if role == "phone" else "clientAuth"
    subprocess.run([
        "openssl", "req", "-x509", "-newkey", "ec", "-pkeyopt",
        "ec_paramgen_curve:prime256v1", "-noenc", "-days", "365",
        "-subj", "/CN=" + name, "-addext", "subjectAltName=DNS:" + name,
        "-addext", "basicConstraints=critical,CA:FALSE",
        "-addext", "keyUsage=critical,digitalSignature",
        "-addext", "extendedKeyUsage=" + usage,
        "-keyout", "self.key", "-out", "self.crt",
    ], check=True, cwd=STATE)
    print(f"Exchange only {STATE}/self.crt. Save the other certificate as peer.crt.")


def tls_context(phone):
    protocol = ssl.PROTOCOL_TLS_SERVER if phone else ssl.PROTOCOL_TLS_CLIENT
    context = ssl.SSLContext(protocol)
    context.minimum_version = ssl.TLSVersion.TLSv1_3
    context.verify_mode = ssl.CERT_REQUIRED
    context.load_cert_chain(STATE / "self.crt", STATE / "self.key")
    # The sole trust anchor is the other machine's self-signed leaf.
    context.load_verify_locations(cafile=STATE / "peer.crt")
    return context


async def copy_stream(reader, writer):
    while data := await reader.read(65536):
        writer.write(data)
        await writer.drain()


async def relay(reader, writer, target, options):
    writers = [writer]
    tasks = []
    try:
        remote, upstream = await asyncio.wait_for(
            asyncio.open_connection(*target, **options), timeout=10)
        writers.append(upstream)
        tasks = [asyncio.create_task(copy_stream(reader, upstream)),
                 asyncio.create_task(copy_stream(remote, writer))]
        await asyncio.wait(tasks, return_when=asyncio.FIRST_COMPLETED)
    except (OSError, TimeoutError) as error:
        print(f"Cannot connect to {target[0]} ({type(error).__name__})", file=sys.stderr)
    finally:
        for task in tasks:
            task.cancel()
        for stream in writers:
            stream.close()
        await asyncio.gather(*tasks, return_exceptions=True)


def desktop_listener():
    if os.environ.get("LISTEN_PID") != str(os.getpid()):
        return dict(host=LOCAL, port=BRIDGE_PORT)
    if os.environ.get("LISTEN_FDS") != "1":
        raise ValueError("Expected one systemd socket")
    listener = socket.socket(fileno=3)
    if listener.getsockname() != (LOCAL, BRIDGE_PORT):
        raise ValueError("Expected the desktop loopback socket")
    return dict(sock=listener)


async def bridge(phone, address):
    tls = tls_context(phone)
    if phone:
        listener = dict(host=address, port=BRIDGE_PORT, ssl=tls, ssl_handshake_timeout=5)
        target = (LOCAL, T3_PORT)
        options = {}
    else:
        listener = desktop_listener()
        target = (address, BRIDGE_PORT)
        options = dict(ssl=tls, server_hostname=PHONE_NAME)

    async def accept(reader, writer):
        await relay(reader, writer, target, options)

    async with await asyncio.start_server(accept, **listener) as server:
        print(f"Shellcase listening at {server.sockets[0].getsockname()} (Ctrl+C to stop)",
              flush=True)
        await server.serve_forever()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    actions = parser.add_subparsers(dest="action", required=True)
    actions.add_parser("init").add_argument("role", choices=("phone", "desktop"))
    for action in ("serve", "connect"):
        actions.add_parser(action).add_argument("address", type=wifi_address)
    args = parser.parse_args()
    if args.action == "init":
        initialize(args.role)
    else:
        asyncio.run(bridge(args.action == "serve", args.address))


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        pass
    except (OSError, ValueError, subprocess.CalledProcessError) as error:
        sys.exit(f"Shellcase: {error}")
