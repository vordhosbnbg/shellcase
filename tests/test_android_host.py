"""Check the exact commands shipped as Shellcase assets without a phone or account."""
from contextlib import closing, contextmanager
import json
import os
from pathlib import Path
import runpy
import select
import shutil
import signal
import socket
import subprocess
import tempfile
import time
import unittest
import urllib.error
import urllib.request


SCRIPTS = Path(__file__).resolve().parents[1] / 'scripts'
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

    def test_phone_name_is_passed_as_data(self):
        name = "Alex's phone 📱 $(echo wrong)"
        self.env['SHELLCASE_PHONE_NAME'] = name
        self.assertEqual(name, self.invoke('run', 'printf "%s" "$T3CODE_ENVIRONMENT_LABEL"'))

    def test_harnesses_share_the_server_path_and_keep_accounts_outside_packages(self):
        for name in ('node/bin/node', 'claude/claude', 'antigravity/agy', 'codex/bin/codex'):
            self.stub(name)
        paths = self.invoke('run', 'command -v claude agy codex node && echo "$CLAUDE_CONFIG_DIR"')
        self.assertEqual(paths.splitlines(), [
            str(self.store / name) for name in (
                'claude/claude', 'antigravity/agy', 'codex/bin/codex', 'node/bin/node', 'claude-home'
            )
        ])
        for name in ('node', 'claude', 'antigravity'):
            self.assertEqual(self.invoke(name, str(self.store / name)), '--version')
        self.assertEqual('logout', self.invoke('codex-logout'))
        for action in ('provider-login', 'provider-check', 'provider-logout'):
            for tool in ('claude', 'antigravity'):
                self.assertEqual(subprocess.check_output(
                    [*self.launch, action, tool, '39853'], env=self.env, text=True
                ).splitlines(), [str(self.home / 'provider.mjs'), action, tool, '39853'])

    @unittest.skipUnless(os.environ.get('SHELLCASE_TEST_CODEX'), 'set SHELLCASE_TEST_CODEX')
    def test_codex_logout_only_clears_the_private_file_login(self):
        binary = self.store / 'codex/bin/codex'
        binary.parent.mkdir(parents=True)
        binary.symlink_to(Path(os.environ['SHELLCASE_TEST_CODEX']).resolve(strict=True))
        account = self.store / 'codex-home'
        account.mkdir()
        (account / 'config.toml').write_text('cli_auth_credentials_store = "file"\n')
        (account / 'auth.json').write_text(json.dumps({'OPENAI_API_KEY': 'fixture-only'}))
        notes = account / 'AGENTS.md'
        notes.write_text('keep')
        self.invoke('check')
        self.invoke('codex-logout')
        self.assertFalse((account / 'auth.json').exists())
        self.assertEqual('keep', notes.read_text())
        self.assertTrue(binary.is_file())

    def test_server_bootstrap_before_and_after_codex(self):
        self.stub('t3/t3')
        self.assertEqual(self.invoke('serve', '39000').splitlines(),
                         ['serve', '--host', '127.0.0.1', '--port', '39000', '--no-browser'])
        self.stub('codex/bin/codex')
        self.stub('t3/python3')
        args = [str(self.home / 'cortex-runtime.py'), '--port', '39000']
        self.assertEqual(self.invoke('serve', '39000').splitlines(), args)
        (self.store / 'codex-home/models_cache.json').write_text('{"models":[]}')
        direct = args + ['--direct-tools', '--hosted-search']
        self.assertEqual(self.invoke('serve', '39000').splitlines(), direct)
        t3 = self.store / 't3/t3'
        t3.write_text('#!/bin/bash\necho "t3 v0.1.16"\n')
        self.assertEqual(self.invoke('serve', '39000').splitlines(), direct + ['--native-discovery'])
        self.env['MISE_OFFLINE'] = '1'
        self.assertEqual(self.invoke('serve', '39000').splitlines(), direct)
        del self.env['MISE_OFFLINE']
        t3.write_text('#!/bin/bash\necho "t3 v0.1.17"\n')
        self.assertEqual(self.invoke('serve', '39000').splitlines(), direct)

    @unittest.skipUnless(os.environ.get('SHELLCASE_TEST_T3'), 'set SHELLCASE_TEST_T3')
    def test_native_discovery_with_direct_tool_sessions(self):
        # Exercise the actual pinned T3 probe environment with an offline CLI.
        bench = runpy.run_path(str(SCRIPTS / 'bench-idle.py'))
        port = self.prepare_server()
        self.env['CORTEX_ROOT'] = os.environ.get('CORTEX_ROOT', str(self.home))
        shutil.copyfile(ASSETS / 'shellcase', self.home / 'shellcase')
        shutil.copyfile(SCRIPTS / 'cortex-runtime.py', self.home / 'cortex-runtime.py')
        cache = self.store / 'codex-home/models_cache.json'
        cache.parent.mkdir()
        cache.write_text(json.dumps({'fetched_at': '2020-01-01T00:00:00Z',
                                     'models': [{'slug': 'old'}], 'pad': 'x' * 669000}))
        cli = self.store / 'codex/bin/codex'
        cli.parent.mkdir(parents=True)
        cli.write_text(bench['CODEX'] + '''
    if method == 'model/list' and not globals().get('checked'):
        from pathlib import Path
        checked = True
        if not any(arg.startswith('model_catalog_json=') for arg in sys.argv):
            cache = Path(home) / 'models_cache.json'
            update = cache.with_suffix('.tmp')
            update.write_text(json.dumps({'fetched_at': '2090-01-01T00:00:00Z',
                                          'models': [{'slug': 'new'}]}))
            update.replace(cache)
''')
        cli.chmod(0o700)
        calls = self.home / 'calls'
        with closing(bench['CacheOpens'](cache)) as opens, self.server(port):
            for _ in range(100):
                if calls.exists() and calls.read_text().splitlines().count('model/list') == 2:
                    break
                time.sleep(0.1)
            self.assertEqual(calls.read_text().splitlines().count('model/list'), 2)
            self.assertIn(opens.read(), range(1, 7))
            wrapper, = (self.store / 'tmp').glob('provider-*/codex')
            self.assertFalse(list(wrapper.parent.glob('models*.json')))
            self.stub('codex/bin/codex')
            args = subprocess.check_output(
                [wrapper, 'app-server', '-c', 'thread_unload_delay_secs=0'],
                env=dict(self.env, CODEX_HOME=cache.parent, CODEX_INTERNAL_ORIGINATOR_OVERRIDE='T3 Code'),
                text=True, timeout=10).splitlines()
            self.assertIn('web_search=live', args)
            catalog, = [json.loads(a.split('=', 1)[1]) for a in args if a.startswith('model_catalog_json=')]
            self.assertEqual(json.loads(Path(catalog).read_text())['models'],
                             [{'slug': 'new', 'tool_mode': 'direct', 'use_responses_lite': False}])
            self.assertEqual(json.loads(cache.read_text())['models'], [{'slug': 'new'}])

    def test_connect_commands_share_the_private_home(self):
        self.stub('t3/t3')
        base = ['--base-dir', str(self.store / 't3-home')]
        self.assertEqual(self.invoke('link').splitlines(), ['connect', 'link', '--headless', *base])
        self.assertEqual(self.invoke('status').splitlines(), ['connect', 'status', *base, '--json'])
        self.assertEqual(self.invoke('logout').splitlines(), ['connect', 'logout', *base])
        for host in ('127.0.0.1', '192.168.1.5', '10.0.0.6'):
            url = f'http://{host}:39500'
            self.assertEqual(self.invoke('pair', url).splitlines(), [
                'auth', 'pairing', 'create', *base, '--ttl', '5m', '--label', 'Shellcase',
                '--base-url', url
            ])

    @contextmanager
    def provider_server(self):
        if not (os.environ.get('SHELLCASE_TEST_T3') and shutil.which('node')):
            self.skipTest('set SHELLCASE_TEST_T3 and install Node.js 22+')
        # Exercise the actual T3 auth RPC, including stream acknowledgements and callback
        # routing. Only the CLI is a fixture. No browser, real code, account or model is used.
        (self.store / 'node/bin').mkdir(parents=True)
        (self.store / 'node/bin/node').symlink_to(shutil.which('node'))
        shutil.copyfile(ASSETS / 'provider.mjs', self.home / 'provider.mjs')
        with self.server(self.prepare_server()) as (port, _):
            yield port

    def provider(self, action, tool, port):
        return subprocess.check_output(
            [*self.launch, action, tool, port], env=self.env, text=True, timeout=30
        ).strip()

    @contextmanager
    def claude_provider(self):
        (self.store / 'claude-home').mkdir(parents=True)
        binary = self.store / 'claude/claude'
        binary.parent.mkdir()
        binary.write_text('''#!/bin/bash
case "$1 $2" in
  "--version ") echo "2.1.337 (Claude Code)" ;;
  "auth login")
    echo $$ > "$CLAUDE_CONFIG_DIR/login-pid"
    echo 'https://claude.ai/test-shellcase'
    read -r code
    test "$code" = test-reply-only || exit 1
    touch "$CLAUDE_CONFIG_DIR/login-ok"
    ;;
  "auth status")
    test -f "$CLAUDE_CONFIG_DIR/login-ok" || exit 1
    echo '{"loggedIn":true}' ;;
  "auth logout")
    rm "$CLAUDE_CONFIG_DIR/login-ok" ;;
  *) exit 1 ;;
esac
''')
        binary.chmod(0o700)
        with self.provider_server() as port:
            with subprocess.Popen([*self.launch, 'provider-login', 'claude', port], env=self.env,
                                  text=True, stdin=subprocess.PIPE, stdout=subprocess.PIPE) as client:
                try:
                    self.assertTrue(select.select([client.stdout], [], [], 30)[0])
                    self.assertEqual('CODE https://claude.ai/test-shellcase\n', client.stdout.readline())
                    yield client, port
                finally:
                    if client.poll() is None:
                        client.kill()

    def test_t3_cancel_stops_the_provider_login(self):
        # Cortex can signal the helper twice, once explicitly and once on PTY close.
        with self.claude_provider() as (client, _):
            pid = int((self.store / 'claude-home/login-pid').read_text())
            client.send_signal(signal.SIGHUP)
            time.sleep(0.001)
            client.send_signal(signal.SIGHUP)
            self.assertEqual(1, client.wait(timeout=5))
            for _ in range(50):
                try:
                    os.kill(pid, 0)
                except ProcessLookupError:
                    return
                time.sleep(0.1)
            self.fail('T3 left the cancelled sign-in running')

    def test_t3_provider_login_with_a_disposable_claude_cli(self):
        with self.claude_provider() as (client, port):
            output, _ = client.communicate('test-reply-only\n', timeout=30)
            self.assertEqual(0, client.returncode)
            self.assertIn('Signed in.', output)
            self.assertNotIn('test-reply-only', output)
            self.assertTrue((self.store / 'claude-home/login-ok').exists())
            self.assertIn('not configured', self.provider('provider-logout', 'antigravity', port))
            self.assertIn('Disabled in T3', self.provider('provider-check', 'antigravity', port))
            self.assertEqual('Signed out.', self.provider('provider-logout', 'claude', port))
            self.assertFalse((self.store / 'claude-home/login-ok').exists())

    def test_t3_antigravity_logout_uses_acp(self):
        binary = self.store / 'antigravity/agy'
        binary.parent.mkdir(parents=True)
        binary.write_text('''#!/usr/bin/env python3
import json
from pathlib import Path
import sys

if '--version' in sys.argv:
    print('1.6.0')
    sys.exit()
for line in sys.stdin:
    message = json.loads(line)
    if 'id' not in message:
        continue
    reply = {'jsonrpc': '2.0', 'id': message['id']}
    if message['method'] == 'initialize':
        reply['result'] = {
            'protocolVersion': 1,
            'authMethods': [{'id': 'oauth-personal', 'name': 'Log in with Google'}],
            'agentCapabilities': {'auth': {'logout': {}}}
        }
    elif message['method'] == 'logout':
        marker = Path(__file__).with_name('logged-out')
        if marker.exists():
            reply['error'] = {'code': -32603, 'message': 'private provider error'}
        else:
            marker.touch()
            reply['result'] = {}
    else:
        reply['error'] = {'code': -32601, 'message': 'Unsupported'}
    print(json.dumps(reply), flush=True)
''')
        binary.chmod(0o700)
        settings = self.store / 't3-home/userdata/settings.json'
        settings.parent.mkdir(parents=True)
        settings.write_text(json.dumps({'providerInstances': {
            'antigravity': {'driver': 'antigravity', 'enabled': True}
        }}))
        with self.provider_server() as port:
            self.assertEqual('Signed out.', self.provider('provider-logout', 'antigravity', port))
            self.assertTrue(binary.with_name('logged-out').exists())
            with self.assertRaises(subprocess.CalledProcessError) as failure:
                self.provider('provider-logout', 'antigravity', port)
            self.assertIn('Could not complete', failure.exception.output)
            self.assertNotIn('private provider error', failure.exception.output)

    def prepare_server(self):
        (self.store / 't3').mkdir(parents=True)
        (self.store / 't3/t3').symlink_to(Path(os.environ['SHELLCASE_TEST_T3']).resolve(strict=True))
        with socket.socket() as sock:
            sock.bind(('127.0.0.1', 0))
            return str(sock.getsockname()[1])

    @contextmanager
    def server(self, port):
        address = 'http://127.0.0.1:' + port
        server = subprocess.Popen([*self.launch, 'serve', port], env=self.env,
                                  stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        try:
            for attempt in range(120):
                self.assertIsNone(server.poll(), 'T3 exited during startup')
                try:
                    with urllib.request.urlopen(address + '/.well-known/t3/environment', timeout=2) as r:
                        identity = json.load(r)['environmentId']
                    break
                except urllib.error.HTTPError as error:
                    error.close()
                    time.sleep(0.25)
                except OSError:
                    time.sleep(0.25)
            else:
                self.fail('T3 did not become ready')
            self.assertTrue(identity)
            yield port, identity
        finally:
            server.terminate()
            try:
                server.wait(timeout=10)
            except subprocess.TimeoutExpired:
                server.kill()
                server.wait()
                self.fail('T3 did not stop on SIGTERM')

    @unittest.skipUnless(os.environ.get('SHELLCASE_TEST_T3'), 'set SHELLCASE_TEST_T3')
    def test_connect_can_decline_link_and_logout_with_server_running(self):
        port = self.prepare_server()
        with self.server(port) as (_, identity):
            status = json.loads(self.invoke('status'))
            for key in ('desired', 'authenticated', 'linked', 'revoked'):
                self.assertIs(status[key], False)
            self.assertIsNone(status['reachability'])
            # A disposable home has no relay. Decline its installation before sign-in.
            if status['relayClient']['status'] == 'missing':
                declined = subprocess.run([*self.launch, 'link'], input='n\n', text=True,
                                          env=self.env, capture_output=True, timeout=30, check=True)
                self.assertTrue('setup cancelled' in declined.stdout)
                self.assertFalse(json.loads(self.invoke('status'))['desired'])
            self.invoke('logout')
            self.assertFalse(json.loads(self.invoke('status'))['linked'])
            with urllib.request.urlopen(f'http://127.0.0.1:{port}/.well-known/t3/environment', timeout=5) as r:
                self.assertEqual(identity, json.load(r)['environmentId'])

    @unittest.skipUnless(os.environ.get('SHELLCASE_TEST_T3'), 'set SHELLCASE_TEST_T3')
    def test_local_pair_and_restart(self):
        port = self.prepare_server()
        with self.server(port) as (_, identity):
            # Do not place the one-use token in failure reports.
            for host in ('127.0.0.1', '192.168.1.5', '10.0.0.6'):
                url = f'http://{host}:{port}'
                self.assertTrue(url + '/pair#token=' in self.invoke('pair', url))
        with self.server(port) as (_, restarted):
            self.assertTrue(restarted == identity, 'T3 identity changed')

    @unittest.skipUnless(os.environ.get('SHELLCASE_TEST_T3'), 'set SHELLCASE_TEST_T3')
    def test_t3_phone_label_respects_rename_and_reset(self):
        port = self.prepare_server()

        def label():
            with urllib.request.urlopen(f'http://127.0.0.1:{port}/.well-known/t3/environment', timeout=2) as r:
                return json.load(r)['label']

        self.env['SHELLCASE_PHONE_NAME'] = "Alex's phone 📱"
        with self.server(port) as (_, identity):
            self.assertEqual(label(), self.env['SHELLCASE_PHONE_NAME'])
        self.invoke('run', 't3 environment name "My custom name"')
        self.env['SHELLCASE_PHONE_NAME'] = 'Renamed phone'
        with self.server(port) as (_, renamed):
            self.assertEqual(identity, renamed)
            self.assertEqual('My custom name', label())
        self.invoke('run', 't3 environment name --reset')
        with self.server(port) as (_, reset):
            self.assertEqual(identity, reset)
            self.assertEqual('Renamed phone', label())
