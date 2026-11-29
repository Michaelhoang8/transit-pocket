"""Import regressions use a closed subset of genuine source rows.

Malformed variants are explicit test mutations, never presented as publisher data.
"""

import copy
import csv
import hashlib
import io
from pathlib import Path
import sqlite3
import sys
import tempfile
import unittest
import zipfile

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "scripts"))
from build_database import build, seconds


class DataBuildTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tables = {}
        cls.headers = {}
        with zipfile.ZipFile(ROOT / "data/CT_GTFS.zip") as archive:
            for name in [
                "agency",
                "calendar",
                "calendar_dates",
                "routes",
                "trips",
                "stops",
                "stop_times",
            ]:
                with io.TextIOWrapper(
                    archive.open(name + ".txt"), encoding="utf-8-sig", newline=""
                ) as stream:
                    reader = csv.DictReader(stream)
                    cls.headers[name] = reader.fieldnames
                    if name == "stop_times":
                        selected_trip = cls.tables["trips"][0]["trip_id"]
                        cls.tables[name] = [
                            row for row in reader if row["trip_id"] == selected_trip
                        ]
                    else:
                        cls.tables[name] = list(reader)
        selected = cls.tables["trips"][0]
        cls.tables["trips"] = [selected]
        cls.tables["routes"] = [
            r for r in cls.tables["routes"] if r["route_id"] == selected["route_id"]
        ]
        stop_ids = {r["stop_id"] for r in cls.tables["stop_times"]}
        cls.tables["stops"] = [r for r in cls.tables["stops"] if r["stop_id"] in stop_ids]
        cls.tables["shapes"] = []
        cls.headers["shapes"] = ["shape_id", "shape_pt_lat", "shape_pt_lon", "shape_pt_sequence"]

    def attempt(self, mutation=None, zip_mutation=None, expected_failure=None):
        tables = copy.deepcopy(self.tables)
        if mutation:
            mutation(tables)
        with tempfile.TemporaryDirectory(prefix="transit-import-") as temporary:
            folder = Path(temporary)
            source = folder / "source.zip"
            output = folder / "schedule.db"
            with zipfile.ZipFile(source, "w", compression=zipfile.ZIP_DEFLATED) as archive:
                for name, rows in tables.items():
                    fields = self.headers[name] + sorted(
                        {key for row in rows for key in row} - set(self.headers[name])
                    )
                    text = io.StringIO(newline="")
                    writer = csv.DictWriter(text, fieldnames=fields)
                    writer.writeheader()
                    writer.writerows(rows)
                    archive.writestr(name + ".txt", text.getvalue().encode())
                if zip_mutation:
                    zip_mutation(archive)
            digest = hashlib.sha256(source.read_bytes()).hexdigest()
            if expected_failure:
                with self.assertRaises(expected_failure):
                    build(source, output, digest)
                return
            record = build(source, output, digest)
            self.assertEqual(record["counts"]["trips"], 1)
            self.assertEqual(record["counts"]["stop_times"], len(tables["stop_times"]))
            db = sqlite3.connect(output)
            try:
                self.assertEqual(db.execute("PRAGMA foreign_key_check").fetchall(), [])
            finally:
                db.close()

    def test_complete_source_trip_builds(self):
        self.attempt()

    def test_unknown_stop_is_rejected(self):
        self.attempt(
            lambda t: t["stop_times"][0].update(stop_id="UNKNOWN"),
            expected_failure=sqlite3.IntegrityError,
        )

    def test_unknown_route_is_rejected(self):
        self.attempt(
            lambda t: t["trips"][0].update(route_id="UNKNOWN"),
            expected_failure=sqlite3.IntegrityError,
        )

    def test_unknown_service_is_rejected(self):
        self.attempt(
            lambda t: t["trips"][0].update(service_id="UNKNOWN"),
            expected_failure=sqlite3.IntegrityError,
        )

    def test_duplicate_trip_sequence_is_rejected(self):
        self.attempt(
            lambda t: t["stop_times"].append(t["stop_times"][0].copy()),
            expected_failure=sqlite3.IntegrityError,
        )

    def test_unsupported_pickup_rule_is_rejected(self):
        self.attempt(
            lambda t: t["stop_times"][0].update(pickup_type="2"),
            expected_failure=sqlite3.IntegrityError,
        )

    def test_departure_before_arrival_is_rejected(self):
        self.attempt(
            lambda t: t["stop_times"][0].update(departure_time="00:00:00"),
            expected_failure=sqlite3.IntegrityError,
        )

    def test_outside_profile_time_is_rejected(self):
        self.attempt(
            lambda t: t["stop_times"][0].update(departure_time="48:00:00"),
            expected_failure=ValueError,
        )

    def test_station_hierarchy_is_rejected(self):
        self.attempt(lambda t: t["stops"][0].update(location_type="1"), expected_failure=ValueError)

    def test_invalid_coordinate_is_rejected(self):
        self.attempt(
            lambda t: t["stops"][0].update(stop_lat="91"), expected_failure=sqlite3.IntegrityError
        )

    def test_null_byte_name_is_rejected(self):
        self.attempt(lambda t: t["stops"][0].update(stop_name="A\0B"), expected_failure=ValueError)

    def test_newline_identifier_is_rejected(self):
        self.attempt(lambda t: t["stops"][0].update(stop_id="A\nB"), expected_failure=ValueError)

    def test_parent_station_is_rejected(self):
        self.attempt(
            lambda t: t["stops"][0].update(parent_station="123"), expected_failure=ValueError
        )

    def test_stop_specific_headsign_is_rejected(self):
        self.attempt(
            lambda t: t["stop_times"][0].update(stop_headsign="Different terminus"),
            expected_failure=ValueError,
        )

    def test_continuous_pickup_is_rejected(self):
        self.attempt(
            lambda t: t["stop_times"][0].update(continuous_pickup="0"), expected_failure=ValueError
        )

    def test_flexible_window_is_rejected(self):
        self.attempt(
            lambda t: t["stop_times"][0].update(start_pickup_drop_off_window="08:00:00"),
            expected_failure=ValueError,
        )

    def test_calendar_invalid_day_flag_is_rejected(self):
        self.attempt(lambda t: t["calendar"][0].update(monday="2"), expected_failure=ValueError)

    def test_unsupported_archive_member_is_rejected(self):
        self.attempt(
            zip_mutation=lambda z: z.writestr("../escape.txt", "fixture"),
            expected_failure=ValueError,
        )

    def test_overnight_times_preserve_service_day_seconds(self):
        self.assertEqual(seconds("26:42:00"), 96120)

    def test_malformed_scheduled_times_are_rejected(self):
        for value in ["-1:00:00", "24:60:00", "12:00:60", "12:00", "00:00:00\n", " 12:00:00"]:
            with self.subTest(value=value), self.assertRaises(ValueError):
                seconds(value)


if __name__ == "__main__":
    unittest.main()
