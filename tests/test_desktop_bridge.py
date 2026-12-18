"""Exercise the desktop bridge on ephemeral loopback ports without T3 or a phone."""

import argparse
import asyncio
import contextlib
from pathlib import Path
import runpy
import ssl
import tempfile
import unittest
from unittest.mock import patch


SCRIPT = Path(__file__).resolve().parents[1] / "scripts" / "cortex-desktop.py"


def identity(directory, role):
    with patch.object(Path, "home", return_value=directory):
        module = runpy.run_path(str(SCRIPT))
    module["initialize"](role)
    return module


def trust(client, peer):
    cert = (peer["STATE"] / "self.crt").read_bytes()
    (client["STATE"] / "peer.crt").write_bytes(cert)


class DesktopBridgeTest(unittest.IsolatedAsyncioTestCase):
    @classmethod
    def setUpClass(cls):
        temp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(temp.cleanup)
        root = Path(temp.name)
        for folder in ("phone", "desktop", "stranger"):
            (root / folder).mkdir()
        cls.phone = identity(root / "phone", "phone")
        cls.desktop = identity(root / "desktop", "desktop")
        cls.stranger = identity(root / "stranger", "desktop")
        trust(cls.phone, cls.desktop)
        trust(cls.desktop, cls.phone)
        trust(cls.stranger, cls.phone)

    async def listen(self, handler, **options):
        server = await asyncio.start_server(handler, "127.0.0.1", 0, **options)
        self.addAsyncCleanup(server.wait_closed)
        self.addCleanup(server.close)
        return server.sockets[0].getsockname()

    async def asyncSetUp(self):
        self.requests = 0

        async def echo(reader, writer):
            self.requests += 1
            try:
                await self.phone["copy_stream"](reader, writer)
            finally:
                writer.close()

        backend = await self.listen(echo)

        async def accept(reader, writer):
            await self.phone["relay"](reader, writer, backend, {})

        self.address = await self.listen(accept, ssl=self.phone["tls_context"](True))

    async def test_round_trip(self):
        options = dict(ssl=self.desktop["tls_context"](False),
                       server_hostname=self.desktop["PHONE_NAME"])

        async def accept(reader, writer):
            await self.desktop["relay"](reader, writer, self.address, options)

        local = await self.listen(accept)
        reader, writer = await asyncio.open_connection(*local)
        try:
            for payload in (b"hello", bytes(range(256)) * 1024, b"still connected"):
                writer.write(payload)
                await writer.drain()
                data = await asyncio.wait_for(reader.readexactly(len(payload)), 5)
                self.assertEqual(data, payload)
            self.assertEqual(self.requests, 1)
        finally:
            writer.close()
            await writer.wait_closed()

    async def test_reject_unpaired_clients_before_contacting_t3(self):
        # A failed TLS handshake is expected here. Silence asyncio's debug trace.
        asyncio.get_running_loop().set_debug(False)
        anonymous = ssl.create_default_context(cafile=self.phone["STATE"] / "self.crt")
        for context in (anonymous, self.stranger["tls_context"](False)):
            with contextlib.suppress(ssl.SSLError, ConnectionError):
                reader, writer = await asyncio.open_connection(
                    *self.address, ssl=context, server_hostname=self.phone["PHONE_NAME"])
                try:
                    writer.write(b"hello")
                    await writer.drain()
                    self.assertEqual(await asyncio.wait_for(reader.read(1), 3), b"")
                finally:
                    writer.close()
            self.assertEqual(self.requests, 0)

    async def test_refuse_wrong_phone(self):
        asyncio.get_running_loop().set_debug(False)
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
        context.load_verify_locations(cafile=self.stranger["STATE"] / "self.crt")
        context.load_cert_chain(self.desktop["STATE"] / "self.crt",
                                self.desktop["STATE"] / "self.key")
        with self.assertRaises(ssl.SSLCertVerificationError):
            await asyncio.open_connection(*self.address, ssl=context,
                                          server_hostname=self.phone["PHONE_NAME"])
        self.assertEqual(self.requests, 0)

    def test_require_private_wifi_address(self):
        parse = self.phone["wifi_address"]
        self.assertEqual(parse("192.168.1.10"), "192.168.1.10")
        for value in ("0.0.0.0", "127.0.0.1", "224.0.0.1", "1.1.1.1", "localhost"):
            with self.assertRaises((ValueError, argparse.ArgumentTypeError)):
                parse(value)

    def test_init_preserves_existing_key(self):
        with self.assertRaises(FileExistsError):
            self.phone["initialize"]("phone")


if __name__ == "__main__":
    unittest.main()
