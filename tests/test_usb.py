"""Exercise the actual Ubuntu command with a local stand-in for Android's USB host."""
import array
import os
from pathlib import Path
import socket
import subprocess
import tempfile
import unittest
import uuid


ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / 'android/src/main/assets'


class UsbCommandTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        temp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(temp.cleanup)
        cls.home = Path(temp.name)
        cls.client = cls.home / '.shellcase/bin/shellcase-usb'
        cls.client.parent.mkdir(parents=True)
        subprocess.run(['cc', '-std=gnu11', '-Wall', '-Wextra', '-Werror', '-O2',
                        ROOT / 'android/src/main/c/shellcase-usb.c', '-o', cls.client], check=True)

    def setUp(self):
        self.name = 'sc-' + uuid.uuid4().hex
        self.listener = socket.socket(socket.AF_UNIX)
        self.addCleanup(self.listener.close)
        self.listener.bind('\0' + self.name)
        self.listener.listen()
        self.listener.settimeout(4)

    def launch(self, *args):
        env = dict(os.environ, SHELLCASE_HOME=str(self.home), SHELLCASE_USB_SOCKET=self.name)
        child = subprocess.Popen(['bash', ASSETS / 'shellcase', 'shellcase-usb', *args],
                                 env=env, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        self.addCleanup(child.communicate)
        self.addCleanup(child.kill)
        return child

    def request(self, expected, *args):
        child = self.launch(*args)
        peer, _ = self.listener.accept()
        self.addCleanup(peer.close)
        peer.settimeout(3)
        with peer.makefile('rb') as command:
            self.assertEqual(expected + b'\n', command.readline())
        return child, peer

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
