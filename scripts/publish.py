"""Publish an already signed APK through a verified, resumable GitHub draft."""
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile

from apk import checksum


def gh(*args):
    return subprocess.check_output(["gh", *args], text=True)


def git(*args):
    return subprocess.check_output(["git", *args], text=True).strip()


def assets(folder, tag):
    apk = folder / f"shellcase-{tag}-arm64.apk"
    sums = folder / "SHA256SUMS"
    files = [apk, sums]
    if set(folder.iterdir()) != set(files) or any(p.is_symlink() or not p.is_file() for p in files):
        raise ValueError("Expected only the signed APK and SHA256SUMS")
    digest = checksum(apk)
    if sums.read_bytes() != f"{digest}  {apk.name}\n".encode():
        raise ValueError("Signed APK checksum mismatch")
    return files, {apk.name: "sha256:" + digest, sums.name: "sha256:" + checksum(sums)}


def publish(repo, tag, notes, folder):
    if not re.fullmatch(r"v[0-9]+\.[0-9]+\.[0-9]+", tag):
        raise ValueError("Expected a version tag")
    if not notes.strip() or notes.startswith("**Rehearsal"):
        raise ValueError("Expected final release notes")
    files, expected = assets(folder, tag)
    tag_id = git("rev-parse", "refs/tags/" + tag)
    marker = f"<!-- shellcase-release {tag_id} -->"
    endpoint = f"repos/{repo}/releases"

    def check_remote():
        ref = json.loads(gh("api", f"repos/{repo}/git/ref/tags/{tag}"))["object"]
        if ref["type"] != "tag" or ref["sha"] != tag_id:
            raise ValueError("Remote annotated tag changed")

    def get_release():
        # The by-tag endpoint only returns published releases. Include private drafts.
        pages = json.loads(gh("api", "--paginate", "--slurp", endpoint + "?per_page=100"))
        matches = [r for page in pages for r in page if r["tag_name"] == tag]
        if len(matches) > 1:
            raise ValueError("Multiple releases for this tag")
        return matches[0] if matches else None

    def check_draft(release):
        if not release or not release["draft"] or not (release["body"] or "").startswith(marker):
            raise ValueError("Expected a Shellcase draft for this exact tag")

    check_remote()
    release = get_release()
    if release and not release["draft"]:
        print(f"{tag} already published. Leaving it unchanged.")
        return
    body = marker + "\n\n" + notes
    if not release:
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp, "notes.md")
            path.write_text(body)
            gh("release", "create", tag, "--repo", repo, "--draft", "--verify-tag",
               "--title", f"Shellcase {tag}", "--notes-file", path)
        release = get_release()
    check_draft(release)
    release_id = release["id"]
    gh("release", "upload", tag, "--repo", repo, "--clobber", *map(str, files))
    draft = json.loads(gh("api", f"{endpoint}/{release_id}"))
    check_draft(draft)
    if draft["tag_name"] != tag or len(draft["assets"]) != len(expected) or {
        a["name"]: a["digest"] for a in draft["assets"] if a["state"] == "uploaded"
    } != expected:
        raise ValueError("Draft assets do not match the verified build")
    check_remote()
    gh("api", "--method", "PATCH", f"{endpoint}/{release_id}",
       "-F", "draft=false", "-f", "body=" + body)
    print(f"Published {tag} with verified SHA-256 digests")


def main():
    if os.environ.get("GITHUB_EVENT_NAME") != "push" or os.environ.get("GITHUB_REF_TYPE") != "tag":
        raise ValueError("Publishing requires a tag push")
    tag = os.environ["GITHUB_REF_NAME"]
    subprocess.run(["./scripts/release", "check", tag], check=True)
    notes = subprocess.check_output(["./scripts/release", "notes"], text=True)
    publish(os.environ["GITHUB_REPOSITORY"], tag, notes, Path("build/signed"))


if __name__ == "__main__":
    try:
        main()
    except (ValueError, KeyError, OSError, subprocess.CalledProcessError) as error:
        sys.exit(f"Release failed: {error}")
