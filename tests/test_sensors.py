"""Exercise the Ubuntu sensor client over a private socket with synthetic data."""
from device_client import DeviceClientTest


class SensorCommandTest(DeviceClientTest):
    command = 'shellcase-sensors'
    variable = 'SHELLCASE_SENSORS_SOCKET'

    def test_requests(self):
        for args, wire in [
            ('list', 'list'), ('status', 'status'), ('info pressure', 'info pressure'),
            ('read light', 'read 50 1 0 30 json light'),
            ('read proximity --timeout 1 --format csv', 'read 50 1 0 1 csv proximity'),
            ('monitor accelerometer', 'monitor 50 0 0 30 ndjson accelerometer'),
            ('monitor accelerometer gyroscope magnetic-field --hz 100 --duration 30 --format csv',
             'monitor 100 0 30 30 csv accelerometer gyroscope magnetic-field'),
            ('monitor --hz 500 gyroscope-uncalibrated --count 5000 --format json',
             'monitor 500 5000 0 30 json gyroscope-uncalibrated'),
            ('monitor --timeout 300 --format ndjson pressure --duration 86400 --count 1',
             'monitor 50 1 86400 300 ndjson pressure'),
        ]:
            with self.subTest(args=args):
                child, peer = self.request(wire.encode(), *args.split())
                peer.sendall(b'OK\n{}\n')
                peer.close()
                self.assertEqual((b'{}\n', b''), child.communicate(timeout=3))
                self.assertEqual(0, child.returncode)

    def test_long_request_and_csv_pass_through(self):
        ids = ['a' * 62 + str(i) for i in range(8)]
        longest = 'monitor 1000 100000000 86400 300 csv ' + ' '.join(ids)
        child, peer = self.request(longest.encode(), 'monitor', *ids, '--hz', '1000', '--count', '100000000',
                                   '--duration', '86400', '--timeout', '300', '--format', 'csv')
        data = b'sensor,timestamp_ns,v0\n' + (b'pressure,13579000000000001,1000.57\n' * 256)
        peer.sendall(b'OK\n' + data)
        peer.close()
        self.assertEqual((data, b''), child.communicate(timeout=3))
        self.assertEqual(0, child.returncode)

    def test_denial_stays_out_of_recording(self):
        child, peer = self.request(b'monitor 50 0 0 30 csv pressure', 'monitor', 'pressure', '--format', 'csv')
        peer.sendall(b'ERR Start sharing in Shellcase > Access > Sensors.\n')
        peer.close()
        out, err = child.communicate(timeout=3)
        self.assertFalse(out)
        self.assertIn(b'Start sharing', err)
        self.assertEqual(1, child.returncode)

    def test_invalid_requests_never_connect(self):
        for args in ('start', 'list pressure', 'info', 'read', 'read a b', 'read a --hz 2',
                     'read a --format ndjson', 'read a --timeout 301', 'monitor', 'monitor a a',
                     'monitor a b c d e f g h i', 'monitor a --count 0', 'monitor a --count 2 --count 1',
                     'monitor a --hz 1001', 'monitor a --hz 0', 'monitor a --duration 86401',
                     'monitor a --timeout 0', 'monitor a --format xml', 'info ' + 'x'*64, 'info bad_id'):
            with self.subTest(args=args):
                child = self.launch(*args.split())
                child.communicate(timeout=3)
                self.assertEqual(2, child.returncode)
