#!/usr/bin/env python3
"""Build a local Mitfahrt timetable for one agency, without fetching or uploading data."""

import argparse
import csv
import io
import os
from pathlib import Path
import tempfile
import zipfile

MIB = 1024 * 1024
REQUIRED = {"agency", "routes", "trips", "stop_times", "stops"}
CALENDARS = {"calendar", "calendar_dates"}
SUPPORTED = REQUIRED | CALENDARS | {"feed_info", "attributions", "licenses"}


def rows(archive, infos, table):
    with archive.open(infos[table]) as stream:
        reader = csv.DictReader(io.TextIOWrapper(stream, encoding="utf-8-sig", newline=""))
        if not reader.fieldnames or len(set(reader.fieldnames)) != len(reader.fieldnames):
            raise ValueError(f"{table}.txt: ungültige Spalten")
        yield reader.fieldnames, reader


def subset(source, destination, agency, selected_routes=()):
    if destination.exists():
        raise FileExistsError(f"Zieldatei existiert bereits: {destination}")
    with zipfile.ZipFile(source) as src:
        infos = {}
        for info in src.infolist():
            if not info.filename.endswith(".txt") or info.filename[:-4] not in SUPPORTED:
                continue
            table = info.filename[:-4]
            if table in infos:
                raise ValueError(f"Doppelte Tabelle: {info.filename}")
            infos[table] = info
        if not REQUIRED.issubset(infos) or not CALENDARS.intersection(infos):
            raise ValueError("Erwartet ein GTFS-Archiv mit Tabellen auf der obersten Ebene.")
        if sum(info.file_size for info in infos.values()) > 1024 * MIB:
            raise ValueError("GTFS-Quelltabellen überschreiten 1 GiB.")
        with tempfile.TemporaryDirectory(dir=destination.parent) as tmp:
            result = Path(tmp) / "fahrplan.zip"
            with zipfile.ZipFile(result, "w", zipfile.ZIP_DEFLATED) as out:
                counts = {}
                written = 0

                def copy(table, predicate, *, fields=()):
                    nonlocal written
                    count = size = 0
                    with out.open(table + ".txt", "w") as stream:
                        for header, reader in rows(src, infos, table):
                            if not set(fields).issubset(header):
                                raise ValueError(f"{table}.txt: erforderliche Spalten fehlen.")
                            buffer = io.StringIO(newline="")
                            writer = csv.DictWriter(buffer, fieldnames=header)

                            def flush_row():
                                nonlocal size, written
                                data = buffer.getvalue().encode("utf-8")
                                size += len(data)
                                written += len(data)
                                if size > 100 * MIB or written > 200 * MIB:
                                    raise ValueError("Auswahl zu groß: bitte weniger Linien auswählen.")
                                stream.write(data)
                                buffer.seek(0)
                                buffer.truncate()

                            writer.writeheader()
                            flush_row()
                            for row in reader:
                                if None in row or None in row.values():
                                    raise ValueError(f"{table}.txt: ungültige Datenzeile {reader.line_num}.")
                                if predicate(row):
                                    writer.writerow(row)
                                    flush_row()
                                    count += 1
                    counts[table] = count
                    return count

                if not copy("agency", lambda r: r["agency_id"] == agency, fields=("agency_id",)):
                    raise ValueError(f"Betreiber nicht gefunden: {agency}")
                routes, trips, services, stops = set(), set(), set(), set()
                chosen = set(selected_routes)

                def route(r):
                    rid = r["route_id"]
                    if r["agency_id"] == agency and (not chosen or rid in chosen):
                        routes.add(rid)
                        return True
                    return False

                copy("routes", route, fields=("agency_id", "route_id"))
                if not routes or chosen - routes:
                    raise ValueError("Keine passenden Linien oder unbekannte Linien-ID: " + ", ".join(sorted(chosen - routes)))

                def trip(r):
                    if r["route_id"] not in routes:
                        return False
                    trips.add(r["trip_id"])
                    services.add(r["service_id"])
                    if len(trips) > 500_000:
                        raise ValueError("Zu viele Fahrten für Mitfahrt.")
                    return True

                copy("trips", trip, fields=("route_id", "trip_id", "service_id"))

                def stop_time(r):
                    if r["trip_id"] not in trips:
                        return False
                    if not r["stop_id"]:
                        raise ValueError("Der Mitfahrt-Import unterstützt nur Fahrten mit festen Haltestellen.")
                    stops.add(r["stop_id"])
                    return True

                if not copy("stop_times", stop_time, fields=("trip_id", "stop_id")):
                    raise ValueError("Die Auswahl enthält keine Haltezeiten.")
                parents = {}
                for header, reader in rows(src, infos, "stops"):
                    if "stop_id" not in header:
                        raise ValueError("stops.txt: stop_id fehlt.")
                    parents = {r["stop_id"]: r.get("parent_station") for r in reader}
                required_stops = set(stops)
                pending = list(stops)
                while pending:
                    stop = pending.pop()
                    if stop not in parents:
                        raise ValueError(f"Haltestelle fehlt: {stop}")
                    parent = parents[stop]
                    if parent and parent not in required_stops:
                        required_stops.add(parent)
                        pending.append(parent)
                if len(required_stops) > 100_000:
                    raise ValueError("Zu viele Haltestellen für Mitfahrt.")
                copy("stops", lambda r: r["stop_id"] in required_stops)
                if not sum(copy(table, lambda r: r["service_id"] in services, fields=("service_id",))
                           for table in sorted(CALENDARS.intersection(infos))):
                    raise ValueError("Die Auswahl enthält keine Verkehrstage.")
                for table in ("feed_info", "licenses"):
                    if table in infos:
                        copy(table, lambda _: True)
                if "attributions" in infos:
                    copy("attributions", lambda r:
                         (not r.get("agency_id") or r["agency_id"] == agency)
                         and (not r.get("route_id") or r["route_id"] in routes)
                         and (not r.get("trip_id") or r["trip_id"] in trips))
            if result.stat().st_size > 50 * MIB:
                raise ValueError("ZIP über dem 50-MiB-Limit der App. Bitte weniger Linien wählen.")
            os.link(result, destination)  # Atomic, and never overwrites an existing file.
    return counts


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("destination", type=Path)
    parser.add_argument("--agency-id", required=True)
    parser.add_argument("--route-id", action="append", default=[])
    args = parser.parse_args()
    try:
        counts = subset(args.source, args.destination, args.agency_id, args.route_id)
    except (OSError, ValueError, zipfile.BadZipFile, csv.Error) as exc:
        parser.exit(1, f"Kein Fahrplan erstellt: {exc}\n")
    print(f"{args.destination}: {counts['routes']} Linien, {counts['trips']} Fahrten, {counts['stops']} Haltestellen")


if __name__ == "__main__":
    main()
