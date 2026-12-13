import csv
import io
from pathlib import Path
import tempfile
import unittest
import zipfile

from gtfs_subset import subset


class GtfsSubsetTest(unittest.TestCase):
    def setUp(self):
        workspace = tempfile.TemporaryDirectory()
        self.addCleanup(workspace.cleanup)
        self.root = Path(workspace.name)
        self.source = self.root / "source.zip"
        self.output = self.root / "local.zip"
        with zipfile.ZipFile(self.source, "w") as archive:
            for name, data in {
                "agency": "agency_id,agency_name\na,NEW\nb,Andere\n",
                "routes": "agency_id,route_id\na,r1\na,r2\nb,r3\n",
                "trips": "route_id,service_id,trip_id\nr1,s1,t1\nr2,s2,t2\nr3,s3,t3\n",
                "stop_times": "trip_id,stop_id\nt1,p1\nt2,p2\nt3,p3\n",
                "stops": "stop_id,stop_name,parent_station\np1,Steig 1,level2\nlevel2,Bahnhof,level3\nlevel3,Komplex,\np2,Markt,\np3,Fremdstadt,\n",
                "calendar_dates": "service_id,date,exception_type\ns1,20261225,1\ns2,20261225,1\ns3,20261225,1\n",
                "attributions": "agency_id,route_id,trip_id,organization_name\n,,,Quelle\na,r1,,A1\na,r2,,A2\nb,r3,,B\n",
            }.items():
                archive.writestr(name + ".txt", data)

    def column(self, name, key):
        with zipfile.ZipFile(self.output) as archive, archive.open(name + ".txt") as data:
            return set(row[key] for row in csv.DictReader(io.TextIOWrapper(data)))

    def test_operator_filter_keeps_only_its_routes(self):
        counts = subset(self.source, self.output, "a")
        self.assertEqual(2, counts["routes"])
        self.assertEqual({"a"}, self.column("agency", "agency_id"))
        self.assertEqual({"t1", "t2"}, self.column("stop_times", "trip_id"))
        self.assertEqual({"s1", "s2"}, self.column("calendar_dates", "service_id"))

    def test_line_filter_preserves_parent_stations_and_attribution(self):
        subset(self.source, self.output, "a", ["r1"])
        self.assertEqual({"p1", "level2", "level3"}, self.column("stops", "stop_id"))
        self.assertEqual({"Quelle", "A1"}, self.column("attributions", "organization_name"))

    def test_unknown_route_does_not_leave_partial_file(self):
        with self.assertRaises(ValueError):
            subset(self.source, self.output, "a", ["r1", "r3"])
        self.assertFalse(self.output.exists())

    def test_refuses_to_replace_existing_output(self):
        self.output.write_bytes(b"keep")
        with self.assertRaises(FileExistsError):
            subset(self.source, self.output, "a")
        self.assertEqual(b"keep", self.output.read_bytes())


if __name__ == "__main__":
    unittest.main()
