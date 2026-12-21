"""Exercise the status probe in a temporary home without contacting a DNS server."""
import os
from pathlib import Path
import subprocess
import tempfile
import unittest


PROBE = Path(__file__).resolve().parents[1] / 'android/src/main/assets/ubuntu-info.sh'


class UbuntuProbeTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory(prefix='Ubuntu fixture ')
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.home = self.root / 'home'
        self.home.mkdir()
        (self.home / '.bashrc').write_text('exit 1\n')
        (self.home / '.profile').write_text('exit 1\n')
        (self.root / 'etc').mkdir()
        (self.root / 'etc/os-release').write_text('PRETTY_NAME="Ubuntu 26.04.1 LTS"\n')
        (self.root / 'etc/resolv.conf').write_text('nameserver 10.1.0.1\n')
        (self.root / 'usr/bin').mkdir(parents=True)
        listing = self.root / 'usr/bin/ls'
        listing.write_text('''#!/bin/bash
echo private-entry
echo private-error >&2
[[ "$1" == -1U && "$2" == -- && "$3" == /system/ ]]
''')
        listing.chmod(0o700)
        for tool, args in [('apt-get', '--version'), ('dpkg-query', '-W bash'),
                           ('getent', 'ahosts ports.ubuntu.com')]:
            stub = self.root / 'usr/bin' / tool
            stub.write_text(f'#!/bin/bash\necho {tool} >> "$HOME/calls"\n[[ "$*" == "{args}" ]]\n')
            stub.chmod(0o700)

    def invoke(self, mode):
        # Substitute the guest filesystem in the packaged Bash source, including absolute tool paths.
        script = PROBE.read_text().replace('/etc/', './etc/').replace('/usr/', './usr/')
        return subprocess.check_output(
            ['bash', '--noprofile', '--norc', '-c', script, 'ubuntu-info', mode], cwd=self.root,
            env=dict(HOME=str(self.home), PATH=os.defpath), text=True, timeout=5, stderr=subprocess.STDOUT
        ).splitlines()

    def test_dashboard_uses_only_local_information(self):
        out = self.invoke('info')
        self.assertIn('release="Ubuntu 26.04.1 LTS"', out)
        self.assertIn('dns=10.1.0.1', out)
        self.assertIn('ubuntu=done', out)
        self.assertNotIn('diagnostics=done', out)
        self.assertFalse((self.home / 'calls').exists())
        self.assertFalse((self.home / '.shellcase').exists())

    def test_only_successful_directory_listings_count_and_names_are_discarded(self):
        out = self.invoke('info')
        self.assertEqual(['accessible=/system'], [line for line in out if line.startswith('accessible=')])
        self.assertNotIn('private-entry', out)
        self.assertNotIn('private-error', out)

    def test_diagnostics_query_tools_and_check_existing_workspace(self):
        workspace = self.home / '.shellcase/workspace'
        workspace.mkdir(parents=True)
        out = self.invoke('diagnostics')
        for field in ('packages=ok', 'workspace=ok', 'lookup=ok', 'diagnostics=done', 'ubuntu=done'):
            self.assertIn(field, out)
        self.assertEqual(['apt-get', 'dpkg-query', 'getent'], (self.home / 'calls').read_text().splitlines())
        self.assertEqual([], list(workspace.iterdir()))

    def test_missing_tools_and_workspace_produce_independent_failures(self):
        (self.root / 'usr/bin/getent').unlink()
        out = self.invoke('diagnostics')
        self.assertIn('packages=ok', out)
        self.assertNotIn('lookup=ok', out)
        self.assertNotIn('workspace=ok', out)
        self.assertIn('diagnostics=done', out)
        self.assertIn('ubuntu=done', out)
