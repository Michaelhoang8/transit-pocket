# Offline schedule data

The app's source is a publisher ZIP downloaded directly from the City of Calgary,
containing UTF-8 CSV files in GTFS format. It is scheduled service, not vehicle
observations. The original ten-megabyte archive remains in the repository with
its download URL, retrieval time and SHA-256 in `data/source-manifest.json`.

The snapshot contains 261 routes, 6,213 stops, 27,634 trips and 927,070 stop-time
rows. The dated service calendars span 13 October through 20 December 2026;
overnight departures may extend beyond a service date. A later clock must not
silently reinterpret this historical snapshot as a current timetable.

## Stored projection

`data/schema.sql` defines SQLite schema version 1 and application ID 1414548308.
`scripts/build_database.py` produces a 61,431,808-byte read-only database and a
16,392,296-byte deterministic gzip asset. `data/database-manifest.json` binds the
database, compressed asset, schema and original ZIP by hash.

The projection preserves every stop-time row and its trip, route, stop, pickup,
drop-off and timepoint fields. Shape geometry and unused descriptions remain in
the original ZIP but are not used by the departure board. The original dataset
has no station hierarchy. Distinct stop IDs with the same name remain distinct.

Calendar dates use epoch-day integers. Weekday mask bit 0 is Monday and bit 6 is
Sunday. A dated exception overrides regular weekday service: type 1 adds service
and type 2 removes it. Services appearing only in date exceptions are representable.

Times are integer seconds associated with a service date. The conversion to an
instant follows the [GTFS reference](https://gtfs.org/documentation/schedule/reference/):
take local noon in the agency timezone, subtract twelve elapsed hours, then add
the scheduled seconds. The timezone is `America/Edmonton`. This differs from
assuming that every local day begins at an interchangeable midnight during DST
transitions. Queries must also consider neighbouring service dates.

The app's [Calgary clock policy](TIME_POLICY.md) follows Alberta's permanent
UTC−06 rule after the last spring clock jump in March 2026, including on devices
with obsolete timezone data. There is no November 2026 fallback. The independent
Python oracle uses pinned official IANA data rather than the host timezone package.

There are 23,402 source times at or beyond 24:00:00; the maximum is 26:42:00.
Exactly 198 rows prohibit pickup. Of the full set, 768,702 are publisher-provided
estimated timepoints and 158,368 are exact timepoints. Estimated entries need a
visible distinction. Neither type is a live arrival prediction.

The accepted import profile requires one Calgary agency timezone, route types
0 or 3, stop location type 0, pickup/drop-off types 0 or 1, and times below 48
hours. Unsupported data must be rejected explicitly. There is no interpolation
of missing times, frequency-service expansion, flexible pickup window, station
hierarchy inference or inferred accessibility information.

Both importers also reject control characters in domain identifiers/text,
nonempty parent-station references or stop-specific headsigns, and continuous
pickup/drop-off other than the disabled/default value. Quoted CSV newlines can
be parsed, but are not accepted in this constrained identifier/name profile.
Unsupported fields must not silently change the displayed route destination.

## Verification

`scripts/verify_projection.py` compares every stored field with its original CSV
row and checks foreign keys and database integrity. It also records the actual
SQLite query plan for the stop/departure index. The plan does not measure device
latency. `tests/test_data_build.py` uses a complete real trip and explicitly
mutated copies to exercise malformed references, times, coordinates and inputs.

`scripts/raw_feed_oracle.py` independently traverses the original CSV files and
does not use the builder or database. Its 66 fixed query cases compare 463 expected
departures and cover the 2026 permanent-time boundary,
overnight service, real holiday exceptions, replacement calendars, unknown
stops and out-of-range dates. The six-hour window is lower-bound inclusive and
upper-bound exclusive. Results sort by departure instant, trip ID, stop sequence
and service date; the first twelve form the visible expectation.
Separate historical clock fixtures exercise the actual repeated hour in 2025.

Contains information licensed under the Open Government Licence – City of Calgary.
See [data terms](../data/LICENSE.txt) and the [official dataset](https://data.calgary.ca/Transportation-Transit/Calgary-Transit-Scheduling-Data/npk7-z3bj).
