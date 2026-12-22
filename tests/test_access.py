"""The aggregate status bridge supports discovery and phone review."""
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

    def test_request_review(self):
        for feature in 'files usb bluetooth wifi cellular nfc gps sensors camera microphone'.split():
            child, peer = self.request(('request ' + feature).encode(), 'request', feature)
            peer.sendall(b'OK\n{"result":"notified"}\n')
            peer.close()
            self.assertEqual((b'{"result":"notified"}\n', b''), child.communicate(timeout=3))
            self.assertEqual(0, child.returncode)

    def test_invalid_requests_never_touch_the_socket(self):
        for args in ([], ['start'], ['stop'], ['enable', 'camera'], ['status', 'mic'], ['status\nstop'],
                     ['request'], ['request', 'access'], ['request', 'microphone', 'audio'],
                     ['request', 'gps\nstop'], ['request', 'host']):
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
