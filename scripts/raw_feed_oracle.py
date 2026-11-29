"""Generate independent departure expectations directly from publisher CSV rows.

This oracle neither imports the database builder nor reads its SQLite output.
Every instant is explicit; no live clock or locally selected timezone is used.
"""

import csv
from datetime import datetime, time, timedelta, timezone
import hashlib
import io
import json
from pathlib import Path
from zoneinfo import ZoneInfo
import zipfile

ROOT = Path(__file__).resolve().parents[1]
ZONE = ZoneInfo("America/Edmonton")
STOP_IDS = ["6822", "6831", "4934", "6815", "5251", "UNKNOWN"]
INSTANTS = [
    "2026-10-12T09:00:00-06:00",
    "2026-10-24T09:00:00-06:00",
    "2026-10-25T09:00:00-06:00",
    "2026-11-01T00:30:00-06:00",
    "2026-11-01T01:30:00-06:00",
    "2026-11-01T01:30:00-07:00",
    "2026-11-11T09:00:00-07:00",
    "2026-11-29T09:00:00-07:00",
    "2026-11-30T00:20:00-07:00",
    "2026-12-21T00:10:00-07:00",
    "2026-12-22T09:00:00-07:00",
]


def main():
    source = ROOT / "data/CT_GTFS.zip"
    with source.open("rb") as stream:
        source_hash = hashlib.file_digest(stream, "sha256").hexdigest()
    with zipfile.ZipFile(source) as archive:

        def rows(name):
            with io.TextIOWrapper(
                archive.open(name + ".txt"), encoding="utf-8-sig", newline=""
            ) as stream:
                yield from csv.DictReader(stream)

        calendars = {r["service_id"]: r for r in rows("calendar")}
        exceptions = {
            (r["service_id"], r["date"]): r["exception_type"] for r in rows("calendar_dates")
        }
        trips = {r["trip_id"]: r for r in rows("trips")}
        selected = {stop: [] for stop in STOP_IDS}
        for row in rows("stop_times"):
            if row["stop_id"] in selected:
                selected[row["stop_id"]].append(row)
    weekday = ["monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday"]

    def active(service, service_date):
        text = service_date.strftime("%Y%m%d")
        override = exceptions.get((service, text))
        if override is not None:
            return override == "1"
        row = calendars.get(service)
        return bool(
            row
            and row["start_date"] <= text <= row["end_date"]
            and row[weekday[service_date.weekday()]] == "1"
        )

    result = []
    for instant in INSTANTS:
        at = datetime.fromisoformat(instant).astimezone(timezone.utc)
        current_day = at.astimezone(ZONE).date()
        for stop in STOP_IDS:
            candidates = []
            # The accepted profile bounds times below48h; include neighbouring
            # service dates generously, then filter by actual elapsed instants.
            for delta in range(-3, 3):
                service_day = current_day + timedelta(days=delta)
                epoch = datetime.combine(service_day, time(12), ZONE).astimezone(
                    timezone.utc
                ) - timedelta(hours=12)
                for row in selected[stop]:
                    trip = trips[row["trip_id"]]
                    if row["pickup_type"] == "1" or not active(trip["service_id"], service_day):
                        continue
                    h, m, s = map(int, row["departure_time"].split(":"))
                    departure = epoch + timedelta(hours=h, minutes=m, seconds=s)
                    if not at <= departure < at + timedelta(hours=6):
                        continue
                    candidates.append(
                        {
                            "trip_id": row["trip_id"],
                            "sequence": int(row["stop_sequence"]),
                            "service_date": service_day.isoformat(),
                            "departure_epoch_seconds": int(departure.timestamp()),
                            "route_id": trip["route_id"],
                            "headsign": trip["trip_headsign"],
                            "timepoint": int(row["timepoint"] or "1"),
                        }
                    )
            candidates.sort(
                key=lambda row: (
                    row["departure_epoch_seconds"],
                    row["trip_id"],
                    row["sequence"],
                    row["service_date"],
                )
            )
            result.append(
                {
                    "stop_id": stop,
                    "at": instant,
                    "at_epoch_seconds": int(at.timestamp()),
                    "window_seconds": 21600,
                    "limit": 12,
                    "total_in_window": len(candidates),
                    "expected": candidates[:12],
                }
            )
    record = {
        "source_sha256": source_hash,
        "source": "Independent direct CSV traversal; no SQLite or implementation imports.",
        "timezone": "America/Edmonton",
        "epoch_rule": "Local noon converted to an instant, minus12 elapsed hours, plus scheduled seconds.",
        "query_cases": len(result),
        "expected_departures": sum(len(r["expected"]) for r in result),
        "cases": result,
    }
    (ROOT / "data/departure-oracle.json").write_text(
        json.dumps(record, indent=2, ensure_ascii=False) + "\n", encoding="utf-8"
    )
    print(
        json.dumps(
            {key: record[key] for key in ["query_cases", "expected_departures", "source_sha256"]}
        )
    )


if __name__ == "__main__":
    main()
