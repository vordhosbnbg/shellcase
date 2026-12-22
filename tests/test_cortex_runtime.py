"""Codex launcher regression tests. No account, phone, package mirror or model required."""

import json
import os
from pathlib import Path
import runpy
import socket
import subprocess
import sys
import tempfile
import threading
import unittest
from unittest.mock import Mock, patch


SCRIPT = str(Path(__file__).resolve().parents[1] / "scripts/cortex-runtime.py")
RUNTIME = runpy.run_path(SCRIPT)
PROXY = "http://127.0.0.1:39899"


class CortexRuntimeTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory(prefix="provider with spaces ")
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.wrapper = self.root / "codex"
        self.env = {"HOME": temp.name, "CODEX_HOME": temp.name, "PATH": os.defpath}

    def inspect_wrapper(self, **env):
        script = "import json, os, sys; print(json.dumps([dict(os.environ), sys.argv[1:]]))"
        command = [sys.executable, "-I", "-c", script, "-c", "a path with spaces"]
        RUNTIME["write_codex_wrapper"](self.wrapper, command, PROXY)
        output = subprocess.check_output(
            [self.wrapper, "app-server", "one argument"], env={**self.env, **env}, timeout=5
        )
        return json.loads(output)

    def test_only_the_provider_gets_the_dns_relay(self):
        env, args = self.inspect_wrapper(no_proxy="internal.example")
        self.assertEqual(env["HTTPS_PROXY"], PROXY)
        self.assertEqual(env["https_proxy"], PROXY)
        self.assertEqual(env["no_proxy"], "internal.example")
        self.assertEqual(args, [
            "-c", "a path with spaces",
            "-c", 'shell_environment_policy.set.HTTPS_PROXY=""',
            "-c", 'shell_environment_policy.set.https_proxy=""',
            "app-server", "one argument",
        ])

    def test_only_a_known_probe_can_skip_the_direct_catalog(self):
        RUNTIME["write_codex_wrapper"](self.wrapper, ["echo", "native"], PROXY,
                                        session_command=["echo", "direct"])
        probe = ["app-server", "-c", "thread_unload_delay_secs=0"]
        env = dict(self.env, MISE_OFFLINE="1", CODEX_INTERNAL_ORIGINATOR_OVERRIDE="T3 Code")
        for expected, args, extra in [
            ("native", probe, {}),
            ("direct", probe, {"MISE_OFFLINE": ""}),
            ("direct", probe, {"CODEX_INTERNAL_ORIGINATOR_OVERRIDE": "other"}),
            ("direct", [*probe, "--custom"], {}),
            ("direct", ["app-server", "-c", "thread_unload_delay_secs=10"], {}),
            ("direct", ["exec", "test"], {}),
            ("native", ["--version"], {}),
            ("native", ["app-server", "--help"], {}),
        ]:
            with self.subTest(args=args, extra=extra):
                result = subprocess.check_output([self.wrapper, *args], env={**env, **extra}, text=True)
                self.assertTrue(result.startswith(expected + " "))
                self.assertIn('shell_environment_policy.set.HTTPS_PROXY=""', result)
                self.assertTrue(result.endswith(" ".join(args) + "\n"))

    def test_partial_or_missing_cache_has_one_bounded_retry(self):
        cache = Mock()
        valid = '{"models":[{"slug":"new"}]}'
        with patch("time.sleep") as sleep:
            cache.read_text.side_effect = ["{", valid]
            self.assertEqual(RUNTIME["read_models"](cache), [{"slug": "new"}])
            sleep.assert_called_once_with(0.1)
            cache.read_text.side_effect = [FileNotFoundError(), '{"models":[]}']
            with self.assertRaisesRegex(SystemExit, "Refresh providers"):
                RUNTIME["read_models"](cache)
            self.assertEqual(cache.read_text.call_count, 4)

    def test_session_catalog_tracks_replacement_and_isolated_homes(self):
        cli = self.root / "fixture"
        cli.write_text('#!/bin/bash\nprintf "%s\\n" "$@"\n')
        cli.chmod(0o700)

        def launch(home, slug):
            cache = home / "models_cache.json"
            updated = cache.with_suffix(".tmp")
            updated.write_text(json.dumps({"models": [{"slug": slug}]}))
            updated.replace(cache)
            args = subprocess.check_output(
                [sys.executable, "-I", SCRIPT, "--launch-session", self.root, "1", cli, "app-server"],
                env=dict(self.env, CODEX_HOME=home), text=True, timeout=10).splitlines()
            self.assertEqual(args[-1], "app-server")
            self.assertIn("features.standalone_web_search=false", args)
            path = Path(json.loads(args[-2].split("=", 1)[1]))
            self.assertEqual(json.loads(path.read_text())["models"][0]["slug"], slug)
            self.assertEqual(json.loads(cache.read_text())["models"], [{"slug": slug}])
            return path

        first = launch(self.root, "old")
        self.assertEqual(first, launch(self.root, "new"))
        other = self.root / "secondary"
        other.mkdir()
        self.assertNotEqual(first, launch(other, "other"))
        self.assertEqual(json.loads(first.read_text())["models"][0]["slug"], "new")

    def test_existing_proxy_is_preserved_and_stays_out_of_arguments(self):
        for key in ("HTTPS_PROXY", "https_proxy"):
            with self.subTest(key=key):
                configured = "http://example.invalid:8123"
                env, args = self.inspect_wrapper(**{key: configured})
                self.assertEqual(env[key], configured)
                self.assertNotIn(PROXY, env.values())
                self.assertEqual(args, ["-c", "a path with spaces", "app-server", "one argument"])

    def test_relay_still_rejects_package_mirrors(self):
        with RUNTIME["Loopback"](("127.0.0.1", 0), RUNTIME["Tunnel"]) as server:
            worker = threading.Thread(target=server.handle_request, daemon=True)
            worker.start()
            with socket.create_connection(server.server_address, timeout=3) as client:
                client.sendall(b"CONNECT pypi.org:443 HTTP/1.1\r\n\r\n")
                self.assertTrue(client.recv(128).startswith(b"HTTP/1.1 403"))
            worker.join(3)

    @unittest.skipUnless(os.environ.get("SHELLCASE_TEST_CODEX"), "set SHELLCASE_TEST_CODEX")
    def test_codex_command_exec_preserves_other_shell_policies(self):
        binary = str(Path(os.environ["SHELLCASE_TEST_CODEX"]).resolve(strict=True))
        RUNTIME["write_codex_wrapper"](self.wrapper, [binary], PROXY)
        (self.root / "config.toml").write_text(
            '[shell_environment_policy]\nexclude = ["DROP_ME"]\n'
            '[shell_environment_policy.set]\nKEEP_ME = "ok"\n'
        )
        check = (
            "import os; "
            "assert os.environ['KEEP_ME'] == 'ok' and 'DROP_ME' not in os.environ; "
            "assert not os.getenv('HTTPS_PROXY') and not os.getenv('https_proxy')"
        )
        requests = [
            dict(id=1, method="initialize", params=dict(clientInfo=dict(name="shellcase", version="1"))),
            dict(method="initialized", params={}),
            dict(id=2, method="command/exec", params=dict(
                command=[sys.executable, "-I", "-c", check],
                sandboxPolicy=dict(type="externalSandbox", networkAccess="enabled"),
                timeoutMs=5000,
            )),
        ]
        # Keep stdin open until command/exec completes. EOF shuts down the server.
        with subprocess.Popen(
            [self.wrapper, "app-server"], cwd=self.root, env=dict(self.env, DROP_ME="test"),
            stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True,
        ) as server:
            timeout = threading.Timer(20, server.kill)
            timeout.start()
            try:
                for request in requests:
                    server.stdin.write(json.dumps(request) + "\n")
                    server.stdin.flush()
                    if "id" in request:
                        for line in server.stdout:
                            reply = json.loads(line)
                            if reply.get("id") == request["id"]:
                                self.assertIn("result", reply)
                                break
                        else:
                            self.fail(f"No response to {request['method']}")
                self.assertEqual(reply["result"]["exitCode"], 0, reply)
            finally:
                server.terminate()
                timeout.cancel()


if __name__ == "__main__":
    unittest.main()
