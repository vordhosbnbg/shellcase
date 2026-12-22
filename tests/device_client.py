"""Run a real Ubuntu bridge client against a local socket standing in for Android."""
import os
from pathlib import Path
import socket
import subprocess
import tempfile
import unittest
import uuid


ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / 'android/src/main/assets'


class DeviceClientTest(unittest.TestCase):
    command: str
    variable: str

    @classmethod
    def setUpClass(cls):
        temp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(temp.cleanup)
        cls.home = Path(temp.name)
        cls.client = cls.home / '.shellcase/bin' / cls.command
        cls.client.parent.mkdir(parents=True)
        subprocess.run(['cc', '-std=gnu11', '-Wall', '-Wextra', '-Werror', '-O2',
                        ROOT / 'android/src/main/c' / (cls.command + '.c'), '-o', cls.client], check=True)

    def setUp(self):
        self.name = 'sc-' + uuid.uuid4().hex
        self.listener = socket.socket(socket.AF_UNIX)
        self.addCleanup(self.listener.close)
        self.listener.bind('\0' + self.name)
        self.listener.listen()
        self.listener.settimeout(4)

    def launch(self, *args):
        env = dict(os.environ, SHELLCASE_HOME=str(self.home))
        env[self.variable] = self.name
        child = subprocess.Popen(['bash', ASSETS / 'shellcase', self.command, *args],
                                 env=env, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        self.addCleanup(child.communicate)
        self.addCleanup(child.kill)
        return child

    def request(self, expected, *args):
        child = self.launch(*args)
        peer, _ = self.listener.accept()
        self.addCleanup(peer.close)
        peer.settimeout(3)
        # Leave any payload following the request line for the test to read.
        with peer.makefile('rb', buffering=0) as command:
            self.assertEqual(expected + b'\n', command.readline())
        return child, peer
