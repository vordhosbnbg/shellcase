"""Inspect CI APKs and sign a verified release APK, without passing a key to Gradle."""
import argparse
import base64
import hashlib
import os
from pathlib import Path
import re
import secrets
import shutil
import subprocess
import sys
import tempfile
import zipfile


APP_ID = "com.vordhosbn.shellcase"
OUTPUT = Path("android/build/outputs/apk")
DEBUG = OUTPUT / "debug/android-debug.apk"
RELEASE = OUTPUT / "release/android-release-unsigned.apk"
ALIAS = "shellcase"


def tool(name):
    return Path(os.environ["ANDROID_HOME"]) / "build-tools/34.0.0" / name


def checksum(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def inspect_apk(apk, version, code, *, test=False):
    subprocess.run([tool("zipalign"), "-c", "4", apk], check=True)
    lines = subprocess.check_output([tool("aapt"), "dump", "badging", apk], text=True).splitlines()
    package = APP_ID + (".ci" if test else "")
    expected = f"package: name='{package}' versionCode='{code}' versionName='{version}' "
    if not lines or not lines[0].startswith(expected) or ("application-debuggable" in lines) != test:
        raise ValueError(f"Unexpected APK identity, version or debug flag in {apk}")
    if "native-code: 'arm64-v8a'" not in lines:
        raise ValueError("Expected an ARM64-only APK")
    with zipfile.ZipFile(apk) as archive:
        for entry in ("assets/Cortex-LICENSE.txt", "assets/bootstrap-arm64.tar.zst",
                      "assets/devpkgs-arm64.tar", "assets/runtimepkgs-arm64.tar",
                      "assets/shellcase-usb", "assets/shellcase-bt", "assets/shellcase-wifi", "assets/shellcase-cell",
                      "assets/shellcase-nfc", "assets/shellcase-gps", "assets/shellcase-sensors",
                      "assets/shellcase-camera", "assets/shellcase-mic", "assets/shellcase-access", "assets/shellcase-open",
                      "assets/usb-serial-for-android-LICENSE.txt",
                      "assets/libcortex-hook-arm64.so", "lib/arm64-v8a/libcortex-pty.so",
                      "lib/arm64-v8a/libcortex-exec.so"):
            if not archive.getinfo(entry).file_size:
                raise ValueError(f"Empty APK entry {entry}")
    print(f"Verified {package} {version} ({code})")


def verify_signature(apk, certificate=None):
    info = subprocess.check_output([tool("apksigner"), "verify", "--print-certs", apk], text=True)
    signers = re.findall(r"^Signer #\d+ certificate SHA-256 digest: ([0-9a-f]{64})$", info, re.M)
    if len(signers) != 1 or (certificate is not None and signers != [certificate]):
        raise ValueError("Unexpected APK signing certificate")


def manifest(apk):
    (apk.parent / "SHA256SUMS").write_text(f"{checksum(apk)}  {apk.name}\n")


def sign(apk, store, password, certificate):
    # Both rehearsal and production exercise the same Android signing and verification tools.
    subprocess.run([tool("apksigner"), "sign", "--ks", store, "--ks-key-alias", ALIAS,
                    "--ks-pass", "env:STORE_PASS", "--v4-signing-enabled", "false",
                    "--out", apk, RELEASE], env=dict(os.environ, STORE_PASS=password), check=True)
    verify_signature(apk, certificate)


def rehearse(apk, stage):
    store = stage / "rehearsal.p12"
    env = dict(os.environ, STORE_PASS=secrets.token_urlsafe(32))
    args = ["-keystore", store, "-alias", ALIAS, "-storepass:env", "STORE_PASS"]
    subprocess.run(["keytool", "-genkeypair", "-storetype", "PKCS12", "-keyalg", "RSA",
                    "-keysize", "2048", "-validity", "1", "-dname", "CN=Shellcase rehearsal",
                    *args], env=env, check=True)
    cert = subprocess.check_output(["keytool", "-exportcert", *args], env=env)
    sign(apk, store, env["STORE_PASS"], hashlib.sha256(cert).hexdigest())


def package(mode):
    # Only the tag signing step passes these. Do not propagate them to inspection tools.
    key = os.environ.pop("SHELLCASE_KEYSTORE_BASE64", "")
    password = os.environ.pop("SHELLCASE_KEYSTORE_PASSWORD", "")
    props = dict(line.split("=", 1) for line in Path("version.properties").read_text().splitlines())
    version, code = props["versionName"], props["versionCode"]
    inspect_apk(RELEASE, version, code)
    if mode == "ci":
        guest = Path("android/build/hook-assets")
        for candidate in (DEBUG, RELEASE):
            with zipfile.ZipFile(candidate) as archive:
                for name in ("libcortex-hook-arm64.so", "shellcase-usb", "shellcase-bt", "shellcase-wifi", "shellcase-cell",
                             "shellcase-nfc", "shellcase-gps", "shellcase-sensors", "shellcase-camera", "shellcase-mic", "shellcase-access", "shellcase-open"):
                    if archive.read(f"assets/{name}") != (guest / name).read_bytes():
                        raise ValueError(f"{candidate} does not contain the source-built {name}")
        revision = subprocess.check_output(["git", "rev-parse", "--short=7", "HEAD"], text=True).strip()
        name = f"{version}+g{revision}"
        inspect_apk(DEBUG, name, code, test=True)
        verify_signature(DEBUG)
        # A local rehearsal can reuse the same build tree across several revisions.
        folder = Path("build/test-apk") / name
        folder.mkdir(parents=True, exist_ok=True)
        apk = folder / f"shellcase-v{name}-arm64-test.apk"
        shutil.copyfile(DEBUG, apk)
        manifest(apk)
        if "GITHUB_OUTPUT" in os.environ:
            with open(os.environ["GITHUB_OUTPUT"], "a") as output:
                print(f"test_dir={folder}", file=output)
        return

    with tempfile.TemporaryDirectory() as temp:
        stage = Path(temp)
        apk = stage / f"shellcase-v{version}-arm64.apk"
        if mode == "rehearse":
            rehearse(apk, stage)
        else:
            certificate = os.environ["SHELLCASE_CERT_SHA256"].lower().replace(":", "")
            if not key or not password or not re.fullmatch("[a-f0-9]{64}", certificate):
                raise ValueError("Incomplete Android release signing configuration")
            store = stage / "signing.p12"
            store.write_bytes(base64.b64decode(key, validate=True))
            sign(apk, store, password, certificate)
        inspect_apk(apk, version, code)
        manifest(apk)
        if mode == "sign":
            folder = Path("build/signed")
            folder.mkdir(parents=True, exist_ok=True)
            for path in (apk, stage / "SHA256SUMS"):
                shutil.copyfile(path, folder / path.name)
        else:
            subprocess.run(["sha256sum", "--check", "SHA256SUMS"], cwd=stage, check=True)
            print("Rehearsal passed. Discarding the temporary key and release APK.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("mode", choices=["ci", "rehearse", "sign"])
    try:
        package(parser.parse_args().mode)
    except (ValueError, KeyError, OSError, subprocess.CalledProcessError, zipfile.BadZipFile) as error:
        sys.exit(f"APK validation failed: {error}")
