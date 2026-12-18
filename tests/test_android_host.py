"""Check the exact commands shipped as Shellcase assets without a phone or account."""
import json
import os
from pathlib import Path
import socket
import subprocess
import tempfile
import time
import unittest
import urllib.request


ASSETS = Path(__file__).resolve().parents[1] / 'android/src/main/assets'


class AndroidHostTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory(prefix='shellcase test ')
        self.addCleanup(directory.cleanup)
        self.home = Path(directory.name)
        self.store = self.home / '.shellcase'
        self.env = dict(HOME=self.home, SHELLCASE_HOME=self.home, PATH=os.defpath)
        self.launch = ['bash', ASSETS / 'shellcase', 'bash', ASSETS / 'host.sh']

    def invoke(self, action, arg=''):
        return subprocess.check_output(
            [*self.launch, action, arg], env=self.env, text=True, timeout=30
        ).strip()

    def stub(self, name):
        binary = self.store / name
        binary.parent.mkdir(parents=True, exist_ok=True)
        binary.write_text('#!/bin/bash\nprintf "%s\\n" "$@"\n')
        binary.chmod(0o700)

    def test_workspace_and_state_survive_commands(self):
        self.invoke('run', 'echo OK > "lab file"')
        self.assertEqual(self.invoke('run', 'cat "lab file"'), 'OK')
        values = self.invoke('run', 'printf "%s\\n" "$PWD" "$CODEX_HOME" "$T3CODE_HOME"')
        self.assertEqual(values.splitlines(), [
            str(self.store / name) for name in ('workspace', 'codex-home', 't3-home')
        ])

    def test_server_bootstrap_before_and_after_codex(self):
        self.stub('t3/t3')
        self.assertEqual(self.invoke('serve', '39000').splitlines(),
                         ['serve', '--host', '127.0.0.1', '--port', '39000', '--no-browser'])
        self.stub('codex/bin/codex')
        self.stub('t3/python3')
        args = [str(self.home / 'cortex-runtime.py'), '--port', '39000']
        self.assertEqual(self.invoke('serve', '39000').splitlines(), args)
        (self.store / 'codex-home/models_cache.json').write_text('{"models":[]}')
        self.assertEqual(self.invoke('serve', '39000').splitlines(),
                         args + ['--direct-tools', '--hosted-search'])

    def test_connect_commands_share_the_private_home(self):
        self.stub('t3/t3')
        base = ['--base-dir', str(self.store / 't3-home')]
        self.assertEqual(self.invoke('link').splitlines(), ['connect', 'link', '--headless', *base])
        for action in ('status', 'logout'):
            self.assertEqual(self.invoke(action).splitlines(), ['connect', action, *base])
        self.assertEqual(self.invoke('pair', '39500').splitlines(), [
            'auth', 'pairing', 'create', *base, '--ttl', '5m', '--label', 'Shellcase',
            '--base-url', 'http://127.0.0.1:39500'
        ])

    @unittest.skipUnless(os.environ.get('SHELLCASE_TEST_T3'), 'set SHELLCASE_TEST_T3')
    def test_local_pair_and_restart(self):
        # Use a real local T3 CLI in a disposable, unpaired environment.
        (self.store / 't3').mkdir(parents=True)
        (self.store / 't3/t3').symlink_to(Path(os.environ['SHELLCASE_TEST_T3']).resolve(strict=True))
        with socket.socket() as sock:
            sock.bind(('127.0.0.1', 0))
            port = str(sock.getsockname()[1])
        address = 'http://127.0.0.1:' + port
        previous = None
        for _ in range(2):
            server = subprocess.Popen([*self.launch, 'serve', port], env=self.env,
                                      stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            try:
                for attempt in range(120):
                    self.assertIsNone(server.poll(), 'T3 exited during startup')
                    try:
                        with urllib.request.urlopen(address + '/.well-known/t3/environment', timeout=2) as r:
                            identity = json.load(r)['environmentId']
                        break
                    except OSError:
                        time.sleep(0.25)
                else:
                    self.fail('T3 did not become ready')
                self.assertTrue(identity)
                if previous is not None:
                    self.assertTrue(identity == previous, 'T3 identity changed')
                else:
                    # Do not place the one-use token in failure reports.
                    self.assertTrue(address + '/pair#token=' in self.invoke('pair', port))
                previous = identity
            finally:
                server.terminate()
                try:
                    server.wait(timeout=10)
                except subprocess.TimeoutExpired:
                    server.kill()
                    server.wait()
                    self.fail('T3 did not stop on SIGTERM')
