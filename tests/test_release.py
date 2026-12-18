"""Run the real release command in disposable local Git repositories."""
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


SCRIPT = Path(__file__).resolve().parents[1] / "scripts/release"


class ReleaseTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.env = {k: v for k, v in os.environ.items() if not k.startswith("GIT_")}
        self.env.update(GIT_CONFIG_NOSYSTEM="1", GIT_CONFIG_GLOBAL=os.devnull)
        self.git("init", "--quiet", "-b", "main")
        self.git("config", "user.name", "Shellcase test")
        self.git("config", "user.email", "test@example.invalid")
        (self.root / "scripts").mkdir()
        shutil.copy2(SCRIPT, self.root / "scripts/release")
        (self.root / "tests").mkdir()
        (self.root / "tests/test_candidate.py").write_text(
            "from pathlib import Path\n"
            "import unittest\n"
            "class CandidateTest(unittest.TestCase):\n"
            "    def test_version_bumped_before_build(self):\n"
            "        self.assertIn('versionCode=8', Path('version.properties').read_text())\n"
        )
        wrapper = self.root / "gradlew"
        wrapper.write_text('#!/bin/sh\nprintf "%s\\n" "$@" > .git/tasks\nexit "${TEST_EXIT:-0}"\n')
        wrapper.chmod(0o755)
        self.version = self.root / "version.properties"
        self.log = self.root / "CHANGELOG.md"
        self.version.write_text("versionName=0.3.2\nversionCode=7\n")
        self.log.write_text("# Changelog\n\n## Unreleased\n\n## 0.3.2 - 2026-01-01\n\n- Initial.\n")
        self.git("add", ".")
        self.git("commit", "-qm", "Initial")
        self.git("tag", "-a", "v0.3.2", "-m", "Initial")

    def git(self, *args):
        return subprocess.check_output(["git", *args], cwd=self.root, env=self.env, text=True).strip()

    def release(self, *args, error=None):
        p = subprocess.run(["./scripts/release", *args], cwd=self.root, env=self.env,
                           capture_output=True, text=True, timeout=30)
        if error:
            self.assertNotEqual(p.returncode, 0)
            self.assertIn(error, p.stderr)
        else:
            self.assertEqual(p.returncode, 0, p.stderr)
        return p.stdout

    def add_notes(self):
        self.log.write_text(self.log.read_text().replace("## Unreleased\n", "## Unreleased\n\n- New feature.\n"))
        self.git("commit", "-qam", "Add feature")

    def test_preview_and_release(self):
        self.add_notes()
        old = self.git("rev-parse", "HEAD")
        for bump, name in [("patch", "0.3.3"), ("minor", "0.4.0"), ("major", "1.0.0")]:
            self.assertIn(f"v{name} (Android versionCode 7 -> 8)", self.release(bump, "--dry-run"))
        self.assertEqual(self.git("rev-parse", "HEAD"), old)
        self.assertEqual(self.git("status", "--porcelain"), "")
        self.assertFalse((self.root / ".git/tasks").exists())
        self.release("minor")
        self.assertEqual(self.version.read_text(), "versionName=0.4.0\nversionCode=8\n")
        self.assertRegex(self.log.read_text(), r"## Unreleased\n\n## 0\.4\.0 - \d{4}-\d\d-\d\d\n\n- New feature\.\n\n## 0\.3\.2")
        self.assertIn(":android:lintDebug", (self.root / ".git/tasks").read_text())
        self.assertIn(":android:assembleRelease", (self.root / ".git/tasks").read_text())
        self.assertEqual(self.git("cat-file", "-t", "v0.4.0"), "tag")
        self.assertEqual(self.git("rev-parse", "v0.4.0^{}"), self.git("rev-parse", "HEAD"))
        self.assertEqual(self.git("rev-parse", "HEAD^"), old)
        self.release("check", "v0.4.0")
        self.assertIn("v0.4.1", self.release("patch", "--dry-run"))
        self.release("patch", error="Add release notes")

    def test_changelog_preview_and_published_notes(self):
        self.assertEqual("- Initial.\n", self.release("notes"))
        self.add_notes()
        self.release("notes", error="empty Unreleased")
        preview = self.release("notes", "--preview")
        self.assertIn("Rehearsal", preview)
        self.assertIn("- New feature.", preview)
        self.assertIn("compare/v0.3.2..." + self.git("rev-parse", "HEAD"), preview)
        self.assertEqual("v0.3.2", self.git("tag"))
        self.release("minor")
        notes = self.release("notes")
        self.assertIn("compare/v0.3.2...v0.4.0", notes)
        self.assertIn("- New feature.", notes)
        self.assertNotIn("- Initial.", notes)
        self.assertNotIn("Rehearsal", notes)

    def test_failed_validation_restores_metadata(self):
        self.add_notes()
        head = self.git("rev-parse", "HEAD")
        self.env["TEST_EXIT"] = "1"
        self.release("patch", error="gradlew")
        self.assertEqual(self.git("rev-parse", "HEAD"), head)
        self.assertEqual(self.git("tag"), "v0.3.2")
        self.assertEqual(self.git("status", "--porcelain"), "")

    def test_dirty_tree_and_duplicate_tag(self):
        self.add_notes()
        (self.root / "untracked").touch()
        self.release("patch", error="clean working tree")
        (self.root / "untracked").unlink()
        self.git("tag", "v0.3.3")
        self.release("patch", error="already exists")
        self.assertEqual(self.git("status", "--porcelain"), "")

    def test_tag_matches_version_and_commit(self):
        self.release("check", "v0.3.2")
        self.release("check", "v0.3.3", error="does not match")
        self.git("commit", "--allow-empty", "-qm", "Later commit")
        self.release("check", "v0.3.2", error="annotated tag on HEAD")

    def test_reject_lightweight_tag(self):
        self.git("tag", "-d", "v0.3.2")
        self.git("tag", "v0.3.2")
        self.release("check", "v0.3.2", error="annotated tag on HEAD")

    def test_reject_reused_version_code(self):
        self.version.write_text("versionName=0.3.3\nversionCode=7\n")
        self.log.write_text(self.log.read_text().replace("## 0.3.2", "## 0.3.3 - 2026-01-02\n\n- Fix.\n\n## 0.3.2"))
        self.git("commit", "-qam", "Bad release")
        self.git("tag", "-a", "v0.3.3", "-m", "Bad release")
        self.release("check", "v0.3.3", error="versionCode must exceed")
