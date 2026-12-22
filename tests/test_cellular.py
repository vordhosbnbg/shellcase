"""Exercise the guest command against an isolated Android bridge stand-in."""
from device_client import DeviceClientTest


class CellularCommandTest(DeviceClientTest):
    command = 'shellcase-cell'
    variable = 'SHELLCASE_CELL_SOCKET'

    def test_requests(self):
        for args, wire in [
            ('capabilities', b'capabilities'), ('status', b'status'), ('signal', b'signal'),
            ('cells', b'cells'), ('cells --cached', b'cells cached'), ('sims', b'sims'),
            ('settings', b'settings'), ('test', b'test both'), ('test both', b'test both'),
            ('test wifi', b'test wifi'), ('test cellular', b'test cellular'), ('test status', b'test status'),
        ]:
            with self.subTest(args=args):
                child, peer = self.request(wire, *args.split())
                peer.sendall(b'OK\n{"ok":true}\n')
                peer.close()
                self.assertEqual((b'{"ok":true}\n', b''), child.communicate(timeout=3))
                self.assertEqual(0, child.returncode)

    def test_monitor(self):
        for args, wire in [('monitor', b'monitor 2 0'), ('monitor --count 2 --interval 1', b'monitor 1 2')]:
            child, peer = self.request(wire, *args.split())
            peer.sendall(b'OK\n{"level":2}\n{"level":3}\n')
            peer.close()
            self.assertEqual((b'{"level":2}\n{"level":3}\n', b''), child.communicate(timeout=3))
            self.assertEqual(0, child.returncode)

    def test_denial(self):
        child, peer = self.request(b'cells cached', 'cells', '--cached')
        peer.sendall(b'ERR Share cell details in Shellcase > Access > Cellular.\n')
        peer.close()
        out, err = child.communicate(timeout=3)
        self.assertEqual((1, b''), (child.returncode, out))
        self.assertIn(b'Share cell details', err)

    def test_rejects_invalid_requests_locally(self):
        for args in [(), ('status', 'now'), ('cells', 'cached'), ('settings', 'on'), ('test', 'https://example.com'),
                     ('test', 'wifi\nsims'), ('test', 'both', 'now'), ('sims', 'id'), ('monitor', '--count'),
                     ('monitor', '--count', '0'), ('monitor', '--interval', '61'), ('monitor', '--count', '3601')]:
            child = self.launch(*args)
            child.communicate(timeout=3)
            self.assertEqual(2, child.returncode)
