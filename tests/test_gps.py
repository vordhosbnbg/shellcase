"""Exercise the GPS command without a receiver or real location data."""
from device_client import DeviceClientTest


class GpsCommandTest(DeviceClientTest):
    command = 'shellcase-gps'
    variable = 'SHELLCASE_GPS_SOCKET'

    def test_requests(self):
        for args, wire in [
            ('capabilities', b'capabilities'), ('status', b'status'), ('settings', b'settings'),
            ('fix', b'fix 60 1 1'), ('satellites --timeout 1', b'satellites 1 1 1'),
            ('monitor', b'monitor 60 0 1'), ('raw --count 1', b'raw 60 1 1'),
            ('navigation --timeout 300', b'navigation 300 0 1'),
            ('monitor --count 3600 --interval 60 --timeout 2', b'monitor 2 3600 60'),
        ]:
            with self.subTest(args=args):
                child, peer = self.request(wire, *args.split())
                peer.sendall(b'OK\n{"ok":true}\n')
                peer.close()
                self.assertEqual((b'{"ok":true}\n', b''), child.communicate(timeout=3))
                self.assertEqual(0, child.returncode)

    def test_nmea_sentences_are_passed_through(self):
        child, peer = self.request(b'nmea 60 2 1', 'nmea', '--count', '2')
        payload = b'$GPGGA,*7A\r\n$GPRMC,*67\r\n'
        peer.sendall(b'OK\n' + payload)
        peer.close()
        self.assertEqual((payload, b''), child.communicate(timeout=3))
        self.assertEqual(0, child.returncode)

    def test_denial(self):
        child, peer = self.request(b'fix 60 1 1', 'fix')
        peer.sendall(b'ERR GPS sharing off\n')
        peer.close()
        out, err = child.communicate(timeout=3)
        self.assertFalse(out)
        self.assertIn(b'GPS sharing off', err)
        self.assertEqual(1, child.returncode)

    def test_invalid_requests(self):
        for args in ('start', 'stop', 'status extra', 'fix --count 1', 'monitor --interval 61',
                     'satellites --timeout 0', 'raw --interval 1', 'navigation --count 0',
                     'nmea --count 3601', 'fix --timeout 301', 'monitor --count 1 --count 2'):
            with self.subTest(args=args):
                child = self.launch(*args.split())
                child.communicate(timeout=3)
                self.assertEqual(2, child.returncode)
