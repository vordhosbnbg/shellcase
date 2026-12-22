"""Exercise the Bluetooth client, including streaming and request validation."""
import socket

from device_client import DeviceClientTest


class BluetoothCommandTest(DeviceClientTest):
    command = 'shellcase-bt'
    variable = 'SHELLCASE_BT_SOCKET'

    def test_text_replies(self):
        for command, response in [
                ('status', b'supported=true access=false radio=unknown\n'),
                ('paired', b'1\tClassic\tpaired\tidle\tTerminal\n'),
                ('scan', b'2\tBLE\tnearby\tbusy\tSensor\n'),
                ('services 2', b'service\t180f\ncharacteristic\t2a19\tread,notify\n'),
                ('read 2 180f/2a19', b'64\n')]:
            child, peer = self.request(command.encode(), *command.split())
            peer.sendall(b'OK\n' + response)
            peer.close()
            self.assertEqual((response, b''), child.communicate(timeout=3))
            self.assertEqual(0, child.returncode)

    def test_subscription_preserves_first_event_and_reports_disconnect(self):
        child, peer = self.request(b'subscribe 3 2a19', 'subscribe', '3', '2a19')
        peer.sendall(b'OK\n0a\n01\nff\n')
        peer.close()
        out, err = child.communicate(timeout=3)
        self.assertEqual(b'0a\n01\nff\n', out)
        self.assertIn(b'Subscription ended', err)
        self.assertEqual(1, child.returncode)

    def test_custom_serial_service(self):
        child, peer = self.request(b'serial 7 1101', 'serial', '7', '1101')
        peer.sendall(b'OK\n\xff\x00')
        child.stdin.write(b'\x00\x80\r')
        child.stdin.flush()
        self.assertEqual(b'\x00\x80\r', peer.recv(3, socket.MSG_WAITALL))
        self.assertEqual((b'\xff\x00', b''), child.communicate(timeout=3))
        self.assertEqual(0, child.returncode)

    def test_denial_and_malformed_requests(self):
        child, peer = self.request(b'serial 1', 'serial', '1')
        peer.sendall(b'ERR Enable access in Shellcase > Access > Bluetooth.\n')
        peer.close()
        out, err = child.communicate(timeout=3)
        self.assertEqual((1, b''), (child.returncode, out))
        self.assertIn(b'Enable access in Shellcase', err)
        for args in [('read', '1'), ('subscribe', '0', 'abcd'), ('share', '1'), ('scan', 'now'),
                     ('serial', '2', '1101\nscan'), ('services', '-1'), ('read', '1', 'a' * 74)]:
            child = self.launch(*args)
            child.communicate(timeout=3)
            self.assertEqual(2, child.returncode)
