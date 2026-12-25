"""Compare each mobile database row with its original publisher CSV row."""

import csv
import argparse
from datetime import date, datetime
import gzip
import hashlib
import io
import json
from pathlib import Path
import sqlite3
import zipfile

ROOT = Path(__file__).resolve().parents[1]


def sha(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--database", type=Path)
    parser.add_argument(
        "--report", type=Path, default=ROOT / ".runtime/projection-verification.json"
    )
    args = parser.parse_args()
    manifest = json.loads((ROOT / "data/database-manifest.json").read_bytes())
    database = args.database.resolve() if args.database else ROOT / ".runtime/build/schedule.sqlite"
    if args.database and not database.exists():
        raise FileNotFoundError(database)
    if not database.exists():
        database.parent.mkdir(parents=True, exist_ok=True)
        with (
            gzip.open(ROOT / "data/schedule.sqlite.gz", "rb") as source,
            database.open("wb") as output,
        ):
            total = 0
            while block := source.read(1024 * 1024):
                total += len(block)
                if total > manifest["database_bytes"]:
                    raise ValueError("Expanded database exceeds declared size")
                output.write(block)
    if not args.database:
        assert sha(database) == manifest["database_sha256"]
    assert sha(ROOT / "data/CT_GTFS.zip") == manifest["source_sha256"]
    assert sha(ROOT / "data/schedule.sqlite.gz") == manifest["compressed_sha256"]
    db = sqlite3.connect(database.as_uri() + "?mode=ro", uri=True)
    assert db.execute("PRAGMA application_id").fetchone() == (1414548308,)
    assert db.execute("PRAGMA user_version").fetchone() == (1,)
    assert db.execute("PRAGMA integrity_check").fetchone() == ("ok",)
    assert db.execute("PRAGMA foreign_key_check").fetchall() == []
    counts = {}
    with zipfile.ZipFile(ROOT / "data/CT_GTFS.zip") as archive:

        def rows(name):
            with io.TextIOWrapper(
                archive.open(name + ".txt"), encoding="utf-8-sig", newline=""
            ) as stream:
                yield from csv.DictReader(stream)

        def check(table, query, key, expected, source):
            count = 0
            for row in rows(source):
                actual = db.execute(query, key(row)).fetchall()
                assert actual == [expected(row)], (table, key(row))
                count += 1
            assert db.execute("SELECT COUNT(*) FROM " + table).fetchone()[0] == count, table
            counts[table] = count

        check(
            "stops",
            "SELECT stop_id,code,name,latitude,longitude FROM stops WHERE stop_id=?",
            lambda r: (r["stop_id"],),
            lambda r: (
                r["stop_id"],
                r["stop_code"],
                r["stop_name"],
                float(r["stop_lat"]),
                float(r["stop_lon"]),
            ),
            "stops",
        )
        check(
            "routes",
            "SELECT route_id,short_name,long_name,type,color,text_color FROM routes WHERE route_id=?",
            lambda r: (r["route_id"],),
            lambda r: (
                r["route_id"],
                r["route_short_name"],
                r["route_long_name"],
                int(r["route_type"]),
                r["route_color"],
                r["route_text_color"],
            ),
            "routes",
        )
        check(
            "trips",
            "SELECT trip_id,route_id,service_id,headsign,direction FROM trips WHERE trip_id=?",
            lambda r: (r["trip_id"],),
            lambda r: (
                r["trip_id"],
                r["route_id"],
                r["service_id"],
                r["trip_headsign"],
                int(r["direction_id"]) if r["direction_id"] else None,
            ),
            "trips",
        )

        # Deliberately separate conversion from the builder's parser.
        def seconds(value):
            return sum(int(n) * scale for n, scale in zip(value.split(":"), (3600, 60, 1)))

        check(
            "stop_times",
            "SELECT trip_id,sequence,stop_id,arrival_seconds,departure_seconds,pickup,dropoff,timepoint FROM stop_times WHERE trip_id=? AND sequence=?",
            lambda r: (r["trip_id"], int(r["stop_sequence"])),
            lambda r: (
                r["trip_id"],
                int(r["stop_sequence"]),
                r["stop_id"],
                seconds(r["arrival_time"]),
                seconds(r["departure_time"]),
                int(r["pickup_type"] or "0"),
                int(r["drop_off_type"] or "0"),
                int(r["timepoint"] or "1"),
            ),
            "stop_times",
        )

        def epoch_day(value):
            return (datetime.strptime(value, "%Y%m%d").date() - date(1970, 1, 1)).days

        days = ("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")
        check(
            "calendar",
            "SELECT service_id,weekday_mask,start_day,end_day FROM calendar WHERE service_id=?",
            lambda r: (r["service_id"],),
            lambda r: (
                r["service_id"],
                sum((2**i) * int(r[d]) for i, d in enumerate(days)),
                epoch_day(r["start_date"]),
                epoch_day(r["end_date"]),
            ),
            "calendar",
        )
        check(
            "calendar_dates",
            "SELECT service_id,day,exception FROM calendar_dates WHERE service_id=? AND day=?",
            lambda r: (r["service_id"], epoch_day(r["date"])),
            lambda r: (r["service_id"], epoch_day(r["date"]), int(r["exception_type"])),
            "calendar_dates",
        )
        agency = list(rows("agency"))
        assert db.execute("SELECT name,timezone FROM agency").fetchall() == [
            (agency[0]["agency_name"], agency[0]["agency_timezone"])
        ]
    services = {
        r[0]
        for r in db.execute(
            "SELECT service_id FROM calendar UNION SELECT service_id FROM calendar_dates"
        )
    }
    assert services == {r[0] for r in db.execute("SELECT service_id FROM services")}
    plans = [
        row[3]
        for row in db.execute(
            "EXPLAIN QUERY PLAN SELECT trip_id,sequence,departure_seconds FROM stop_times WHERE stop_id=? AND departure_seconds BETWEEN ? AND ? ORDER BY departure_seconds LIMIT 12",
            ("6822", 8 * 3600, 14 * 3600),
        )
    ]
    assert any("departures_by_stop" in plan for plan in plans)
    db.close()
    report = {
        "passed": True,
        "source_sha256": manifest["source_sha256"],
        "database_sha256": sha(database),
        "rows_compared": counts,
        "all_fields_match": True,
        "departure_query_plan": plans,
        "scope": "Every stored route, stop, trip, calendar and stop-time field checked directly against the publisher ZIP. Query plan is planner evidence, not measured device latency.",
    }
    args.report.parent.mkdir(parents=True, exist_ok=True)
    args.report.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(report))


if __name__ == "__main__":
    main()
