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
        self.list_reads = 0
        self.delayed_reads = 0
        self.sleep = self.enterContext(patch.object(publish.time, "sleep"))

    def github(self, *args):
        endpoint = "repos/example/shellcase/releases"
        upload = f"https://uploads.github.com/{endpoint}/42/assets"
        if args == ("api", "repos/example/shellcase/git/ref/tags/v0.2.0"):
            return json.dumps({"object": {"type": "tag", "sha": self.remote}})
        if args == ("api", "--paginate", "--slurp", endpoint + "?per_page=100"):
            self.list_reads += 1
            if self.failure == "stale list":
                return json.dumps([[]])
            return json.dumps([[], [self.draft] if self.draft else []])
        if args[:4] == ("api", "--method", "POST", endpoint):
            self.assertIsNone(self.draft)
            self.assertIn("draft=true", args)
            self.assertIn("tag_name=v0.2.0", args)
            self.events.append("draft")
            body = next(field[5:] for field in args if field.startswith("body="))
            self.draft = dict(draft=True, tag_name="v0.2.0", id=42, body=body, assets=[],
                              upload_url=upload + "{?name,label}")
            if self.failure == "wrong tag":
                self.draft["tag_name"] = "v0.1.0"
            if self.failure == "wrong url":
                self.draft["upload_url"] = upload.replace("/42/", "/43/")
            return json.dumps(self.draft)
        if args[:3] == ("api", "--method", "DELETE"):
            self.assertTrue(self.draft["draft"])
            self.assertEqual(endpoint + "/assets/1", args[3])
            self.events.append("delete")
            self.draft["assets"] = [a for a in self.draft["assets"] if a["id"] != 1]
            return ""
        if args[:3] == ("api", "--method", "POST"):
            path = Path(args[args.index("--input") + 1])
            self.assertEqual(upload + "?name=" + path.name, args[3])
            self.assertTrue(self.draft["draft"])
            self.assertNotIn(path.name, [a["name"] for a in self.draft["assets"]])
            if self.failure == "interrupted" and path.name == "SHA256SUMS":
                raise ConnectionError("Interrupted upload")
            self.events.append(path.name)
            asset = dict(id=1 if path == self.apk else 2, name=path.name, state="uploaded",
                         digest="sha256:" + hashlib.sha256(path.read_bytes()).hexdigest())
            if self.failure == "checksum" and path == self.apk:
                asset["digest"] = "sha256:wrong"
            self.draft["assets"].append(asset)
            if self.failure == "tag":
                self.remote = "b" * 40
            return json.dumps(asset)
        if args == ("api", endpoint + "/42"):
            if self.delayed_reads:
                self.delayed_reads -= 1
                assets = [] if self.delayed_reads else [dict(a, digest=None) for a in self.draft["assets"]]
                return json.dumps(dict(self.draft, assets=assets))
            if self.failure == "manual edit":
                return json.dumps(dict(self.draft, body="My manual draft"))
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

    def test_creation_response_identifies_draft_even_with_stale_release_list(self):
        self.failure = "stale list"
        self.delayed_reads = 2
        self.run_release()
        self.assertEqual(1, self.list_reads)
        self.assertEqual(2, self.sleep.call_count)
        self.assertEqual(["draft", self.apk.name, "SHA256SUMS", "publish"], self.events)
        self.assertFalse(self.draft["draft"])

    def test_missing_assets_time_out_and_resume_without_reuploading(self):
        self.delayed_reads = 10
        with self.assertRaisesRegex(ValueError, "Timed out"):
            self.run_release()
        self.assertTrue(self.draft["draft"])
        self.assertEqual(4, self.sleep.call_count)
        self.delayed_reads = 0
        self.run_release()
        self.assertEqual(["draft", self.apk.name, "SHA256SUMS", "publish"], self.events)

    def test_interrupted_upload_resumes_only_the_missing_file(self):
        self.failure = "interrupted"
        with self.assertRaises(ConnectionError):
            self.run_release()
        self.assertEqual(["draft", self.apk.name], self.events)
        self.failure = None
        self.run_release()
        self.assertEqual(["draft", self.apk.name, "SHA256SUMS", "publish"], self.events)

    def test_unexpected_asset_stops_resume_before_any_replacement(self):
        self.failure = "checksum"
        with self.assertRaisesRegex(ValueError, "Draft asset digest"):
            self.run_release()
        self.draft["assets"].append(dict(name="manual.txt"))
        with self.assertRaisesRegex(ValueError, "Unexpected or duplicate"):
            self.run_release()
        self.assertEqual(["draft", self.apk.name, "SHA256SUMS"], self.events)

    def test_mismatched_creation_response_never_receives_uploads(self):
        for failure, message in [("wrong tag", "unpublished draft"), ("wrong url", "upload URL")]:
            with self.subTest(failure=failure):
                self.draft = None
                self.events.clear()
                self.failure = failure
                with self.assertRaisesRegex(ValueError, message):
                    self.run_release()
                self.assertEqual(["draft"], self.events)

    def test_changed_draft_marker_stops_publication_without_retry(self):
        self.failure = "manual edit"
        with self.assertRaisesRegex(ValueError, "Shellcase draft"):
            self.run_release()
        self.assertTrue(self.draft["draft"])
        self.sleep.assert_not_called()

    def test_digest_failure_leaves_draft_for_retry_and_published_release_is_untouched(self):
        self.failure = "checksum"
        with self.assertRaisesRegex(ValueError, "Draft asset digest"):
            self.run_release()
        self.assertTrue(self.draft["draft"])
        self.sleep.assert_not_called()
        self.failure = None
        self.run_release()
        self.run_release()
        self.assertEqual(["draft", self.apk.name, "SHA256SUMS", "delete", self.apk.name, "publish"], self.events)

    def test_changed_tag_during_upload_prevents_publication(self):
        self.failure = "tag"
        with self.assertRaisesRegex(ValueError, "Remote annotated tag"):
            self.run_release()
        self.assertTrue(self.draft["draft"])
        with self.assertRaisesRegex(ValueError, "Remote annotated tag"):
            self.run_release()
        self.assertEqual(["draft", self.apk.name, "SHA256SUMS"], self.events)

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
