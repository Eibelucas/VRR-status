#!/usr/bin/env python3
"""Check an existing GitHub release instead of trying to sign and publish it again."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import tempfile

import verify_prebuilt


def published_assets(pages: list, tag: str) -> dict | None:
    """Only a successful listing with no matching release permits a new build."""
    if not re.fullmatch(r"v[0-9]+\.[0-9]+\.[0-9]+", tag):
        raise ValueError("Invalid version tag")
    if not isinstance(pages, list) or not pages or not all(isinstance(p, list) for p in pages):
        raise ValueError("Missing or malformed release listing")
    matches = [r for page in pages for r in page if r["tag_name"] == tag]
    if not matches:
        return None
    if len(matches) != 1 or matches[0]["draft"] or matches[0]["prerelease"]:
        raise ValueError("Tag belongs to a draft, prerelease or ambiguous release")
    assets = matches[0]["assets"]
    names = {a["name"]: a for a in assets}
    if len(names) != len(assets):
        raise ValueError("Duplicate release asset names")
    version = tag[1:]
    # The prebuilt path supports a phone-only release. Optional packages must be complete.
    groups = [
        {f"Mitfahrt-{version}.apk", "SHA256SUMS.txt", "update.json"},
        {f"Mitfahrt-Wear-{version}.apk", "SHA256SUMS-Wear.txt", "watch-update.json"},
        {f"Mitfahrt-WatchFace-{version}.apk", "SHA256SUMS-WatchFace.txt"},
    ]
    expected = set(groups[0])
    for group in groups[1:]:
        if group.intersection(names):
            expected.update(group)
    unexpected = [name for name in names if name.lower().endswith(".apk") and name not in expected]
    if unexpected or not expected.issubset(names):
        raise ValueError("Unexpected APK or incomplete release assets")
    for name in expected:
        item = names[name]
        limit = 150 * 1024 * 1024 if name.endswith(".apk") else 65536
        if (item["state"] != "uploaded" or not 0 < item["size"] <= limit
                or not re.fullmatch(r"sha256:[0-9a-f]{64}", item.get("digest") or "")):
            raise ValueError(f"Invalid upload metadata for {name}")
    return {name: names[name] for name in sorted(expected)}


def verify_download(source: Path, rebuilt: Path, assets: dict) -> None:
    for name, metadata in assets.items():
        path = source / name
        if path.stat().st_size != metadata["size"]:
            raise ValueError(f"Size mismatch for {name}")
        if "sha256:" + hashlib.sha256(path.read_bytes()).hexdigest() != metadata["digest"]:
            raise ValueError(f"Digest mismatch for {name}")
    verify_prebuilt.main([str(source), str(rebuilt)])
    if {p.name for p in rebuilt.iterdir()} != set(assets):
        raise ValueError("Rebuilt asset set differs from release")
    for name in assets:
        if name.endswith(".txt") and (source / name).read_text("utf-8") != (rebuilt / name).read_text("utf-8"):
            raise ValueError(f"Published checksum file differs for {name}")


def check(repository: str, tag: str) -> str:
    if not re.fullmatch(r"[a-zA-Z0-9_.-]+/[a-zA-Z0-9_.-]+", repository):
        raise ValueError("Invalid GitHub repository")
    # A transport/authentication error must never be treated as a missing release.
    pages = json.loads(subprocess.check_output([
        "gh", "api", "--paginate", "--slurp", f"repos/{repository}/releases?per_page=100",
    ]))
    assets = published_assets(pages, tag)
    if assets is None:
        return "missing"
    with tempfile.TemporaryDirectory() as tmp:
        source, rebuilt = Path(tmp) / "download", Path(tmp) / "verified"
        source.mkdir()
        args = ["gh", "release", "download", tag, "--repo", repository, "--dir", str(source)]
        for name in assets:
            args.extend(["--pattern", name])
        subprocess.run(args, check=True)
        verify_download(source, rebuilt, assets)
    return "verified"


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("repository")
    parser.add_argument("tag")
    parser.add_argument("--github-output", type=Path)
    args = parser.parse_args()
    state = check(args.repository, args.tag)
    print(f"{args.tag} release status: {state}")
    if args.github_output:
        with args.github_output.open("a", encoding="utf-8") as f:
            f.write(f"publication={state}\n")
