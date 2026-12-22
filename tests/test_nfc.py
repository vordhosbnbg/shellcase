"""Check the NFC client against a private socket without accessing any hardware."""
from device_client import DeviceClientTest


class NfcCommandTest(DeviceClientTest):
    command = 'shellcase-nfc'
    variable = 'SHELLCASE_NFC_SOCKET'

    def test_requests(self):
        for args, wire in [
            ('capabilities', b'capabilities'), ('status', b'status'), ('settings', b'settings'),
            ('read', b'read 30'), ('scan', b'scan 30'), ('scan --timeout 120', b'scan 120'),
            ('read --timeout 1', b'read 1'), ('monitor', b'monitor 0'),
        ]:
            with self.subTest(args=args):
                child, peer = self.request(wire, *args.split())
                peer.sendall(b'OK\n{"ok":true}\n')
                peer.close()
                self.assertEqual((b'{"ok":true}\n', b''), child.communicate(timeout=3))
                self.assertEqual(0, child.returncode)

    def test_monitor_streams_discoveries(self):
        child, peer = self.request(b'monitor 2', 'monitor', '--count', '2')
        peer.sendall(b'OK\n{"handle":1}\n{"handle":2}\n')
        peer.close()
        self.assertEqual((b'{"handle":1}\n{"handle":2}\n', b''), child.communicate(timeout=3))
        self.assertEqual(0, child.returncode)

    def test_framed_messages_are_not_commands(self):
        for argv, header, data in [
            (('write', 'text', '雪\nscan 1'), b'write text 0 10', '雪\nscan 1'.encode()),
            (('write', 'uri', 'https://example.org/', '--tag', '7'), b'write uri 7 20', b'https://example.org/'),
            (('transceive', 'isodep', '00fF0A', '--tag', '13'), b'transceive isodep 13 3', b'\x00\xff\n'),
        ]:
            child, peer = self.request(header, *argv)
            with peer.makefile('rb') as body:
                self.assertEqual(data, body.read(len(data)))
            peer.sendall(b'ERR Request declined.\n')
            peer.close()
            out, err = child.communicate(timeout=3)
            self.assertEqual((1, b''), (child.returncode, out))
            self.assertIn(b'Request declined', err)

    def test_stdin(self):
        child = self.launch('write', 'text')
        child.stdin.write(b'one\ntwo')
        child.stdin.close()
        child.stdin = None
        peer, _ = self.listener.accept()
        with peer, peer.makefile('rb') as reader:
            peer.settimeout(3)
            self.assertEqual(b'write text 0 7\n', reader.readline())
            self.assertEqual(b'one\ntwo', reader.read(7))
            peer.sendall(b'OK\n{"verified":true}\n')
        self.assertEqual((b'{"verified":true}\n', b''), child.communicate(timeout=3))

    def test_invalid_requests(self):
        for args in [(), ('scan', 'now'), ('read', '--timeout', '0'), ('scan', '--timeout', '121'),
                     ('monitor', '--count', '0'), ('monitor', '--count', '3601'), ('write', 'text', ''),
                     ('write', 'text', 'x' * 4097), ('write', 'uri', 'foo', '--tag', '0'),
                     ('write', 'format', 'x'), ('transceive', 'nfca', 'a'), ('transceive', 'nfca', 'xx'),
                     ('transceive', 'isodep\nread', '00'), ('transceive', 'nfcv', '00', '--tag', '-1')]:
            child = self.launch(*args)
            child.communicate(timeout=3)
            self.assertEqual(2, child.returncode)
