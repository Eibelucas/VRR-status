"""Check the merged launcher aliases and manifest entry points against R8 APKs."""
import os
from pathlib import Path
import re
import struct
import subprocess
import zipfile

ROOT = Path(__file__).resolve().parents[1]


def defined_classes(dex):
    """Read class_defs only. String references do not establish class existence."""
    def uint(offset):
        return struct.unpack_from("<I", dex, offset)[0]

    strings, types, count, classes = (uint(offset) for offset in (60, 68, 96, 100))
    for index in range(count):
        type_index = uint(classes + index * 32)
        string_index = uint(types + type_index * 4)
        start = uint(strings + string_index * 4)
        while dex[start] & 128:
            start += 1
        raw = dex[start + 1:dex.index(b"\0", start + 1)]
        if raw.startswith(b"Lde/luca/mitfahrt/"):
            yield raw[1:-1].decode("utf-8", "replace").replace("/", ".")


def check_launchers(tree):
    """Check each merged intent filter, including accidental extra launcher entries."""
    icons = set()
    launchers = []
    component = re.compile(r"(?m)^( *)E: (activity(?:-alias)?) ")
    entries = list(component.finditer(tree))
    for match in entries:
        indent, kind = match.groups()
        tail = tree[match.end():]
        body = re.split(r"(?m)^ {0," + str(len(indent)) + r"}E: ", tail, maxsplit=1)[0]
        if "android.intent.category.LAUNCHER" not in body:
            continue
        attributes, *filters = re.split(r"(?m)^ +E: intent-filter ", body)
        if kind != "activity-alias" or not re.search(r"android:exported\(0x[0-9a-f]+\)=true", attributes):
            raise ValueError("Unexpected or non-exported launcher")
        if not any("android.intent.action.MAIN" in f and "android.intent.category.LAUNCHER" in f
                   for f in filters):
            raise ValueError("Missing MAIN/LAUNCHER intent filter")
        icons.update(re.findall(r"android:icon\(0x[0-9a-f]+\)=(@0x[0-9a-f]+)", attributes))
        launchers.append(match.start())
    if len(launchers) != 4 or len(icons) != 4:
        raise ValueError("Expected four exported launcher aliases with distinct icons")


def check(module):
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    if not sdk:
        raise ValueError("Set ANDROID_HOME or ANDROID_SDK_ROOT")
    aapt = Path(sdk) / "build-tools" / "36.0.0" / ("aapt2.exe" if os.name == "nt" else "aapt2")
    apk = ROOT / module / "build" / "outputs" / "apk" / "release" / f"{module}-release.apk"
    tree = subprocess.check_output(
        [aapt, "dump", "xmltree", apk, "--file", "AndroidManifest.xml"], encoding="utf-8")
    if module == "watchface":
        resources = subprocess.check_output([aapt, "dump", "resources", apk], encoding="utf-8")
        if not re.search(r"android:hasCode\(0x[0-9a-f]+\)=false", tree) or (
            "com.google.wear.watchface.format.version" not in tree or "raw/watchface" not in resources
        ):
            raise ValueError("Incomplete Watch Face Format package")
        print("watchface: resource-only WFF package, raw/watchface included")
        return
    aliases, required = {}, set()
    for block in re.split(r"(?m)^\s*E: ", tree):
        kind = block.partition(" ")[0]
        if kind not in {"application", "activity", "activity-alias", "service", "receiver", "provider"}:
            continue
        attributes = dict(re.findall(r'android:(\w+)\(0x[0-9a-f]+\)="?([^"\s]+)', block))
        name = attributes.get("name", "")
        if not name.startswith("de.luca.mitfahrt."):
            continue
        if kind == "activity-alias":
            target = attributes["targetActivity"]
            required.add(target)
            aliases[name] = (target, attributes.get("enabled", "true"))
        else:
            required.add(name)
    if module == "app":
        activity = "de.luca.mitfahrt.MainActivity"
        expected = {activity + suffix: (activity, str(suffix == "Default").lower())
                    for suffix in ("Default", "Dark", "Minimal", "Retro")}
        check_launchers(tree)
        if aliases != expected:
            raise ValueError(f"Launcher manifest mismatch: {aliases}")
        required.update("de.luca.mitfahrt.tracking." + name for name in
                        ["MorningCheckReceiver", "RideNotificationActionReceiver", "RideService"])
    with zipfile.ZipFile(apk) as archive:
        classes = {cls for path in archive.namelist() if re.fullmatch(r"classes\d*\.dex", path)
                   for cls in defined_classes(archive.read(path))}
    if not required or required - classes:
        raise ValueError(f"{module}: unresolved manifest classes {sorted(required - classes)}")
    print(f"{module}: {len(required)} component classes in DEX, {len(aliases)} aliases")


if __name__ == "__main__":
    for name in ("app", "wear", "watchface"):
        check(name)
