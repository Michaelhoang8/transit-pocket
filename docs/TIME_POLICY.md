# Calgary clock policy

Alberta no longer turns clocks back in November 2026. Its last clock jump was
8 March 2026 at 09:00 UTC, from 01:59:59 to 03:00 local time. The offset remains
UTC−06 afterward. The [Alberta government's guidance](https://www.alberta.ca/albertas-new-time-system-abt)
describes permanent Alberta Time (ABT); the [IANA 2026c release](https://www.iana.org/time-zones/releases/2026c)
records the rule change. The spring clock jump and the later legal adoption of
permanent time are different events.

An older local JDK and Android emulator still predicted a November fallback.
Hosted CI with newer timezone data exposed that discrepancy. Keeping the old
expectations would have shifted November and December departures by an hour.
The correction changes clock interpretation; original GTFS, schema and SQLite
projection bytes remain unchanged.

## App conversion contract

`ServiceTime` owns policy `Calgary-2026-1`. All board, trip, date-marker, preview and
query conversions go through it:

- Before `2026-03-08T09:00:00Z`, use historical `America/Edmonton` platform rules.
- At and after that instant, convert with UTC−06, including future dates under
  the currently verified permanent-time policy.
- Resolve local preview values before `2026-03-08T03:00` through historical rules.
  Gaps move forward and overlaps select the earlier offset, as in Java's resolver.
  Later local values use UTC−06.
- Compute each service-date epoch from local noon minus twelve elapsed hours.
  This remains essential on historical DST transition days.

The header uses ABT for the retained November/December timetable, and MDT for
the preceding 2026 daylight-time interval. That label boundary is a presentation
choice; it is not a claim about the date a statute was enacted.

| UTC instant | Calgary local clock |
| --- | --- |
| 2025-11-02 07:30 | 01:30, first occurrence |
| 2025-11-02 08:30 | 01:30, second occurrence |
| 2026-03-08 08:59:59 | 01:59:59 |
| 2026-03-08 09:00 | 03:00 |
| 2026-11-01 07:30 | 01:30 |
| 2026-11-01 08:30 | 02:30; no repeated hour |

## Independent verification and limits

The Python reference reads a pinned official IANA TZif file instead of the host's
timezone installation or the Kotlin adapter. It traverses the original GTFS CSV
to regenerate expected departures. Historical clock fixtures are explicitly
separate from the real October–December 2026 service feed.
The [reference source and reproducible compiler](../data/timezone/README.md)
record IANA 2026f, its licence, the exact TZif hash and 32 clock fixtures.

The app policy is deliberately scoped to Calgary. It is not a general timezone
database replacement. Older history is delegated to the platform; a future change
to Alberta's rules requires a reviewed app policy update and regenerated evidence.
An ordinary GTFS archive does not version the civil-time rules used by a device.
