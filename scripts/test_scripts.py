"""Tests for the audit fixes in create_update_manifest.py,
verify_prebuilt.py and gtfs_subset.py. Fictional data only."""
import csv
import io
from pathlib import Path
import tempfile
import unittest
from unittest import mock
import zipfile

import check_release_components
import create_update_manifest
import gtfs_subset
import verify_prebuilt

TRUSTED = "a" * 64
OTHER = "b" * 64

BADGING = (
    "package: name='de.luca.mitfahrt' versionCode='42' versionName='1.2.3' platformBuildVersionName='16'\n"
    "sdkVersion:'21'\n"
    "targetSdkVersion:'35'\n"
    "application-label:'Mitfahrt'\n"
)


class PreviewResources(unittest.TestCase):
    def test_android_german_and_english_have_matching_arguments_and_plural_forms(self):
        import re
        import xml.etree.ElementTree as ET
        root = Path(__file__).resolve().parents[1]
        argument = re.compile(r"%(?:%|\d+\$[.\d]*[a-zA-Z])")

        def signatures(file):
            result = {}
            for node in ET.parse(file).getroot():
                if node.tag not in ("string", "plurals") or node.get("translatable") == "false":
                    continue
                items = list(node) if node.tag == "plurals" else [node]
                if node.tag == "plurals":
                    self.assertTrue({"one", "other"} <= {item.get("quantity") for item in items}, node.get("name"))
                for item in items:
                    key = (node.tag, node.attrib["name"], item.get("quantity"))
                    self.assertNotIn(key, result, str(file))
                    text = "".join(item.itertext())
                    self.assertTrue(text.strip(), key)
                    result[key] = sorted(argument.findall(text))
            return result

        for module, name in (("app", "strings.xml"), ("app", "mitfahrt_widget_strings.xml"), ("wear", "strings.xml")):
            with self.subTest(module=module, file=name):
                res = root / module / "src/main/res"
                de, en = (signatures(res / language / name) for language in ("values", "values-en"))
                self.assertTrue(de)
                self.assertEqual(de.keys(), en.keys())
                for key in de:
                    self.assertEqual(de[key], en[key], key)


    def test_no_fixed_journey_or_server_address_in_production(self):
        import re
        root = Path(__file__).resolve().parents[1]
        example = re.compile(r'\b(?:006|SB81|Halt [1-5]|Linie [A-Z]|Line [A-Z])\b|192\.168\.1\.20')
        for area in ("app/src/main", "wear/src/main", "watchface/src/main", "shared/src/main",
                     "server/mitfahrt_server", "homeassistant/custom_components"):
            for path in (root / area).rglob("*"):
                if path.suffix in {".kt", ".xml", ".py", ".json"} and path.is_file():
                    match = example.search(path.read_text(encoding="utf-8"))
                    self.assertIsNone(match, str(path.relative_to(root)))

    def test_previews_use_no_sample_line_or_fake_countdown(self):
        import re
        import xml.etree.ElementTree as ET
        root = Path(__file__).resolve().parents[1]
        example = re.compile(r"\b(?:Linie|Line) (?:[A-Z]|[A-Z]?\d+)\b|\b4 min\b")
        for module in ("app", "wear"):
            main = root / module / "src/main"
            for name in ("WidgetConfigurationActivity.kt", "RideComplicationService.kt", "WatchFaceComplications.kt"):
                for file in main.rglob(name):
                    self.assertNotRegex(file.read_text(encoding="utf-8"), example)
            for values in ("values", "values-en"):
                strings = ET.parse(main / "res" / values / "strings.xml")
                for node in strings.findall("string"):
                    if node.get("name", "").startswith("preview_"):
                        self.assertNotRegex(node.text or "", example)
        preview = ET.parse(root / "app/src/main/res/layout/mitfahrt_widget_preview.xml")
        for node in preview.iter("TextView"):
            label = node.get("{http://schemas.android.com/apk/res/android}text")
            if label:
                self.assertTrue(label.startswith("@string/"), label)


class LauncherChecks(unittest.TestCase):
    def test_requires_matching_filter_export_and_individual_icon(self):
        manifest = "".join(f"""  E: activity-alias (line=1)
    A: android:exported(0x1)=true
    A: android:icon(0x2)=@0x{index}
    E: intent-filter (line=2)
      E: action (line=3)
        A: android:name(0x3)="android.intent.action.MAIN"
      E: category (line=4)
        A: android:name(0x3)="android.intent.category.LAUNCHER"
""" for index in range(4))
        check_release_components.check_launchers(manifest)
        for old, new in (("MAIN", "VIEW"), ("LAUNCHER", "DEFAULT"), ("true", "false"),
                         ("@0x1", "@0x2"), ("activity-alias", "activity")):
            with self.subTest(change=new), self.assertRaises(ValueError):
                check_release_components.check_launchers(manifest.replace(old, new, 1))


def _badging(target_first=False):
    sdk_lines = "targetSdkVersion:'35'\nsdkVersion:'21'\n" if target_first else \
        "sdkVersion:'21'\ntargetSdkVersion:'35'\n"
    return (
        "package: name='de.luca.mitfahrt' versionCode='42' versionName='1.2.3'\n"
        + sdk_lines
    )


class CreateUpdateManifestTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.apk = self.root / "app.apk"
        self.apk.write_bytes(b"fictional-apk-bytes")

    def _create(self, badging, out=None):
        out = out or (self.root / "dist")
        with mock.patch.object(create_update_manifest.subprocess, "check_output",
                               return_value=badging):
            return create_update_manifest.create(self.apk, "v1.2.3", out, Path("aapt2"))

    def test_min_sdk_not_confused_with_target_sdk(self):
        manifest = self._create(_badging(target_first=True))
        self.assertEqual(21, manifest["minSdk"])
        self.assertEqual("de.luca.mitfahrt", manifest["applicationId"])
        self.assertEqual(42, manifest["versionCode"])

    def test_missing_anchored_min_sdk_is_rejected(self):
        badging = (
            "package: name='de.luca.mitfahrt' versionCode='42' versionName='1.2.3'\n"
            "targetSdkVersion:'35'\n"
        )
        with self.assertRaises(ValueError):
            self._create(badging)

    def test_same_file_copy_is_skipped(self):
        out = self.root / "dist"
        out.mkdir()
        placed = out / "Mitfahrt-1.2.3.apk"
        placed.write_bytes(b"fictional-apk-bytes")
        # apk already *is* the target file: must not raise SameFileError.
        with mock.patch.object(create_update_manifest.subprocess, "check_output",
                               return_value=_badging()):
            manifest = create_update_manifest.create(placed, "v1.2.3", out, Path("aapt2"))
        self.assertEqual(placed, out / manifest["apkAssetName"])
        self.assertTrue((out / "update.json").exists())

    def test_copy_apk_same_path_noop_and_distinct_copies(self):
        target = self.root / "copy.apk"
        create_update_manifest.copy_apk(self.apk, self.apk)  # no SameFileError
        create_update_manifest.copy_apk(self.apk, target)
        self.assertEqual(b"fictional-apk-bytes", target.read_bytes())


class VerifyPrebuiltTest(unittest.TestCase):
    def test_single_trusted_signer_passes(self):
        out = f"Signer #1 certificate SHA-256 digest: {TRUSTED}\n"
        verify_prebuilt.verify_signer(out, TRUSTED)  # must not raise
        self.assertEqual([TRUSTED], verify_prebuilt.signer_certs(out))

    def test_multi_signer_apk_is_rejected(self):
        out = (
            f"Signer #1 certificate SHA-256 digest: {TRUSTED}\n"
            f"Signer #2 certificate SHA-256 digest: {OTHER}\n"
        )
        self.assertEqual([TRUSTED, OTHER], verify_prebuilt.signer_certs(out))
        with self.assertRaises(ValueError):
            verify_prebuilt.verify_signer(out, TRUSTED)

    def test_untrusted_or_missing_signer_is_rejected(self):
        with self.assertRaises(ValueError):
            verify_prebuilt.verify_signer(
                f"Signer #1 certificate SHA-256 digest: {OTHER}\n", TRUSTED)
        with self.assertRaises(ValueError):
            verify_prebuilt.verify_signer("no certificates here\n", TRUSTED)

    def test_copy_if_distinct_guards_same_file(self):
        with tempfile.TemporaryDirectory() as tmp:
            apk = Path(tmp) / "Mitfahrt-WatchFace-1.2.3.apk"
            apk.write_bytes(b"x")
            verify_prebuilt.copy_if_distinct(apk, apk)  # must not raise
            dest = Path(tmp) / "out.apk"
            verify_prebuilt.copy_if_distinct(apk, dest)
            self.assertEqual(b"x", dest.read_bytes())

    face_badging = (
        "package: name='de.luca.mitfahrt.watchface' versionCode='42' versionName='1.2.3'\n"
        "property: name='com.google.wear.watchface.format.version' value='1'\n"
        "  uses-feature: name='android.hardware.type.watch'\n"
    )
    face_reference = {"versionName": "1.2.3", "versionCode": 42}

    def test_watchface_requires_matching_identity_and_version(self):
        verify_prebuilt.verify_watchface(self.face_badging, self.face_reference)
        for old, new in (("mitfahrt.watchface", "mitfahrt"), ("42", "41"), ("1.2.3", "1.2.2")):
            with self.subTest(field=old), self.assertRaises(ValueError):
                verify_prebuilt.verify_watchface(self.face_badging.replace(old, new), self.face_reference)

    def test_watchface_requires_the_device_feature_and_format_property(self):
        for line in ("property:", "uses-feature:", "value='1'"):
            with self.subTest(field=line), self.assertRaises(ValueError):
                verify_prebuilt.verify_watchface(self.face_badging.replace(line, ""), self.face_reference)


class GtfsSubsetFixesTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.source = self.root / "source.zip"
        self.output = self.root / "local.zip"

    def _write_source(self, extra=None, stops=None):
        tables = {
            "agency": "agency_id,agency_name\na,Fiktiv Mobil\n",
            "routes": "agency_id,route_id,route_short_name\na,r1,F10\n",
            "trips": "route_id,service_id,trip_id\nr1,s1,t1\n",
            "stop_times": "trip_id,stop_id,stop_sequence\nt1,p1,1\nt1,p2,2\n",
            "stops": stops or "stop_id,stop_name,parent_station\np1,Start,\np2,Ziel,\n",
            "calendar_dates": "service_id,date,exception_type\ns1,20261225,1\n",
        }
        if extra:
            tables.update(extra)
        with zipfile.ZipFile(self.source, "w") as archive:
            for name, data in tables.items():
                archive.writestr(name + ".txt", data)

    def _column(self, name, key):
        with zipfile.ZipFile(self.output) as archive, archive.open(name + ".txt") as data:
            return {row[key] for row in csv.DictReader(io.TextIOWrapper(data, encoding="utf-8"))}

    def test_large_stop_times_require_opt_in_and_keep_compact_output(self):
        self._write_source()
        with zipfile.ZipFile(self.source) as z:
            size = sum(row.file_size for row in z.infolist())
        with mock.patch.object(gtfs_subset, "SOURCE_MAX_BYTES", size - 1):
            with self.assertRaisesRegex(ValueError, "--large-feed"):
                gtfs_subset.subset(self.source, self.output, "a")
            self.assertFalse(self.output.exists())
            counts = gtfs_subset.subset(self.source, self.output, "a", large_feed=True)
        self.assertEqual(2, counts["stop_times"])
        self.assertEqual({"p1", "p2"}, self._column("stops", "stop_id"))

    def test_extra_budget_is_bounded_and_exclusive_to_stop_times(self):
        self._write_source()
        with zipfile.ZipFile(self.source) as z:
            size = sum(row.file_size for row in z.infolist())
            other = size - z.getinfo("stop_times.txt").file_size
        for limit, extra in [(size - 2, 1), (other - 1, size)]:
            with mock.patch.object(gtfs_subset, "SOURCE_MAX_BYTES", limit), \
                    mock.patch.object(gtfs_subset, "LARGE_STOP_TIMES_EXTRA", extra):
                with self.assertRaises(ValueError):
                    gtfs_subset.subset(self.source, self.output, "a", large_feed=True)
                self.assertFalse(self.output.exists())

    def test_translations_preserved_when_present(self):
        self._write_source(extra={
            "translations": "table_name,field_name,language,resource_id,resource_value\n"
                            "stops,stop_name,de,p1,Start (Übersetzung)\n",
        })
        gtfs_subset.subset(self.source, self.output, "a")
        self.assertEqual({"Start (Übersetzung)"}, self._column("translations", "resource_value"))

    def test_stops_row_cap_is_enforced_without_output(self):
        self._write_source()
        with mock.patch.object(gtfs_subset, "STOPS_MAX_ROWS", 1):
            with self.assertRaises(ValueError):
                gtfs_subset.subset(self.source, self.output, "a")
        self.assertFalse(self.output.exists())

    def test_stops_byte_cap_is_enforced_without_output(self):
        self._write_source()
        with mock.patch.object(gtfs_subset, "STOPS_MAX_BYTES", 8):
            with self.assertRaises(ValueError):
                gtfs_subset.subset(self.source, self.output, "a")
        self.assertFalse(self.output.exists())

    def test_stops_row_with_extra_field_is_rejected(self):
        bad_stops = "stop_id,stop_name,parent_station\np1,Start,,EXTRA\np2,Ziel,\n"
        self._write_source(stops=bad_stops)
        with self.assertRaises(ValueError):
            gtfs_subset.subset(self.source, self.output, "a")
        self.assertFalse(self.output.exists())

    def test_link_failure_falls_back_to_exclusive_copy(self):
        self._write_source()
        with mock.patch("gtfs_subset.os.link",
                        side_effect=OSError("hard links unsupported (simulated)")):
            counts = gtfs_subset.subset(self.source, self.output, "a")
        self.assertEqual(1, counts["routes"])
        self.assertTrue(self.output.exists())
        self.assertEqual({"p1", "p2"}, self._column("stops", "stop_id"))

    def test_link_failure_fallback_never_overwrites(self):
        self._write_source()
        self.output.write_bytes(b"keep")
        with mock.patch("gtfs_subset.os.link", side_effect=OSError("no links")):
            with self.assertRaises(FileExistsError):
                gtfs_subset.subset(self.source, self.output, "a")
        self.assertEqual(b"keep", self.output.read_bytes())


if __name__ == "__main__":
    unittest.main()
