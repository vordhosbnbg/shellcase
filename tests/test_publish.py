"""Exercise draft publication against an in-memory GitHub API and disposable files."""
import contextlib
import hashlib
import io
import json
import os
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "scripts"))
import apk
import publish


class PublishTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.folder = Path(temp.name)
        self.apk = self.folder / "shellcase-v0.2.0-arm64.apk"
        self.apk.write_bytes(b"signed test package")
        apk.manifest(self.apk)
        self.remote = "a" * 40
        self.draft = None
        self.events = []
        self.failure = None

    def github(self, *args):
        endpoint = "repos/example/shellcase/releases"
        if args == ("api", "repos/example/shellcase/git/ref/tags/v0.2.0"):
            return json.dumps({"object": {"type": "tag", "sha": self.remote}})
        if args == ("api", "--paginate", "--slurp", endpoint + "?per_page=100"):
            return json.dumps([[], [self.draft] if self.draft else []])
        if args[:2] == ("release", "create"):
            self.assertIn("--draft", args)
            self.assertIn("--verify-tag", args)
            self.events.append("draft")
            self.draft = dict(draft=True, tag_name=args[2], id=42, body=Path(args[-1]).read_text())
        elif args[:2] == ("release", "upload"):
            self.assertTrue(self.draft["draft"])
            self.events.append("upload")
            self.draft["assets"] = [
                dict(name=p.name, state="uploaded", digest="sha256:" + hashlib.sha256(p.read_bytes()).hexdigest())
                for p in map(Path, args[-2:])
            ]
            if self.failure == "checksum":
                self.draft["assets"][0]["digest"] = "sha256:wrong"
            if self.failure == "tag":
                self.remote = "b" * 40
        elif args == ("api", endpoint + "/42"):
            return json.dumps(self.draft)
        elif args[:4] == ("api", "--method", "PATCH", endpoint + "/42"):
            self.assertIn("draft=false", args)
            self.events.append("publish")
            self.draft["draft"] = False
        else:
            self.fail(f"Unexpected GitHub command {args}")

    def run_release(self):
        with (patch.object(publish, "gh", self.github), patch.object(publish, "git", return_value="a" * 40),
              contextlib.redirect_stdout(io.StringIO())):
            publish.publish("example/shellcase", "v0.2.0", "Changes", self.folder)

    def test_digest_failure_leaves_draft_for_retry_and_published_release_is_untouched(self):
        self.failure = "checksum"
        with self.assertRaisesRegex(ValueError, "Draft assets"):
            self.run_release()
        self.assertTrue(self.draft["draft"])
        self.failure = None
        self.run_release()
        self.run_release()
        self.assertEqual(["draft", "upload", "upload", "publish"], self.events)

    def test_changed_tag_during_upload_prevents_publication(self):
        self.failure = "tag"
        with self.assertRaisesRegex(ValueError, "Remote annotated tag"):
            self.run_release()
        self.assertTrue(self.draft["draft"])
        with self.assertRaisesRegex(ValueError, "Remote annotated tag"):
            self.run_release()
        self.assertEqual(["draft", "upload"], self.events)

    def test_unrelated_draft_cannot_be_overwritten(self):
        self.draft = dict(draft=True, tag_name="v0.2.0", body="My manual draft")
        with self.assertRaisesRegex(ValueError, "Shellcase draft"):
            self.run_release()
        self.assertFalse(self.events)

    def test_wrong_local_files_never_reach_github(self):
        extra = self.folder / "unexpected.txt"
        extra.touch()
        with self.assertRaisesRegex(ValueError, "Expected only"):
            self.run_release()
        extra.unlink()
        self.apk.write_bytes(b"modified")
        with self.assertRaisesRegex(ValueError, "checksum"):
            self.run_release()
        self.assertFalse(self.events)

    def test_manual_runs_and_branch_pushes_cannot_publish(self):
        for event, ref in [("workflow_dispatch", "tag"), ("pull_request", "branch"), ("push", "branch")]:
            with patch.dict(os.environ, GITHUB_EVENT_NAME=event, GITHUB_REF_TYPE=ref):
                with self.assertRaisesRegex(ValueError, "tag push"):
                    publish.main()

    def test_signing_requires_one_matching_certificate(self):
        pin = "f" * 64
        signer = f"Signer #1 certificate SHA-256 digest: {pin}\n"
        with patch.dict(os.environ, ANDROID_HOME="/test"), patch.object(apk.subprocess, "check_output") as run:
            run.return_value = signer
            apk.verify_signature(self.apk, pin)
            with self.assertRaisesRegex(ValueError, "certificate"):
                apk.verify_signature(self.apk, "0" * 64)
            run.return_value += signer.replace("#1", "#2")
            with self.assertRaisesRegex(ValueError, "certificate"):
                apk.verify_signature(self.apk, pin)
