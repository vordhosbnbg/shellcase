"""Publish an already signed APK through a verified, resumable GitHub draft."""
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import time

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
        if release["tag_name"] != tag or release["draft"] is not True:
            raise ValueError(f"Expected an unpublished draft for {tag}")
        if not (release["body"] or "").startswith(marker):
            raise ValueError("Expected a Shellcase draft for this exact tag")

    def read_draft(release_id):
        current = json.loads(gh("api", f"{endpoint}/{release_id}"))
        check_draft(current)
        if current["id"] != release_id:
            raise ValueError("Draft release ID changed")
        return current

    def draft_assets(draft):
        by_name = {asset["name"]: asset for asset in draft["assets"]}
        if len(by_name) != len(draft["assets"]) or by_name.keys() - expected.keys():
            raise ValueError("Unexpected or duplicate draft assets")
        return by_name

    release = get_release()
    check_remote()
    if release and not release["draft"]:
        print(f"{tag} already published. Leaving it unchanged.")
        return
    body = marker + "\n\n" + notes
    if release:
        check_draft(release)
        release = read_draft(release["id"])
    else:
        # A new draft can be missing from the releases list. Use the creation
        # response throughout, including uploads, so nothing looks it up by tag.
        release = json.loads(gh(
            "api", "--method", "POST", endpoint, "-F", "draft=true",
            "-f", "tag_name=" + tag, "-f", "name=Shellcase " + tag, "-f", "body=" + body,
        ))
        check_draft(release)
    release_id = release["id"]
    print(f"Using draft {release_id} for {tag}", flush=True)
    upload_url = release["upload_url"].partition("{")[0]
    if upload_url.lower() != f"https://uploads.github.com/{endpoint}/{release_id}/assets".lower():
        raise ValueError("Unexpected upload URL for this draft")
    existing = draft_assets(release)
    for path in files:
        previous = existing.get(path.name)
        if previous:
            if previous["state"] == "uploaded" and previous.get("digest") == expected[path.name]:
                continue
            gh("api", "--method", "DELETE", f"{endpoint}/assets/{previous['id']}")
        media = "application/vnd.android.package-archive" if path.suffix == ".apk" else "application/octet-stream"
        gh("api", "--method", "POST", f"{upload_url}?name={path.name}", "-H", f"Content-Type: {media}",
           "--input", path)

    # GitHub may also take a moment to list an upload and its digest. Retry
    # only incomplete reads, never writes or a conflicting checksum.
    for delay in (0, 1, 2, 4, 8):
        if delay:
            time.sleep(delay)
        current = draft_assets(read_draft(release_id))
        verified = {}
        for name, asset in current.items():
            if asset.get("digest") and asset["digest"] != expected[name]:
                raise ValueError(f"Draft asset digest does not match the verified build: {name}")
            if asset["state"] == "uploaded" and asset.get("digest"):
                verified[name] = asset["digest"]
        if verified == expected:
            break
    else:
        raise ValueError("Timed out waiting for draft assets and digests. Rerun the publish job.")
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
