"""Compare a compact GTFS with its source and the actual Android index. Offline data only."""
import argparse
import csv
from collections import defaultdict
from datetime import date, datetime, time, timezone
import hashlib
import io
import json
import os
from pathlib import Path
import subprocess
import tempfile
from zipfile import ZipFile
from zoneinfo import ZoneInfo

ROOT = Path(__file__).resolve().parents[4]


def rows(archive, table):
    with archive.open(table + ".txt") as member:
        yield from csv.DictReader(io.TextIOWrapper(member, encoding="utf-8-sig", newline=""))


def require(condition, reason):
    if not condition:
        raise ValueError(reason)


def trip_digest(archive, trip_ids):
    # Compare every source column without retaining the regional stop_times table.
    digest = hashlib.sha256()
    count = 0
    with archive.open("stop_times.txt") as member:
        reader = csv.reader(io.TextIOWrapper(member, encoding="utf-8-sig", newline=""))
        header = next(reader)
        index = header.index("trip_id")
        for record in reader:
            if record[index] in trip_ids:
                digest.update(json.dumps(record, ensure_ascii=False).encode())
                count += 1
    return header, count, digest.hexdigest()


def active_services(archive, day):
    stamp = day.strftime("%Y%m%d")
    weekday = ("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")[day.weekday()]
    active = set()
    if "calendar.txt" in archive.namelist():
        active.update(r["service_id"] for r in rows(archive, "calendar")
                      if r["start_date"] <= stamp <= r["end_date"] and r[weekday] == "1")
    if "calendar_dates.txt" in archive.namelist():
        for r in rows(archive, "calendar_dates"):
            if r["date"] == stamp:
                (active.add if r["exception_type"] == "1" else active.discard)(r["service_id"])
    return active


def reference(source, subset, agency, line, day, stations):
    """For feeds with explicit stop times and structured platform codes."""
    with ZipFile(source) as raw, ZipFile(subset) as small:
        zone, = {r["agency_timezone"] for r in rows(raw, "agency") if r["agency_id"] == agency}
        noon = datetime.combine(day, time(12), ZoneInfo(zone)).astimezone(timezone.utc)
        start = int(noon.timestamp()) - 43200
        active = active_services(raw, day)
        routes = {r["route_id"]: r for r in rows(raw, "routes")
                  if r["agency_id"] == agency and r["route_short_name"] == line}
        trips = {r["trip_id"]: r for r in rows(raw, "trips") if r["route_id"] in routes}
        require(trips, "No trips for this agency and line")
        for table, field, expected in (("routes", "route_id", routes), ("trips", "trip_id", trips)):
            actual = {r[field]: r for r in rows(small, table) if r[field] in expected}
            require(actual == expected, f"Source mismatch in {table}")
        stops = {r["stop_id"]: r for r in rows(small, "stops")}
        require(stops == {r["stop_id"]: r for r in rows(raw, "stops") if r["stop_id"] in stops},
                "Source mismatch in stops")
        digest = trip_digest(small, trips)
        require(digest == trip_digest(raw, trips), "Different stop_times rows")
        print(f"Matched {len(trips)} trips and {digest[1]} stop times", flush=True)
        times = defaultdict(list)
        for row in rows(small, "stop_times"):
            trip_id = row["trip_id"]
            if trip_id in trips and trips[trip_id]["service_id"] in active:
                times[trip_id].append(row)
    boards = {key: [] for key in stations}
    sequences = {}
    counts = {}
    for key in stations:
        group = stops[key].get("parent_station") or key
        codes = {s.get("platform_code") for s in stops.values()
                 if (s.get("parent_station") or s["stop_id"]) == group and s.get("platform_code")}
        counts[key] = len(codes)
    for trip_id, trip in times.items():
        trip.sort(key=lambda r: int(r["stop_sequence"]))
        terminal = stops[trip[-1]["stop_id"]]["stop_name"]
        for row in trip[:-1]:
            child = row["stop_id"]
            if row.get("pickup_type") == "1":
                continue
            stop = stops[child]
            for station in {child, stop.get("parent_station")} & boards.keys():
                hh, mm, ss = map(int, (row.get("departure_time") or row["arrival_time"]).split(":"))
                destination = row.get("stop_headsign") or trips[trip_id].get("trip_headsign") or terminal
                boards[station].append([trip_id, child, int(row["stop_sequence"]), start + 3600*hh + 60*mm + ss,
                                        stop.get("platform_code", ""), destination])
                if station not in sequences:
                    sequences[station] = [[r["stop_id"], int(r["stop_sequence"])] for r in trip]
    require(all(boards.values()), "Each requested board needs at least one valid departure")
    print("Expected departures per board:", [len(board) for board in boards.values()], flush=True)
    return dict(archive=str(subset.resolve()), date=day.isoformat(), line=line, boards=boards,
                tripSequences=sequences, platformCounts=counts)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("subset", type=Path)
    parser.add_argument("--agency-id", required=True)
    parser.add_argument("--line", required=True)
    parser.add_argument("--date", type=date.fromisoformat, required=True)
    parser.add_argument("--stop-id", action="append", required=True)
    args = parser.parse_args()
    case = reference(args.source, args.subset, args.agency_id, args.line, args.date, args.stop_id)
    with tempfile.TemporaryDirectory() as temp:
        path = Path(temp) / "case.json"
        path.write_text(json.dumps(case), encoding="utf-8")
        wrapper = "gradlew.bat" if os.name == "nt" else "gradlew"
        subprocess.run([str(ROOT / wrapper), ":app:testDebugUnitTest", "--tests",
                        "*GtfsArchiveComparisonTest", "--no-build-cache"], cwd=ROOT, check=True,
                       env=dict(os.environ, MITFAHRT_GTFS_CASE=str(path)))
