"""The aggregate status bridge only supports discovery."""
from device_client import DeviceClientTest


class AccessClientTest(DeviceClientTest):
    command = 'shellcase-access'
    variable = 'SHELLCASE_ACCESS_SOCKET'

    def test_status(self):
        child, peer = self.request(b'status', 'status')
        data = b'{"active_count":1,"features":{"wifi":{"mode":"enabled","active":true}}}\n'
        peer.sendall(b'OK\n' + data)
        peer.close()
        self.assertEqual((data, b''), child.communicate(timeout=3))
        self.assertEqual(0, child.returncode)

    def test_invalid_requests_never_touch_the_socket(self):
        for args in ([], ['start'], ['stop'], ['enable', 'camera'], ['status', 'mic'], ['status\nstop']):
            child = self.launch(*args)
            child.communicate(timeout=3)
            self.assertEqual(2, child.returncode)

    def test_bridge_failure(self):
        child, peer = self.request(b'status', 'status')
        peer.sendall(b'ERR Access status unavailable.\n')
        peer.close()
        out, err = child.communicate(timeout=3)
        self.assertEqual((1, b''), (child.returncode, out))
        self.assertIn(b'Access status unavailable.', err)
