"""Bridge protocol tests. The binary payloads are synthetic."""
import struct
from device_client import DeviceClientTest


class CameraClientTest(DeviceClientTest):
    command = 'shellcase-camera'
    variable = 'SHELLCASE_CAMERA_SOCKET'

    def test_metadata(self):
        for command in ('list', 'status', 'info physical-5'):
            child, peer = self.request(command.encode(), *command.split())
            peer.sendall(b'OK\n{}\n')
            peer.close()
            self.assertEqual((b'{}\n', b''), child.communicate(timeout=3))
            self.assertEqual(0, child.returncode)

    def test_binary_capture_and_settings(self):
        for args, wire in [
            ('capture rear', b'capture rear - - - - - - -'),
            ('capture rear --zoom 3 --iso 200 --exposure-ms 20 --format dng', b'capture rear dng - 3 200 20 - -'),
            ('capture front --size 640x480 --focus 0 --format jpeg --wb daylight',
             b'capture front jpeg 640x480 - - - 0 daylight')
        ]:
            child, peer = self.request(wire, *args.split())
            data = bytes(range(256)) * 144
            peer.sendall(b'OK\n' + struct.pack('!I', len(data)) + data)
            peer.close()
            self.assertEqual((data, b''), child.communicate(timeout=3))
            self.assertEqual(0, child.returncode)

    def test_denial_and_incomplete_photo_fail(self):
        for reply, out in [(b'ERR Sharing off\n', b''), (b'OK\n\x00\x00', b''),
                           (b'OK\n\x00\x00\x00\x05abc', b'abc')]:
            child, peer = self.request(b'capture rear - - - - - - -', 'capture', 'rear')
            peer.sendall(reply)
            peer.close()
            stdout, stderr = child.communicate(timeout=3)
            self.assertEqual(out, stdout)
            self.assertTrue(stderr)
            self.assertEqual(1, child.returncode)

    def test_invalid_args(self):
        for args in ('start', 'list rear', 'info', 'capture', 'capture rear --iso 200',
                     'capture rear --focus -1', 'capture rear --format png', 'capture rear --zoom nan',
                     'capture rear --zoom 1 --zoom 2', 'capture rear --size 100x0', 'capture rear --wb'):
            child = self.launch(*args.split())
            child.communicate(timeout=3)
            self.assertEqual(2, child.returncode)


class ScreenClientTest(DeviceClientTest):
    command = 'shellcase-open'
    variable = 'SHELLCASE_SCREEN_SOCKET'

    def test_screen_names_only(self):
        for args, wire in [([], b'host'), (['--list'], b'list'), (['camera'], b'camera'), (['gps'], b'gps')]:
            child, peer = self.request(wire, *args)
            peer.sendall(b'OK\n{"result":"notified"}\n')
            peer.close()
            self.assertEqual((b'{"result":"notified"}\n', b''), child.communicate(timeout=3))
            self.assertEqual(0, child.returncode)
        for args in (['intent://settings'], ['camera\nextra'], ['camera', 'start'], ['--force']):
            child = self.launch(*args)
            child.communicate(timeout=3)
            self.assertEqual(2, child.returncode)
