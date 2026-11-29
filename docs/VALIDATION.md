# Verification

Verification uses the original frozen Calgary ZIP and the real Kotlin/SQLite app
on an Android 15/API 35 x86_64 emulator. The emulator has two CPUs, 2 GB RAM,
WHPX acceleration and software graphics on Windows. These results do not establish
performance or accessibility conformance across physical devices.

## Data agreement

The independent Python comparator reads the publisher CSVs directly, rather than
reusing the Android importer. It compares every stored field and key for 927,070
stop-times, 27,634 trips, 6,213 stops, 261 routes, 10 calendar rows and 8 exceptions.
Both the bundled database and the database actually produced by Android pass.

- [Original projection](projection-verification.json)
- [Actual Android projection](validation/android-projection-verification.json)
- [Bundled 66-query comparison](validation/bundled-query-verification.json)
- [Android-imported 66-query comparison](validation/native-import-verification.json)

The 66 fixed cases have 463 expected departures, independently obtained through
raw-CSV calendar and stop-time traversal. They exercise holiday substitutions,
replacement service, the absence of a November 2026 fallback, unknown stops, dates
outside the feed and overnight service. All comparisons include trip identity,
service date, sequence, timestamp, source hash, headsign and exact/estimated status.
The bundled Android test also checks 32 independent IANA clock fixtures: 16
instant/local-offset cases, 8 service-noon epochs and 8 local-preview resolutions.
These include the genuine 2025 overlap and the March 2026 gap. Its report records
both the device's obsolete November offset and the app's corrected UTC−06 result.

Database byte layouts may differ across SQLite versions. The Android export has
its own recorded hash; agreement means all projected source fields match, not that
Android and desktop SQLite must emit identical pages.

## Executed checks

| Layer | Checks | Evidence |
| --- | --- | --- |
| Python | 20 importer and source-contract tests | [Output](validation/python-tests.log) |
| JVM | 17 tests for CSV bounds, current/historical time arithmetic, cancellation fencing and trip generation/boarding/date contracts | [JUnit results](validation/core-tests.xml), count bound in final manifest |
| Android | 19 instrumentation tests: 10 data/update, 6 network-fixture, 3 native UI | [Full output](validation/android-instrumentation.log), [source/APK hashes](validation/android-instrumentation.json) |
| Process recovery | Four deliberate process kills; each checked in a fresh instrumentation process | [Recovery record](validation/process-recovery.json) |
| User persistence | Actual force-stop and relaunch; saved stop and labelled preview visible in a different PID | [Restart record](validation/user-process-restart.json) |
| Publisher network | Explicit opt-in HTTPS execution through the app's updater | [Live result](validation/live-publisher-check.json) |

The Android suite covers reader leases across replacements, cross-generation trip
rejection, corrupted databases, interrupted updates, cancellation before and after
publication, an actual failed rename, and the four boarding/alighting flag pairs.
A blocked network callback test ensures cancellation cannot release shared update
ownership while a callback is still writing. HTTP fixture tests use local TLS;
they are distinct from the optional publisher request.

The crash harness kills a process at imported, installed, pointer-written and
renamed boundaries, and verifies the selected source in a new process. Fixture
databases deliberately change only source-identity metadata; they are **not actual
publisher revisions**. An injected exception after rename and before directory
sync tests result reconciliation. Neither this nor process termination simulates
physical power loss, storage-controller behaviour or an actual directory-fsync
failure.

## Native visual evidence

The Compose tests wait for displayed sheet content and frame synchronization
before native capture. Hardware Back dismisses the trip sheet without finishing
the activity; the activity remains resumed and survives recreation. Large-text
verification inspects the rendered text layout of the preview action at 200%.

| State | Actual screenshot |
| --- | --- |
| Departure board | [Board](screenshots/departure-board.png) |
| Search with distinct matching stop IDs | [Search](screenshots/stop-search.png) |
| Scheduled trip | [Trip](screenshots/trip-stops.png) |
| Source and update controls | [Schedule data](screenshots/schedule-data.png) |
| Overnight local dates | [Board](screenshots/overnight-board.png), [trip](screenshots/overnight-trip.png) |
| Theme and resizing | [Dark](screenshots/dark-board.png), [200% text](screenshots/large-font-board.png), [landscape](screenshots/landscape-board.png) |
| Fresh process | [Restored board](screenshots/restored-board.png) |

The [MP4](recordings/native-walkthrough.mp4) is an unedited native Android
`screenrecord` of an automated Compose workflow, with no generated frames or HTML
reconstruction. [Recording metadata](validation/recording.json) records its hash,
codec, dimensions and duration. Screens use explicit historical preview rather
than presenting retained timetable values as current live arrivals.

## Measurement and reproducibility limits

The query JSON retains nanoseconds for 66 sequential requests on one acquired
database generation. These observations exclude comparison work and make no
controlled cold-cache, production throughput or device-wide latency claim. The
Android import report separately retains its measured import duration.

The CI workflow builds actual APKs and runs the deterministic suite on a Linux
API 35 emulator, then repeats full-field reconciliation and controlled crash
recovery. Source data and expected queries are frozen; live publisher availability
is not a CI dependency. The workflow is checked in, while hosted execution is
reported by GitHub after publication.

See [runbook](RUNBOOK.md) for exact commands and [toolchain](TOOLCHAIN.md) for pins.
The [evidence manifest](validation/evidence-manifest.json) binds current source,
data, logs, screenshots and recording bytes. It rejects stale Android source
hashes, missing/failed required evidence and public artifacts above 50 MB.
