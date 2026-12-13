"""Regression tests for existing releases, using only fake offline assets."""
import hashlib
import json
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest import mock

import check_published_release as release


class PublishedReleaseTest(unittest.TestCase):
    tag = "v1.2.3"

    def setUp(self):
        names = [
            "Mitfahrt-1.2.3.apk", "SHA256SUMS.txt", "update.json",
            "Mitfahrt-Wear-1.2.3.apk", "SHA256SUMS-Wear.txt", "watch-update.json",
            "Mitfahrt-WatchFace-1.2.3.apk", "SHA256SUMS-WatchFace.txt",
        ]
        self.files = {name: b"test" for name in names}
        self.assets = [
            dict(name=name, state="uploaded", size=len(data),
                 digest="sha256:" + hashlib.sha256(data).hexdigest())
            for name, data in self.files.items()
        ]
        self.record = dict(tag_name=self.tag, assets=self.assets, draft=False, prerelease=False)

    def test_existing_release_on_later_page_includes_all_packages(self):
        pages = [[{"tag_name": "v1.2.2"}], [self.record]]
        self.assertEqual(set(self.files), set(release.published_assets(pages, self.tag)))

    def test_phone_only_prebuilt_is_supported(self):
        record = dict(self.record, assets=self.assets[:3])
        self.assertEqual(3, len(release.published_assets([[record]], self.tag)))

    def test_missing_is_returned_only_for_a_successful_empty_match(self):
        with mock.patch.object(subprocess, "check_output", return_value=b"[[]]"), \
                mock.patch.object(subprocess, "run") as download:
            self.assertEqual("missing", release.check("example/project", self.tag))
            download.assert_not_called()
        for pages in ([], {}, [{"message": "unavailable"}]):
            with self.subTest(pages=pages), self.assertRaises(ValueError):
                release.published_assets(pages, self.tag)

    def test_github_errors_cannot_enable_signing(self):
        with mock.patch.object(subprocess, "check_output", side_effect=subprocess.CalledProcessError(1, ["gh"])):
            with self.assertRaises(subprocess.CalledProcessError):
                release.check("example/project", self.tag)

    def test_no_overwrite_of_unpublished_or_ambiguous_release(self):
        for records in ([dict(self.record, draft=True)], [dict(self.record, prerelease=True)],
                        [self.record, self.record]):
            with self.assertRaises(ValueError):
                release.published_assets([records], self.tag)

    def test_incomplete_upload_or_unexpected_package_fails(self):
        for i in range(len(self.assets)):
            with self.subTest(missing=i), self.assertRaises(ValueError):
                record = dict(self.record, assets=self.assets[:i] + self.assets[i + 1:])
                release.published_assets([[record]], self.tag)
        for change in (dict(name="Mitfahrt-2.0.0.apk"), dict(name="update.json"),
                       dict(size=0), dict(size=200_000_000), dict(digest=None), dict(state="new")):
            with self.subTest(change=change), self.assertRaises(ValueError):
                record = dict(self.record, assets=[dict(self.assets[0], **change)] + self.assets[1:])
                release.published_assets([[record]], self.tag)

    def test_reject_non_version_tags_before_downloading(self):
        for tag in ("v1.2", "V1.2.3", "v1.2.3/extra", "v1.2.3\n"):
            with self.subTest(tag=tag), self.assertRaises(ValueError):
                release.published_assets([[self.record]], tag)

    def test_existing_release_is_downloaded_and_verified_without_writes_to_github(self):
        def fake_download(args, check):
            self.assertTrue(check)
            self.assertEqual(["gh", "release", "download", self.tag], args[:4])
            target = Path(args[args.index("--dir") + 1])
            self.assertEqual(set(self.files), {args[i+1] for i, x in enumerate(args) if x == "--pattern"})
            for name, data in self.files.items():
                (target / name).write_bytes(data)

        def fake_rebuild(paths):
            rebuilt = Path(paths[1])
            rebuilt.mkdir()
            for name, data in self.files.items():
                (rebuilt / name).write_bytes(data)
            return 0

        with mock.patch.object(subprocess, "check_output", return_value=json.dumps([[self.record]])), \
                mock.patch.object(subprocess, "run", side_effect=fake_download) as download, \
                mock.patch.object(release.verify_prebuilt, "main", side_effect=fake_rebuild) as verify:
            self.assertEqual("verified", release.check("example/project", self.tag))
            self.assertEqual((1, 1), (download.call_count, verify.call_count))

    def test_reject_changed_download_and_wrong_published_checksums(self):
        with tempfile.TemporaryDirectory() as tmp:
            source, rebuilt = Path(tmp) / "source", Path(tmp) / "rebuilt"
            source.mkdir()
            rebuilt.mkdir()
            for name, data in self.files.items():
                (source / name).write_bytes(data)
                (rebuilt / name).write_bytes(data)
            assets = release.published_assets([[self.record]], self.tag)
            with mock.patch.object(release.verify_prebuilt, "main", return_value=0) as verify:
                for data in (b"oops", b"size mismatch"):
                    (source / "update.json").write_bytes(data)
                    with self.assertRaises(ValueError):
                        release.verify_download(source, rebuilt, assets)
                verify.assert_not_called()
                (source / "update.json").write_bytes(b"test")
                (rebuilt / "SHA256SUMS.txt").write_bytes(b"different")
                with self.assertRaisesRegex(ValueError, "checksum file"):
                    release.verify_download(source, rebuilt, assets)
