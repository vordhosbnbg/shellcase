from device_client import DeviceClientTest


class WifiCommandTest(DeviceClientTest):
    command = 'shellcase-wifi'
    variable = 'SHELLCASE_WIFI_SOCKET'

    def test_requests(self):
        for args, wire in [
            ('capabilities', b'capabilities'), ('status', b'status'),
            ('scan', b'scan'), ('scan --cached', b'scan cached'), ('channels', b'channels'),
            ('connect', b'connect'), ('hotspot', b'hotspot status'), ('hotspot status', b'hotspot status'),
            ('hotspot start', b'hotspot start'), ('hotspot stop', b'hotspot stop'),
        ]:
            with self.subTest(args=args):
                child, peer = self.request(wire, *args.split())
                peer.sendall(b'OK\n{"ok":true}\n')
                peer.close()
                self.assertEqual((b'{"ok":true}\n', b''), child.communicate(timeout=3))
                self.assertEqual(0, child.returncode)

    def test_monitor_stream(self):
        for args, wire in [('monitor', b'monitor 2 0'), ('monitor --count 2 --interval 1', b'monitor 1 2')]:
            child, peer = self.request(wire, *args.split())
            peer.sendall(b'OK\n{"connected":true}\n')
            self.assertEqual(b'{"connected":true}\n', child.stdout.readline())
            peer.sendall(b'{"connected":false}\n')
            peer.close()
            self.assertEqual((b'{"connected":false}\n', b''), child.communicate(timeout=3))
            self.assertEqual(0, child.returncode)

    def test_denial(self):
        child, peer = self.request(b'scan', 'scan')
        peer.sendall(b'ERR Share network details in Shellcase > Access > Wi-Fi.\n')
        peer.close()
        out, err = child.communicate(timeout=3)
        self.assertEqual((1, b''), (child.returncode, out))
        self.assertIn(b'Share network details', err)

    def test_rejects_credentials_and_invalid_requests_locally(self):
        for args in [(), ('status', 'now'), ('connect', 'network', 'secret'),
                     ('scan', 'cached'), ('hotspot', 'start\nstatus'), ('hotspot', 'share'),
                     ('monitor', '--count'), ('monitor', '--count', '0'), ('monitor', '--count', '3601'),
                     ('monitor', '--interval', '61'), ('monitor', '--interval', '1', '--interval', '2')]:
            child = self.launch(*args)
            out, err = child.communicate(timeout=3)
            self.assertEqual((2, b''), (child.returncode, out))
            self.assertNotIn(b'secret', err)
