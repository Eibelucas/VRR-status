"""Offline checks for the test-only published release upgrade driver."""
import csv
import json
from pathlib import Path
import tempfile
import unittest
from unittest import mock
import xml.etree.ElementTree as ET
import zipfile

from release_upgrade import Device, fetch, point, preferences, timetable, uid_bytes


class UpgradeTest(unittest.TestCase):
    def test_requires_an_emulator_and_an_empty_package(self):
        for serial in ("", "phone", "emulator-5554-extra", "127.0.0.1:5555"):
            with self.assertRaises(RuntimeError):
                Device(serial)
        device = Device("emulator-5554")
        for replies in (["0"], ["1", "34"], ["1", "35", "0"], ["1", "35", "1", "0"],
                        ["1", "35", "1", "1", "package:de.luca.mitfahrt"]):
            with mock.patch.object(device, "shell", side_effect=replies), \
                    mock.patch.object(device, "adb") as adb, self.assertRaises(RuntimeError):
                device.prepare()
            adb.assert_not_called()

    def test_rejects_replaced_apk_before_installation(self):
        with tempfile.TemporaryDirectory() as tmp, mock.patch("urllib.request.urlopen") as request:
            request.return_value.__enter__.return_value.read.return_value = b"wrong download"
            with self.assertRaisesRegex(RuntimeError, "digest mismatch"):
                fetch("26.12.1", Path(tmp))
            self.assertFalse(list(Path(tmp).iterdir()))

    def test_fictional_settings_and_stops_match_feed(self):
        states = {name: json.loads(ET.fromstring(data).find("string").text)
                  for name, data in preferences().items() if name != "first_time_setup"}
        self.assertEqual("false", states["app_customization"]["values"]["source_vrr_enabled"])
        self.assertEqual("local-only", states["app_customization"]["values"]["region_profile_id"])
        route = states["route_plans"]["routes"][0]
        self.assertEqual(route["origin"], states["saved_stops"]["favorites"][0])
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "feed.zip"
            timetable(path, "Musterstadt")
            with zipfile.ZipFile(path) as archive:
                def rows(name):
                    return list(csv.DictReader(archive.read(name).decode().splitlines()))
                self.assertEqual([route["origin"]["id"], route["destination"]["id"]],
                                 [r["stop_id"] for r in rows("stops.txt")])
                self.assertEqual(48, len(rows("trips.txt")))
                self.assertEqual(96, len(rows("stop_times.txt")))
                self.assertEqual("Musterstadt", rows("agency.txt")[0]["agency_name"])

    def test_selects_filename_instead_of_larger_document_preview_button(self):
        picker = ET.fromstring(
            '<hierarchy><node package="com.android.documentsui" text="MusterAlt.zip" '
            'bounds="[144,390][334,433]"/><node content-desc="Preview the file MusterAlt.zip" '
            'bounds="[756,360][900,504]"/></hierarchy>')
        app = ET.fromstring('<hierarchy><node package="de.luca.mitfahrt"/></hierarchy>')
        target = Device("emulator-5554")
        def window():
            target.ui = next(screens)
            return target.ui
        with mock.patch("time.sleep"), mock.patch.object(target, "shell") as shell, \
                mock.patch.object(target, "window", side_effect=window):
            screens = iter([picker, picker, app])
            target.choose_document("MusterAlt")
            shell.assert_called_once_with("input", "tap", "239", "411")
            screens = iter([picker] * 7)
            with self.assertRaisesRegex(RuntimeError, "did not return"):
                target.choose_document("MusterAlt")

    def test_launcher_query_requires_exclusive_alias(self):
        target = Device("emulator-5554")
        output = "de.luca.mitfahrt/.MainActivityDefault\nde.luca.mitfahrt/de.luca.mitfahrt.MainActivityDark"
        with mock.patch.object(target, "shell", return_value=output):
            self.assertEqual(["MainActivityDefault", "MainActivityDark"], target.launchers())
            with self.assertRaisesRegex(RuntimeError, "Expected just"):
                target.cold_start("MainActivityDark")

    def test_accounting_ignores_other_app_traffic_and_unavailable_counters(self):
        data = "UID stats:\n  uid=10001 set=DEFAULT\n  st=132 rb=12 rp=1 tb=34 tp=2\n"
        data += "  uid=10002 set=DEFAULT\n  st=132 rb=44 rp=1 tb=55 tp=2\n"
        self.assertEqual("observed-bytes-rx-12-tx-34", uid_bytes(data, "10001"))
        self.assertEqual("no-uid-entry", uid_bytes(data, "10003"))
        self.assertEqual("uid-section-unavailable", uid_bytes("not available", "10003"))

    def test_accessibility_labels_and_visible_bounds(self):
        root = ET.fromstring('<hierarchy><node text="Settings" enabled="false" bounds="[0,0][8,8]"/>'
                             '<node content-desc="Settings" bounds="[10,20][80,100]"/>'
                             '<node text="Time source Schedule" bounds="[15,25][25,55]"/>'
                             '<node text="Invisible" bounds="[0,0][0,0]"/></hierarchy>')
        self.assertEqual((45, 60), point(root, "^Settings$"))
        self.assertEqual((20, 40), point(root, "^Time source"))
        self.assertIsNone(point(root, "Invisible"))
