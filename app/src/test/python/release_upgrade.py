#!/usr/bin/env python3
"""Exercise the two published phone APKs on a disposable Android 15 AOSP emulator."""
import argparse
from datetime import datetime, timedelta, timezone
import hashlib
import json
from pathlib import Path
import re
import subprocess
import tempfile
import time
import urllib.request
import xml.etree.ElementTree as ET
import zipfile
from zoneinfo import ZoneInfo

PKG = "de.luca.mitfahrt"
DATA = f"/data/user/0/{PKG}"
GTFS = f"{DATA}/files/local_gtfs/active"
REPORT = Path("app/build/reports/release-upgrade")
# Public asset digests lock this comparison to the exact binaries, even as Latest changes.
APK_HASH = {
    "26.12.0": "8314789d27818fe6eff9c5671ffe422a739abff0e783d399e4ee47fea16ae4fd",
    "26.12.1": "ee23dc7cddda9aa65e0801eb7fa78ffa2eb229d68b4fc28c50ff5e538dd9657b",
}


def require(ok, message):
    if not ok:
        raise RuntimeError(message)


def fetch(version, folder):
    name = f"Mitfahrt-{version}.apk"
    url = f"https://github.com/Eibelucas/VRR-status/releases/download/v{version}/{name}"
    with urllib.request.urlopen(url, timeout=60) as response:
        data = response.read(16 * 1024 * 1024)
    require(hashlib.sha256(data).hexdigest() == APK_HASH[version], "Release digest mismatch")
    (folder / name).write_bytes(data)
    return folder / name


def timetable(path, agency):
    """Two fictional stops and regular service on both sides of midnight."""
    today = datetime.now(timezone.utc).date()
    trips = ["route_id,service_id,trip_id,trip_headsign"]
    times = ["trip_id,arrival_time,departure_time,stop_id,stop_sequence"]
    for i in range(48):
        start = i * 30 + 11
        trips.append(f"r,s,t{i},Suedplatz")
        for seq, stop in enumerate(("qa1", "qa2"), 1):
            t = start + 7 * (seq - 1)
            clock = f"{t // 60:02}:{t % 60:02}:00"
            times.append(f"t{i},{clock},{clock},{stop},{seq}")
    dates = [f"s,{today + timedelta(days=offset):%Y%m%d},1" for offset in range(-2, 4)]
    tables = {
        "agency.txt": f"agency_name,agency_timezone\n{agency},Europe/Berlin",
        "stops.txt": "stop_id,stop_name,platform_code\nqa1,Nordplatz,2\nqa2,Suedplatz,3",
        "routes.txt": "route_id,route_short_name,route_type\nr,F10,3",
        "trips.txt": "\n".join(trips),
        "stop_times.txt": "\n".join(times),
        "calendar_dates.txt": "service_id,date,exception_type\n" + "\n".join(dates),
    }
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as out:
        for name, value in tables.items():
            out.writestr(name, value + "\n")


def cached_departure(now):
    """The same saved board must work locally and be hidden when marked as VRR."""
    departure = now + timedelta(minutes=18)
    day = departure.astimezone(ZoneInfo("Europe/Berlin")).date()
    return f"qa1_{day}.json", {
        "savedAt": (now - timedelta(hours=1)).isoformat(),
        "reachedEnd": True,
        "departures": [{"line": "F21", "direction": "Musterpark",
                        "time": departure.isoformat(), "platform": "7"}],
    }


def preference_xml(state):
    root = ET.Element("map")
    ET.SubElement(root, "string", name="state").text = json.dumps(state)
    return ET.tostring(root, encoding="utf-8", xml_declaration=True)


def preferences():
    origin = {"id": "qa1", "name": "Nordplatz"}
    target = {"id": "qa2", "name": "Suedplatz"}
    states = {
        "app_customization": {"version": 1, "manual": "base", "values": {
            "region_profile_id": "local-only", "source_vrr_enabled": "false",
            "start_page": "nearby", "location_mode": "off", "manual_only": "true",
            "update_check": "manual", "font_scale": "150", "high_contrast": "true",
            "reduce_motion": "true", "app_language": "en",
        }},
        "saved_stops": {"favorites": [origin], "recent": []},
        "route_plans": {"automaticLearning": False, "routes": [
            {"id": "qa-route", "name": "Musterfahrt", "origin": origin, "destination": target,
             "match": "STOP", "manualOnly": True, "enabled": False, "walkingMinutes": 7}
        ]},
    }
    files = {"first_time_setup": b'<map><boolean name="completed" value="true"/></map>'}
    for name, state in states.items():
        files[name] = preference_xml(state)
    return files


def labels(root):
    for node in root.iter("node"):
        for key in ("text", "content-desc"):
            label = " ".join(node.get(key, "").split())
            if label:
                yield label, node


def bounds(node):
    return tuple(map(int, re.findall(r"-?\d+", node.get("bounds", ""))))


def point(root, pattern):
    candidates = []
    for label, node in labels(root):
        if not re.search(pattern, label) or node.get("enabled") == "false":
            continue
        box = bounds(node)
        if len(box) == 4:
            left, top, right, bottom = box
            if left < right and top < bottom:
                candidates.append(((right - left) * (bottom - top),
                                   (left + right) // 2, (top + bottom) // 2))
    return max(candidates)[1:] if candidates else None


def uid_bytes(data, uid):
    """Report only counters for the test package. Missing stats coverage stays explicit."""
    active = False
    matched = False
    found = False
    buckets = 0
    rx = tx = 0
    for line in data.splitlines():
        if line.strip() == "UID stats:":
            active = True
            continue
        if not active:
            continue
        if line.strip().endswith("stats:"):
            break
        if "uid=" in line:
            matched = bool(re.search(rf"\buid={int(uid)}\b", line))
            found |= matched
        elif matched:
            bucket = re.search(r"\brb=(\d+)\b.*?\btb=(\d+)\b", line)
            if bucket:
                buckets += 1
                rx += int(bucket[1])
                tx += int(bucket[2])
    if not active:
        return "uid-section-unavailable"
    if not found:
        return "no-uid-entry"
    if not buckets:
        return "uid-counters-unavailable"
    return f"observed-bytes-rx-{rx}-tx-{tx}"


def positive_traffic(summary):
    counts = re.fullmatch(r"observed-bytes-rx-([0-9]+)-tx-([0-9]+)", summary)
    return bool(counts and int(counts[1]) > 0 and int(counts[2]) > 0)


def verify_local_interval(before, after):
    # A missing entry alone is inconclusive. Require a positive control on the same UID.
    require(before in ("no-uid-entry", "observed-bytes-rx-0-tx-0"),
            f"Offline interval not clean or unverifiable: {before}")
    require(positive_traffic(after), f"No usable traffic control: {after}")


def check_scheduled_time(root):
    visible = " ".join(text for text, _ in labels(root))
    shown = re.search(r"Scheduled time (\d\d?:\d\d) Displayed time (\d\d?:\d\d)", visible)
    require(shown and shown[1] == shown[2], f"Displayed time differs from timetable: {visible[:400]}")
    require("Based on Schedule" in visible and "Musterstadt Neu" in visible and
            "No live observation" in visible and "Only the scheduled time is available" in visible,
            f"Expected a local schedule with no live observation: {visible[:400]}")
    return shown[1]


class Device:
    def __init__(self, serial):
        require(re.fullmatch(r"emulator-\d+", serial), "Explicit test emulator serial required")
        self.target = ["adb", "-s", serial]
        self.ui = None
        self.uid = None
        self.steps = []

    def adb(self, *args, timeout=45, binary=False):
        result = subprocess.run(self.target + list(args), capture_output=True, timeout=timeout)
        require(not result.returncode, "ADB failed: " + result.stderr.decode(errors="replace")[:240])
        return result.stdout if binary else result.stdout.decode("utf-8", errors="replace").strip()

    def shell(self, *args):
        return self.adb("shell", *args)

    def prepare(self):
        require(self.shell("getprop", "ro.kernel.qemu") == "1", "Only an AOSP emulator is allowed")
        require(self.shell("getprop", "ro.build.version.sdk") == "35", "Expected API 35")
        require(self.shell("getprop", "sys.boot_completed") == "1", "Android is not ready")
        require(self.shell("getprop", "ro.debuggable") == "1", "Use a disposable userdebug image")
        require(not self.shell("pm", "list", "packages", PKG), "Will not touch an existing installation")
        # Android's AOSP test image permits adbd root. Neither public APK is repackaged.
        self.adb("root")
        self.adb("wait-for-device")
        require(self.shell("id", "-u") == "0", "AOSP test image did not allow fixture setup")
        self.shell("input", "keyevent", "KEYCODE_WAKEUP")
        self.shell("wm", "dismiss-keyguard")
        self.shell("wm", "size", "900x2100")
        self.shell("wm", "density", "320")
        time.sleep(2)

    def install(self, apk, code, upgrade=False):
        args = ["install", "-r"] if upgrade else ["install"]
        require("Success" in self.adb(*args, str(apk), timeout=120), "Package install failed")
        package = self.shell("dumpsys", "package", PKG)
        require(f"versionCode={code} " in package, "Wrong installed version")
        uid = self.shell("stat", "-c", "%u", DATA)
        require(uid.isdigit() and int(uid) >= 10000, "Invalid private application directory")
        if upgrade:
            require(self.uid == uid, "Upgrade changed the package UID")
        self.uid = uid

    def write_fixtures(self, folder, subdir, files):
        require(self.uid and subdir in ("shared_prefs", "files/offline_boards"), "Wrong fixture location")
        self.shell("am", "force-stop", PKG)
        directory = f"{DATA}/{subdir}"
        self.shell("mkdir", "-p", directory)
        self.shell("chown", self.uid + ":" + self.uid, directory)
        for key, data in files.items():
            require(re.fullmatch(r"[a-z0-9_-]+\.(?:xml|json)", key), "Invalid fixture filename")
            file = folder / key
            file.write_bytes(data)
            name = directory + "/" + file.name
            self.adb("push", str(file), name)
            self.shell("chown", self.uid + ":" + self.uid, name)
            self.shell("chmod", "600", name)
        self.shell("restorecon", "-R", directory)

    def seed(self, folder):
        self.write_fixtures(folder, "shared_prefs", {name + ".xml": data for name, data in preferences().items()})

    def state(self, name):
        xml = self.shell("cat", f"{DATA}/shared_prefs/{name}.xml")
        return json.loads(ET.fromstring(xml).find("string[@name='state']").text)

    def metadata(self):
        return json.loads(self.shell("cat", GTFS + "/metadata.json"))

    def snapshot(self):
        states = {name: self.state(name) for name in ("app_customization", "saved_stops", "route_plans")}
        values = states["app_customization"]["values"]
        require(values["source_vrr_enabled"] == "false" and values["region_profile_id"] == "local-only",
                "Local mode changed")
        require(values["font_scale"] == "150" and values["high_contrast"] == "true", "Appearance changed")
        require(states["saved_stops"]["favorites"][0]["id"] == "qa1", "Missing favourite")
        route = states["route_plans"]["routes"][0]
        require(route["id"] == "qa-route" and route["walkingMinutes"] == 7, "Missing saved route")
        states["gtfs"] = self.metadata()
        require(states["gtfs"]["agencyName"] == "Musterstadt" and states["gtfs"]["tripCount"] == 48,
                "The old timetable is not active")
        states["gtfs_files"] = sorted(self.shell(f"cd {GTFS} && find . -type f | xargs sha256sum").splitlines())
        require(len(states["gtfs_files"]) >= 3, "Missing GTFS index files")
        return states

    def mark(self, name, capture=True):
        if capture:
            image = self.adb("exec-out", "screencap", "-p", binary=True)
            require(image.startswith(b"\x89PNG\r\n\x1a\n"), "Missing screenshot")
            (REPORT / f"{name}.png").write_bytes(image)
        print("PASS", name, flush=True)
        self.steps.append(name)
        (REPORT / "steps.json").write_text(json.dumps(self.steps, indent=2), encoding="utf-8")

    def window(self):
        target = "/data/local/tmp/mitfahrt-window.xml"
        for _ in range(3):
            result = self.shell("uiautomator", "dump", target)
            if "dumped to" in result.lower() or "dumped at" in result.lower():
                self.ui = ET.fromstring(self.shell("cat", target))
                return self.ui
            time.sleep(0.5)
        raise RuntimeError(f"No UI hierarchy: {result[:200]}")

    def find(self, pattern, scroll=0, attempts=2):
        for attempt in range(attempts + scroll):
            self.window()
            hit = point(self.ui, pattern)
            if hit:
                return hit
            if attempt >= attempts - 1 and attempt < attempts + scroll - 1:
                self.shell("input", "swipe", "455", "1550", "455", "780", "410")
            time.sleep(0.5)
        visible = [s[:80] for s, _ in labels(self.ui)]
        raise RuntimeError(f"Not found: {pattern}, visible: {visible[:26]}")

    def tap(self, pattern, scroll=0, attempts=2):
        x, y = self.find(pattern, scroll, attempts)
        self.shell("input", "tap", str(x), str(y))
        time.sleep(0.5)

    def launchers(self):
        answer = self.shell("cmd", "package", "query-activities", "--components", "--user", "0",
                            "-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER",
                            "-p", PKG)
        return re.findall(re.escape(PKG) + r"/(?:de\.luca\.mitfahrt)?\.(\w+)", answer)

    def cold_start(self, alias):
        self.shell("am", "force-stop", PKG)
        require(self.launchers() == [alias], f"Expected just {alias}, got {self.launchers()}")
        status = self.shell("am", "start", "-W", "-a", "android.intent.action.MAIN",
                            "-c", "android.intent.category.LAUNCHER", "-n", f"{PKG}/.{alias}")
        require("Status: ok" in status, "Could not launch " + status[:160])
        self.find("^(Abfahrten|Departures|Nur lokaler Fahrplan|Local timetable only)$", attempts=5)

    def put_document(self, folder, name, agency):
        local = folder / (name + ".zip")
        timetable(local, agency)
        target = "/sdcard/Download/" + local.name
        self.adb("push", str(local), target)
        self.shell("am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE",
                   "-d", "file://" + target)

    def choose_document(self, name):
        for _ in range(5):
            if any(n.get("package", "").endswith(".documentsui") for n in self.window().iter("node")):
                break
        else:
            raise RuntimeError("The Android document picker did not open")
        # Android also exposes "Preview the file <name>.zip" as a larger, separate
        # accessibility target. Only the exact document title returns a URI.
        title = r"^" + re.escape(name) + r"(?:\.zip)?$"
        if not point(self.ui, title):
            if not point(self.ui, "(?i)^downloads$"):
                self.tap("(?i)show roots|open navigation drawer|show navigation drawer|show storage|speicherorte")
            self.tap("(?i)^downloads$")
        self.tap(title, attempts=4)
        # Some system picker versions first select the document and expose a separate Open button.
        confirm = "(?i)^(open|select|öffnen)$"
        confirmed = False
        for _ in range(5):
            ui = self.window()
            if any(n.get("package") == PKG for n in ui.iter("node")):
                return
            if not confirmed and point(ui, confirm) and point(ui, title):
                self.tap(confirm)
                confirmed = True
            time.sleep(0.4)
        raise RuntimeError("The Android document picker did not return to the app")

    def wait_for_feed(self, agency):
        for _ in range(45):
            if self.shell("test -s " + GTFS + "/metadata.json && echo ready || echo pending") == "ready":
                feed = self.metadata()
                if feed["agencyName"] == agency and feed["tripCount"] == 48:
                    return feed
            time.sleep(0.4)
        visible = [s[:100] for s, _ in labels(self.window())]
        raise RuntimeError(f"Timetable not activated: {agency}, visible: {visible[:22]}")

    def icons(self):
        self.tap("^Settings$")
        self.find("^Appearance$", scroll=3)
        self.find("^Retro$", scroll=7)
        self.mark("04-icon-picker")
        for label in ("Retro", "Minimal", "Dark", "Default"):
            if label != "Retro":
                self.tap("^Settings$")
                self.find("^Retro$", scroll=7)
            # The theme also has a Dark button. The icon group is before the theme.
            options = []
            for value, node in labels(self.ui):
                if value == label and len(bounds(node)) == 4:
                    left, top, right, bottom = bounds(node)
                    if left < right and top < bottom:
                        options.append((top, (left + right) // 2, (top + bottom) // 2))
            require(options, "Icon choice unavailable: " + label)
            _, x, y = min(options)
            self.shell("input", "tap", str(x), str(y))
            alias = "MainActivity" + label
            for _ in range(20):
                if self.launchers() == [alias]:
                    break
                time.sleep(0.4)
            require(self.launchers() == [alias], "Alias not exclusive: " + label)
            time.sleep(1)
            require(self.state("app_customization")["values"]["app_icon"] == label.lower(),
                    "Icon preference not persisted")
            self.cold_start(alias)
            self.mark("launcher-" + label, capture=False)

    def test_preview(self):
        self.tap("^Manage GTFS timetable$", scroll=2)
        self.tap("^Choose GTFS ZIP$", scroll=2)
        self.choose_document("MusterNeu")
        self.find("^Preview$", scroll=3, attempts=4)
        self.mark("05-preview")
        self.tap("^Cancel$", scroll=5)
        time.sleep(0.8)
        require(self.metadata()["agencyName"] == "Musterstadt", "Cancel changed active timetable")
        self.mark("cancel-kept-original", capture=False)
        self.cold_start("MainActivityDefault")
        self.tap("^Manage GTFS timetable$", scroll=2)
        self.tap("^Choose GTFS ZIP$", scroll=2)
        self.choose_document("MusterNeu")
        self.find("^Preview$", scroll=3, attempts=4)
        self.tap("^(Replace timetable|Replace anyway)$", scroll=5)
        self.wait_for_feed("Musterstadt Neu")
        self.cold_start("MainActivityDefault")
        self.find("Musterstadt Neu", scroll=2)
        self.mark("06-replaced")

    def test_time(self):
        self.tap("^Nordplatz$", scroll=4)
        self.find("^F10$", scroll=6, attempts=3)
        self.tap("^Time source Schedule|^Schedule$", scroll=2)
        self.find(r"^Where does this time come from\?$", attempts=4)
        self.find("Only the scheduled time is available", attempts=3)
        check_scheduled_time(self.ui)
        self.mark("07-time-source")
        self.tap("^Close$")
        self.find("^F10$", attempts=3)

    def accounting(self):
        self.shell("dumpsys", "netstats", "--poll")
        return uid_bytes(self.shell("dumpsys", "netstats", "detail"), self.uid)

    def test_vrr_cache(self, folder):
        # The local-only profile has no VRR adapter. Exercise the same APK also in
        # a VRR-capable region, without ever enabling the external provider.
        original = self.state("app_customization")
        require(original["values"]["source_vrr_enabled"] == "false", "VRR must stay off")
        regional = dict(original, values=dict(original["values"], region_profile_id="de-mg"))
        self.write_fixtures(folder, "shared_prefs", {"app_customization.xml": preference_xml(regional)})
        name, board = cached_departure(datetime.now(timezone.utc).replace(microsecond=0))
        for marker in (False, True, None):
            data = board if marker is None else dict(board, fromVrr=marker)
            self.write_fixtures(folder, "files/offline_boards", {name: json.dumps(data).encode()})
            self.cold_start("MainActivityDefault")
            self.find(r"^VRR is off\. Only enabled local timetables", attempts=3)
            self.tap("^Nordplatz$", scroll=3)
            if marker is False:
                self.find("^F21$", scroll=5, attempts=3)
                self.find("^Musterpark$", scroll=2)
                self.mark("08-cache-local")
            else:
                disabled = r"^VRR is off\. No local timetable is available\."
                self.find(disabled, scroll=4, attempts=3)
                self.tap("^Try again$", scroll=2)
                self.find(disabled, attempts=4)
                require(not point(self.ui, "F21|Musterpark"), "An excluded cached departure was shown")
                self.mark("09-cache-vrr" if marker else "legacy-cache-hidden", capture=marker is True)
            current = self.state("app_customization")["values"]
            require(current["source_vrr_enabled"] == "false" and current["region_profile_id"] == "de-mg",
                    "Expected the regional profile with its VRR source disabled")
            # Verify that the input was retained, so absence cannot be due to a purged cache.
            require(json.loads(self.shell("cat", f"{DATA}/files/offline_boards/{name}")) == data,
                    "Cached fixture changed")
        self.write_fixtures(folder, "shared_prefs", {"app_customization.xml": preference_xml(original)})

    def network_control(self):
        # Use the original release APK. Android counts the same UID before
        # and after a deliberately separate, read-only request to GitHub.
        self.cold_start("MainActivityDefault")
        self.tap("^Settings$")
        for _ in range(10):
            visible = self.window()
            if point(visible, "^App update") or point(visible, "Unofficial app"):
                break
            self.shell("input", "swipe", "455", "1700", "455", "340", "130")
            time.sleep(0.8)
        # A fling may reach the footer. The expander is just above that footer.
        if not point(self.window(), "^App update"):
            self.shell("input", "swipe", "455", "600", "455", "1220", "470")
        self.tap("^App update", scroll=3)
        self.find("^Check for updates$", scroll=3)
        before = self.accounting()
        print("UID accounting before manual update check:", before, flush=True)
        (REPORT / "network.txt").write_text(before + "\n", encoding="utf-8")
        self.tap("^Check for updates$")
        # A newer version might be published later. Never download or install it.
        self.find(r"^You are up to date\.$|^Version \d+\.\d+\.\d+ is available\.$", attempts=12)
        self.mark("10-update-check")
        after = None
        for _ in range(6):
            after = self.accounting()
            if positive_traffic(after):
                break
            time.sleep(1)
        print("UID accounting after manual update check:", after, flush=True)
        (REPORT / "evidence.json").write_text(json.dumps({
            "apk_sha256": APK_HASH,
            "offline": before,
            "after_manual_github_check": after,
        }, indent=2), encoding="utf-8")
        verify_local_interval(before, after)
        self.mark("offline-uid-confirmed-by-update-check", capture=False)

    def run(self, folder):
        old = fetch("26.12.0", folder)
        new = fetch("26.12.1", folder)
        self.prepare()
        REPORT.mkdir(parents=True, exist_ok=True)
        self.adb("logcat", "-b", "crash", "-c")
        self.install(old, 20261200)
        self.seed(folder)
        self.put_document(folder, "MusterAlt", "Musterstadt")
        self.cold_start("MainActivity")
        self.mark("01-before-upgrade")
        self.tap("^GTFS-ZIP importieren$", scroll=3)
        self.tap("^GTFS-ZIP auswählen", scroll=2)
        self.choose_document("MusterAlt")
        self.wait_for_feed("Musterstadt")
        self.mark("02-previous-import")
        time.sleep(1)
        self.shell("am", "force-stop", PKG)
        before = self.snapshot()
        self.install(new, 20261201, upgrade=True)
        self.cold_start("MainActivityDefault")
        self.find("Musterstadt", scroll=2)
        self.find("^Nordplatz$", scroll=3)
        time.sleep(1)
        after = self.snapshot()
        for key in before:
            require(before[key] == after[key], f"Content changed during upgrade: {key}")
        self.mark("03-upgraded")
        self.mark(f"preserved-{len(before['gtfs_files'])}-gtfs-files-and-three-stores", capture=False)
        self.cold_start("MainActivityDefault")
        self.icons()
        self.put_document(folder, "MusterNeu", "Musterstadt Neu")
        self.test_preview()
        self.test_time()
        self.test_vrr_cache(folder)
        require(self.metadata()["agencyName"] == "Musterstadt Neu", "Regional test replaced the GTFS feed")
        require(self.state("app_customization")["values"]["source_vrr_enabled"] == "false",
                "VRR was re-enabled")
        require(PKG not in self.adb("logcat", "-b", "crash", "-d"), "Application crashed")
        self.mark("no-crash-and-vrr-setting-preserved", capture=False)
        self.network_control()
        require(PKG not in self.adb("logcat", "-b", "crash", "-d"), "App crashed during control")

    def failure(self):
        if self.uid is None:
            return
        if self.ui is not None:
            ET.ElementTree(self.ui).write(REPORT / "failure.xml", encoding="utf-8")
        try:
            image = self.adb("exec-out", "screencap", "-p", binary=True)
            (REPORT / "failure.png").write_bytes(image)
            logs = self.adb("logcat", "-b", "crash", "-d")
            if PKG in logs:
                print(logs[-3000:])
        except (RuntimeError, subprocess.SubprocessError):
            pass


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True, help="Fresh, disposable API-35 AOSP emulator")
    args = parser.parse_args()
    device = Device(args.serial)
    try:
        with tempfile.TemporaryDirectory() as temp:
            device.run(Path(temp))
    except Exception:
        device.failure()
        raise
