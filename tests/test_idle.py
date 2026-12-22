"""Disposable regression fixtures for the pinned T3 server. No real provider or account."""
from contextlib import closing, redirect_stdout
import io
import os
from pathlib import Path
import runpy
import sys
import tempfile
from types import SimpleNamespace
import unittest


BENCH = runpy.run_path(str(Path(__file__).resolve().parents[1] / "scripts/bench-idle.py"))


@unittest.skipUnless(sys.platform == "linux", "benchmark uses Linux inotify and /proc")
class IdleTest(unittest.TestCase):
    def test_open_counter_tracks_the_name_across_replacement(self):
        with tempfile.TemporaryDirectory() as root:
            cache = Path(root) / "models_cache.json"
            other = cache.with_suffix(".tmp")
            cache.write_text("before")
            with closing(BENCH["CacheOpens"](cache)) as opens:
                cache.read_bytes()
                cache.read_bytes()
                other.write_text("after")
                other.replace(cache)
                cache.read_bytes()
                self.assertEqual(opens.read(), 3)
                self.assertEqual(opens.read(), 3)

    @unittest.skipUnless(os.environ.get("SHELLCASE_TEST_T3"), "set SHELLCASE_TEST_T3")
    def test_provider_rechecks_models_only_when_a_fresh_stamp_arrives(self):
        # The fixture initially has a stale stamp. Change it after the first model/list reply.
        update = '''
    if method == "model/list" and not globals().get("changed"):
        import time
        from pathlib import Path
        changed = True
        cache = Path(home) / "models_cache.json"
        old = cache.stat()
        text = cache.read_text().replace("2020-01", "2090-01")
        time.sleep(0.45)
        if mode == "partial":
            cache.unlink()
            time.sleep(0.25)
            cache.write_text("{")
            time.sleep(0.35)
        target = cache.with_suffix(".tmp") if mode == "atomic" else cache
        target.write_text(text)
        os.utime(target, ns=(old.st_atime_ns, old.st_mtime_ns))
        if mode == "atomic":
            target.replace(cache)
'''
        args = SimpleNamespace(t3=os.environ["SHELLCASE_TEST_T3"], connected=False, profile="balanced",
                               warm=10, seconds=1, intervals=[30], branch_burst=0)
        for mode in ("unchanged", "in-place", "atomic", "partial"):
            with self.subTest(mode=mode), tempfile.TemporaryDirectory() as root:
                cli = BENCH["CODEX"]
                if mode != "unchanged":
                    cli += f"    mode = {mode!r}\n" + update
                with redirect_stdout(io.StringIO()):
                    BENCH["run"](args, Path(root).resolve(), cli)
                calls = (Path(root) / "calls").read_text().splitlines()
                self.assertEqual(calls.count("initialize"), 1)
                self.assertEqual(calls.count("model/list"), 1 if mode == "unchanged" else 2)
