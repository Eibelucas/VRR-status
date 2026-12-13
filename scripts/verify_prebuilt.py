#!/usr/bin/env python3
"""Publish a locally signed APK without ever uploading its private signing key."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys

# Allow running both as ``python verify_prebuilt.py ...`` from any directory
# and as an importable module (e.g. in tests).
sys.path.insert(0, str(Path(__file__).resolve().parent))
from create_update_manifest import create  # noqa: E402

_SIGNER_RE = r"^Signer #\d+ certificate SHA-256 digest: ([0-9a-f]{64})$"


def signer_certs(cert_output: str) -> list:
    """Return the SHA-256 digests of *all* signers in ``apksigner`` output."""
    return re.findall(_SIGNER_RE, cert_output, re.M)


def verify_signer(cert_output: str, trusted: str, what: str = "APK") -> None:
    """Require exactly one signer and that it is the trusted certificate.

    Multi-signer APKs (an additional signer appended after signing) are
    rejected: ``certs`` must equal ``[trusted]`` exactly.
    """
    certs = signer_certs(cert_output)
    if certs != [trusted]:
        raise ValueError(f"{what} signing certificate does not match the installed app")


def copy_if_distinct(source, target) -> None:
    """Copy a file unless source and target are the same file."""
    if os.path.abspath(source) == os.path.abspath(target):
        return
    shutil.copyfile(source, target)


def _apksigner_output(tools: Path, apk: Path) -> str:
    signer = tools / ("apksigner.bat" if os.name == "nt" else "apksigner")
    return subprocess.check_output(
        [str(signer), "verify", "--print-certs", str(apk)], text=True, encoding="utf-8")


def verify_watchface(badging: str, manifest: dict) -> None:
    """A signed phone or watch app must not be accepted as the watch face."""
    expected = ("de.luca.mitfahrt.watchface", str(manifest["versionCode"]), manifest["versionName"])
    identity = re.search(r"^package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", badging, re.M)
    if not identity or identity.groups() != expected:
        raise ValueError("Watch-face package or version differs from the release")
    if not re.search(r"^\s*uses-feature: name='android.hardware.type.watch'", badging, re.M):
        raise ValueError("Watch-face does not require a watch")
    if not re.search(r"^property: name='com\.google\.wear\.watchface\.format\.version' value='[1-9]\d*'", badging, re.M):
        raise ValueError("Missing Watch Face Format version")


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args(argv)
    source, output = args.source, args.output

    manifest = json.loads((source / "update.json").read_text(encoding="utf-8"))
    name = manifest["apkAssetName"]
    if not re.fullmatch(r"Mitfahrt-\d+\.\d+\.\d+\.apk", name):
        raise ValueError("Invalid APK asset name")
    sdk = Path(os.environ.get("ANDROID_HOME") or os.environ["ANDROID_SDK_ROOT"])
    tools = sdk / "build-tools/36.0.0"
    apk = source / name
    trusted = Path("release-signing.sha256").read_text(encoding="utf-8").strip()
    verify_signer(_apksigner_output(tools, apk), trusted)
    actual = create(apk, f"v{manifest['versionName']}", output, tools / "aapt2")
    if actual != manifest:
        raise ValueError("APK identity, size or digest does not match update.json")
    print("Verified signing certificate, APK identity and SHA-256")

    watch_manifest = source / "watch-update.json"
    if watch_manifest.exists():
        watch = json.loads(watch_manifest.read_text(encoding="utf-8"))
        watch_name = watch["apkAssetName"]
        if not re.fullmatch(r"Mitfahrt-Wear-\d+\.\d+\.\d+\.apk", watch_name):
            raise ValueError("Invalid watch APK asset name")
        if (watch["versionCode"], watch["versionName"]) != (manifest["versionCode"], manifest["versionName"]):
            raise ValueError("Phone and watch release versions differ")
        watch_apk = source / watch_name
        verify_signer(_apksigner_output(tools, watch_apk), trusted, "Watch")
        if create(watch_apk, f"v{watch['versionName']}", output, tools / "aapt2", wear=True) != watch:
            raise ValueError("Watch APK identity, size or digest does not match its manifest")
        print("Verified watch device type, shared signing certificate and SHA-256")

    # A bundle may omit the watch face. If present it must match this exact release.
    for face_apk in sorted(source.glob("Mitfahrt-WatchFace-*.apk")):
        if face_apk.name != f"Mitfahrt-WatchFace-{manifest['versionName']}.apk":
            raise ValueError("Invalid watch-face APK asset name")
        verify_signer(_apksigner_output(tools, face_apk), trusted, "Watch-face")
        badging = subprocess.check_output(
            [str(tools / "aapt2"), "dump", "badging", str(face_apk)], text=True, encoding="utf-8")
        verify_watchface(badging, manifest)
        target = output / face_apk.name
        copy_if_distinct(face_apk, target)
        checksum = hashlib.sha256(target.read_bytes()).hexdigest()
        (output / "SHA256SUMS-WatchFace.txt").write_text(
            f"{checksum}  {face_apk.name}\n", encoding="utf-8")
        print(f"Verified signing certificate, package, device type and version of {face_apk.name}")
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except ValueError as exc:
        raise SystemExit(str(exc))
