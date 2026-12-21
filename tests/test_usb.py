"""Exercise the USB client including descriptor passing and binary serial data."""
import array
import socket
import tempfile

from device_client import DeviceClientTest


class UsbCommandTest(DeviceClientTest):
    command = 'shellcase-usb'
    variable = 'SHELLCASE_USB_SOCKET'

    def test_list_and_denied(self):
        child, peer = self.request(b'LIST', 'list')
        peer.sendall(b'OK\nID\tVID:PID\tPORTS\tACCESS\n1\t2e8b:0603\t0\toff\n')
        peer.close()
        self.assertIn(b'2e8b:0603', child.communicate(timeout=3)[0])
        self.assertEqual(0, child.returncode)
        child, peer = self.request(b'OPEN 1', 'probe', '1')
        peer.sendall(b'ERR Share device 1 first.\n')
        self.assertIn(b'Share device 1 first.', child.communicate(timeout=3)[1])
        self.assertEqual(1, child.returncode)

    def test_descriptor_handoff_probe_and_exec(self):
        for command in [('probe', '1'), ('exec', '1', '--', 'python3', '-c',
                'import os,sys; print(os.read(int(os.environ["SHELLCASE_USB_FD"]), 2).hex(), sys.argv[1])',
                'two words')]:
            child, peer = self.request(b'OPEN 1', *command)
            with tempfile.TemporaryFile() as device:
                device.write(bytes.fromhex('12 01 00 02 00 00 00 40 8b 2e 03 06 00 00 00 00 00 01'))
                device.seek(0)
                peer.sendmsg([b'OK\n'], [(socket.SOL_SOCKET, socket.SCM_RIGHTS, array.array('i', [device.fileno()]))])
            peer.close()
            out, err = child.communicate(timeout=3)
            self.assertEqual((0, b''), (child.returncode, err))
            self.assertIn(b'2e8b:0603' if command[0] == 'probe' else b'1201 two words', out)

    def test_serial_binary_stream(self):
        child, peer = self.request(b'SERIAL 3 2 9600', 'serial', '3', '--baud', '9600', '--port', '2')
        peer.sendall(b'OK\n\x00\xff\n')
        child.stdin.write(b'\x00\x80\r')
        child.stdin.flush()
        self.assertEqual(b'\x00\x80\r', peer.recv(3, socket.MSG_WAITALL))
        out, err = child.communicate(timeout=3)
        self.assertEqual((0, b'\x00\xff\n', b''), (child.returncode, out, err))

    def test_serial_disconnect_while_stdin_is_open(self):
        child, peer = self.request(b'SERIAL 3 0 115200', 'serial', '3')
        peer.sendall(b'OK\n')
        peer.close()
        self.assertEqual(1, child.wait(timeout=3))
        self.assertIn(b'Serial connection ended', child.communicate()[1])

    def test_no_fd_no_exec_and_no_bad_arguments(self):
        child, peer = self.request(b'OPEN 1', 'exec', '1', '--', 'echo', 'unsafe')
        peer.sendall(b'OK\n')
        out, err = child.communicate(timeout=3)
        self.assertEqual((1, b''), (child.returncode, out))
        self.assertIn(b'descriptor', err)
        for args in [('serial', '1', '--baud', '0'), ('serial', '1', '--port', '-1'),
                     ('exec', '1'), ('probe', '1\nOPEN 2'), ('list', 'extra')]:
            child = self.launch(*args)
            child.communicate(timeout=3)
            self.assertEqual(2, child.returncode)
