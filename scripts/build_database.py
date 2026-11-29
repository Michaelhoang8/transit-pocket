"""Build a bounded, indexed offline projection from the pinned publisher ZIP.

The original ZIP retains all source fields. The mobile database omits shape
geometry and unused descriptive columns; it preserves every departure record.
"""

from __future__ import annotations
import csv
from datetime import date, datetime
import gzip
import hashlib
import io
import json
from pathlib import Path
import re
import sqlite3
import zipfile

ROOT = Path(__file__).resolve().parents[1]
EPOCH = date(1970, 1, 1)
MAX_ZIP = 50_000_000
MAX_UNPACKED = 200_000_000
FILES = {
    "agency.txt",
    "stops.txt",
    "routes.txt",
    "trips.txt",
    "calendar.txt",
    "calendar_dates.txt",
    "stop_times.txt",
    "shapes.txt",
}


def digest(path):
    with Path(path).open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def day(value):
    if not re.fullmatch(r"[0-9]{8}", value):
        raise ValueError("Expected YYYYMMDD")
    return (datetime.strptime(value, "%Y%m%d").date() - EPOCH).days


def seconds(value):
    if not re.fullmatch(r"[0-9]{1,2}:[0-5][0-9]:[0-5][0-9]", value):
        raise ValueError("Invalid scheduled time")
    h, m, s = map(int, value.split(":"))
    if h >= 48:
        raise ValueError("This feed profile supports times below 48 hours")
    return h * 3600 + m * 60 + s


def text(value, maximum=300, required=True):
    if (
        value is None
        or len(value) > maximum
        or any(ord(c) < 32 or ord(c) == 127 for c in value)
        or (required and not value)
    ):
        raise ValueError("Invalid source text")
    return value


def identifier(value):
    return text(value, 160)


def integer(value):
    if not re.fullmatch(r"[0-9]{1,9}", value):
        raise ValueError("Invalid nonnegative integer")
    return int(value)


def build(zip_path, output, expected_sha):
    zip_path, output = Path(zip_path), Path(output)
    if zip_path.stat().st_size > MAX_ZIP or digest(zip_path) != expected_sha:
        raise ValueError("Source ZIP size/hash mismatch")
    output.parent.mkdir(parents=True, exist_ok=True)
    if output.exists():
        raise ValueError("Build output must be a new file")
    counts = {}
    with zipfile.ZipFile(zip_path) as archive:
        members = archive.infolist()
        if (
            len(members) != len({m.filename for m in members})
            or {m.filename for m in members} != FILES
        ):
            raise ValueError("Unexpected or duplicate archive member")
        if sum(m.file_size for m in members) > MAX_UNPACKED or any(
            m.flag_bits & 1 for m in members
        ):
            raise ValueError("Archive expansion/encryption differs from profile")

        def rows(name):
            count = 0
            with io.TextIOWrapper(archive.open(name), encoding="utf-8-sig", newline="") as stream:
                reader = csv.DictReader(stream)
                if not reader.fieldnames or len(set(reader.fieldnames)) != len(reader.fieldnames):
                    raise ValueError("Duplicate or missing CSV headers")
                for row in reader:
                    count += 1
                    if count > 1_500_000 or None in row or any(v is None for v in row.values()):
                        raise ValueError("CSV shape/row limit")
                    yield row
            counts[name] = count

        db = sqlite3.connect(output)
        try:
            db.execute("PRAGMA journal_mode=DELETE")
            db.executescript((ROOT / "data/schema.sql").read_text(encoding="utf-8"))
            with db:
                agency = list(rows("agency.txt"))
                if len(agency) != 1 or agency[0]["agency_timezone"] != "America/Edmonton":
                    raise ValueError("Expected one Calgary timezone")
                db.execute(
                    "INSERT INTO agency VALUES(?,?)",
                    (text(agency[0]["agency_name"]), agency[0]["agency_timezone"]),
                )

                def stop_values():
                    for r in rows("stops.txt"):
                        if r["location_type"] not in ("", "0"):
                            raise ValueError("Station hierarchy is outside this profile")
                        if r.get("parent_station"):
                            raise ValueError("Station hierarchy is outside this profile")
                        yield (
                            identifier(r["stop_id"]),
                            text(r["stop_code"], 80, False),
                            text(r["stop_name"]),
                            float(r["stop_lat"]),
                            float(r["stop_lon"]),
                        )

                db.executemany("INSERT INTO stops VALUES(?,?,?,?,?)", stop_values())

                def route_values():
                    for r in rows("routes.txt"):
                        if any(
                            r.get(key, "") not in ("", "1")
                            for key in ["continuous_pickup", "continuous_drop_off"]
                        ):
                            raise ValueError("Continuous pickup is outside this profile")
                        for color in [r["route_color"], r["route_text_color"]]:
                            if color and not re.fullmatch(r"[A-Fa-f0-9]{6}", color):
                                raise ValueError("Invalid route color")
                        yield (
                            identifier(r["route_id"]),
                            text(r["route_short_name"], 80, False),
                            text(r["route_long_name"]),
                            integer(r["route_type"]),
                            r["route_color"],
                            r["route_text_color"],
                        )

                db.executemany("INSERT INTO routes VALUES(?,?,?,?,?,?)", route_values())
                calendars = list(rows("calendar.txt"))
                exceptions = list(rows("calendar_dates.txt"))
                services = {identifier(r["service_id"]) for r in calendars + exceptions}
                db.executemany("INSERT INTO services VALUES(?)", [(s,) for s in sorted(services)])
                weekdays = [
                    "monday",
                    "tuesday",
                    "wednesday",
                    "thursday",
                    "friday",
                    "saturday",
                    "sunday",
                ]
                for r in calendars:
                    if any(r[w] not in ("0", "1") for w in weekdays):
                        raise ValueError("Invalid weekday flag")
                    mask = sum(int(r[w]) << i for i, w in enumerate(weekdays))
                    db.execute(
                        "INSERT INTO calendar VALUES(?,?,?,?)",
                        (r["service_id"], mask, day(r["start_date"]), day(r["end_date"])),
                    )
                db.executemany(
                    "INSERT INTO calendar_dates VALUES(?,?,?)",
                    [
                        (r["service_id"], day(r["date"]), integer(r["exception_type"]))
                        for r in exceptions
                    ],
                )
                db.executemany(
                    "INSERT INTO trips VALUES(?,?,?,?,?)",
                    (
                        (
                            identifier(r["trip_id"]),
                            identifier(r["route_id"]),
                            identifier(r["service_id"]),
                            text(r["trip_headsign"], 300, False),
                            integer(r["direction_id"]) if r["direction_id"] else None,
                        )
                        for r in rows("trips.txt")
                    ),
                )

                def departure_values():
                    for r in rows("stop_times.txt"):
                        if r.get("stop_headsign"):
                            raise ValueError("Stop-specific headsign is outside this profile")
                        if any(
                            r.get(key, "") not in ("", "1")
                            for key in ["continuous_pickup", "continuous_drop_off"]
                        ):
                            raise ValueError("Continuous pickup is outside this profile")
                        if any(
                            r.get(key)
                            for key in [
                                "start_pickup_drop_off_window",
                                "end_pickup_drop_off_window",
                                "location_group_id",
                                "location_id",
                            ]
                        ):
                            raise ValueError("Flexible pickup is outside this profile")
                        yield (
                            identifier(r["trip_id"]),
                            integer(r["stop_sequence"]),
                            identifier(r["stop_id"]),
                            seconds(r["arrival_time"]),
                            seconds(r["departure_time"]),
                            integer(r["pickup_type"] or "0"),
                            integer(r["drop_off_type"] or "0"),
                            integer(r["timepoint"] or "1"),
                        )

                db.executemany("INSERT INTO stop_times VALUES(?,?,?,?,?,?,?,?)", departure_values())
                db.executemany(
                    "INSERT INTO metadata VALUES(?,?)",
                    [
                        ("source_sha256", expected_sha),
                        ("schema_version", "1"),
                        ("timezone", "America/Edmonton"),
                        ("time_epoch", "service-day local noon minus 12 elapsed hours"),
                        ("origin", "City of Calgary scheduled GTFS"),
                        (
                            "max_departure_seconds",
                            str(
                                db.execute(
                                    "SELECT MAX(departure_seconds) FROM stop_times"
                                ).fetchone()[0]
                            ),
                        ),
                    ],
                )
            if (
                db.execute("PRAGMA integrity_check").fetchone()[0] != "ok"
                or db.execute("PRAGMA foreign_key_check").fetchall()
            ):
                raise ValueError("Database integrity failed")
            backwards = db.execute(
                "SELECT COUNT(*) FROM (SELECT arrival_seconds,LAG(departure_seconds) OVER(PARTITION BY trip_id ORDER BY sequence) AS prior FROM stop_times) WHERE arrival_seconds<prior"
            ).fetchone()[0]
            if backwards:
                raise ValueError("Trip time regresses")
            db.execute("ANALYZE")
            db.commit()
            stats = {
                table: db.execute("SELECT COUNT(*) FROM " + table).fetchone()[0]
                for table in [
                    "stops",
                    "routes",
                    "trips",
                    "services",
                    "calendar",
                    "calendar_dates",
                    "stop_times",
                ]
            }
        finally:
            db.close()
    return {
        "source_sha256": expected_sha,
        "schema_sha256": digest(ROOT / "data/schema.sql"),
        "database_sha256": digest(output),
        "database_bytes": output.stat().st_size,
        "counts": stats,
        "source_rows_read": counts,
        "omitted": "Shape geometry and unused descriptive columns; all stop-times retained.",
        "date_encoding": "Days since 1970-01-01. Weekday mask bit 0 Monday through bit 6 Sunday.",
        "application_id": 1414548308,
        "schema_version": 1,
    }


def main():
    manifest = json.loads((ROOT / "data/source-manifest.json").read_bytes())
    output = ROOT / ".runtime/build/schedule.sqlite"
    if output.exists():
        # Only replace this exact disposable build file, never a user database.
        assert output.resolve().parent == (ROOT / ".runtime/build").resolve()
        output.unlink()
    record = build(ROOT / "data/CT_GTFS.zip", output, manifest["sha256"])
    packed = ROOT / "data/schedule.sqlite.gz"
    with (
        output.open("rb") as source,
        packed.open("wb") as destination,
        gzip.GzipFile(
            filename="", mode="wb", fileobj=destination, mtime=0, compresslevel=9
        ) as compressed,
    ):
        while chunk := source.read(1024 * 1024):
            compressed.write(chunk)
    record.update(compressed_bytes=packed.stat().st_size, compressed_sha256=digest(packed))
    (ROOT / "data/database-manifest.json").write_text(
        json.dumps(record, indent=2) + "\n", encoding="utf-8"
    )
    print(json.dumps(record))


if __name__ == "__main__":
    main()
