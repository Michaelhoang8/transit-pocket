# Transit Pocket

Native Android departure boards for Calgary's published transit timetable. Search
all **6,213 stops**, save the ones you use, and inspect a scheduled trip without a
network connection. Kotlin, Jetpack Compose, coroutines and SQLite power the app.

<p>
  <img src="docs/screenshots/departure-board.png" width="270" alt="Native scheduled departure board with an explicitly labelled historical preview">
  <img src="docs/screenshots/trip-stops.png" width="270" alt="Native trip sheet showing scheduled stops and times">
  <img src="docs/screenshots/overnight-board.png" width="270" alt="Overnight departures with explicit next-day date markers">
</p>

[Actual Android walkthrough](docs/recordings/native-walkthrough.mp4) ·
[Run and reproduce](docs/RUNBOOK.md) · [Verification](docs/VALIDATION.md) ·


## Why is my plane late?

Usually because it was late somewhere else first. This page follows real planes through their day,
using all **336,776 flights that left New York in 2013**, and then lets you write the schedule yourself.

![Following one plane through its day, then sharing out spare time to keep four trips on schedule](docs/screenshots/late-plane.webp)

- **Take the early one.** 8% of flights due out before 7 a.m. left 15 or more minutes late. By 8 p.m. it was 37%.
- **Lateness gets handed on.** When a plane landed on time, its next flight left late 17% of the time. When it
  landed over an hour late, that was 85%.
- **Spare time works best shared out.** In the schedule puzzle, three hours split evenly between trips beats
  putting it all at the start or saving it all for the evening.

Open [`lateplane/index.html`](lateplane/index.html) in a browser. It is one file and works offline.
Rebuild it with `python -m lateplane.build`.

<details>
<summary>How it works and where it falls short</summary>

- A plane's tail number links its flights through the day. The next flight counts when it leaves the same
  airport on the same day with up to four hours to spare: 54,306 pairs.
- The records only cover flights **leaving** New York. The trip home is estimated from the flying time out, plus
  30 minutes of taxiing and 35 minutes on the ground at each end. So "spare time" is an estimate too.
- The knock-on numbers show what tends to happen together. Bad weather can delay a plane and also its next
  flight, so not all of it is handed on by the plane.
- The puzzle draws each trip's own delay from real flights and passes on whatever the spare time does not soak up.
  It is too hopeful: for planes landing 30 to 60 minutes late with about 45 minutes to spare, it expects 34% of
  next flights to be late, and the records show 59%. Use it to compare plans, not to predict a day.
- Cancelled flights are left out of the delay figures.
- The tests rebuild the hourly and knock-on tables a second way from the raw rows, and check the puzzle against
  days worked out by hand.

Flights come from the U.S. Bureau of Transportation Statistics through the
[nycflights13](https://github.com/tidyverse/nycflights13) package (CC0). The typeface is
[Lexend](https://github.com/googlefonts/lexend) (SIL Open Font License).

</details>

## What is implemented

- A stop-first departure board, searchable stop picker, persistent saved stops,
  trip stop list, source details and an explicit historical-preview mode.
- The complete retained feed: **927,070 stop-times, 27,634 trips and 261 routes**.
  Duplicate stop names remain distinct by ID; estimated and exact timetable
  timepoints are labelled separately.
- Calendar exceptions, Calgary's current permanent Alberta Time policy and GTFS times after
  midnight. Dates appear beside overnight times instead of silently implying the
  previous day.
- A real HTTPS update path with bounded streaming CSV/ZIP import, relational
  validation and immutable database generations. Existing readers keep their
  leased generation while a checked atomic pointer activates a complete update.
- Lifecycle-aware state, cancelled/stale-query suppression, durable user choices,
  and generation-fenced trip navigation. Errors are visible; an interrupted
  update reconciles whether publication already happened.

## Source and scope

The [City of Calgary GTFS dataset](https://data.calgary.ca/Transportation-Transit/Calgary-Transit-GTFS/npk7-z3bj)
was retrieved on **29 November 2026** under the Open Government Licence – City of
Calgary. The original ZIP, source hashes, exact schema, reproducible importer and
independent raw-feed query expectations are included. Its service calendars span
**13 October–20 December 2026**, with overnight service potentially continuing into
21 December. The app defaults to current time; retained screenshots deliberately
use a clearly labelled historical preview.

This is scheduled service. It does not provide live vehicle positions, arrival
predictions, route planning or an affiliation with Calgary Transit. Later publisher
feeds that exceed the supported profile fail explicitly instead of silently losing
unsupported semantics. See [data contract](docs/DATA_CONTRACT.md),
[licence](data/LICENSE.txt) and [source audit](docs/source-audit.json).
The [Calgary clock policy](docs/TIME_POLICY.md) is checked against pinned official
IANA 2026f rules, including devices that still predict an obsolete November fallback.

## Engineering evidence

The retained Android database is compared **field for field** with the original
publisher CSVs. A separate raw-CSV traversal supplies 66 calendar/time-zone query
cases and 463 expected departures; both the bundled database and the database
actually imported on Android must agree. Tests exercise cancelled requests,
reader leases, malformed inputs, pointer failures and fresh-process recovery.

Retained verification passes **20 Python tests, 17 JVM tests and 19 Android
instrumentation tests**, plus four deliberate process-death/recovery pairs and a
real publisher HTTPS request. The native UI checks operate Compose on an actual API 35 emulator, including
hardware Back, recreation, dark mode, 200% font scaling, landscape and overnight
dates. Screenshots and the recording come from that Android runtime. The
[verification record](docs/VALIDATION.md) distinguishes executed checks, controlled
fault fixtures and the limits of emulator measurements.

## Build

Use JDK 21, Android SDK platform 36/build tools 35.0.0, and an API 30+ device.
Gradle 8.13 and the formatter are checksum pinned.

```sh
bash gradlew --no-daemon :core:test :app:assembleDebug :app:assembleDebugAndroidTest
python -m unittest discover -s tests -v
python scripts/verify_projection.py
```

On Windows, use `gradlew.bat`. The [runbook](docs/RUNBOOK.md) covers installation,
device selection, actual Android tests, update verification and recovery checks.
The [architecture](docs/ARCHITECTURE.md) explains the time and publication contracts;
the [toolchain](docs/TOOLCHAIN.md) records exact dependencies.
