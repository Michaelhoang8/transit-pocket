# Architecture

## Application boundary

Compose renders an immutable `BoardState`. `TransitViewModel` coordinates selection,
preview time, searches, trip details and deliberate feed refresh. It collects no
location or account information. The default clock is current UTC, converted to
the agency timezone for display. A separately visible preview state selects an
explicit instant without changing the device clock.

`core/` contains platform-independent service-time calculations, the departure
query contract, the bounded CSV reader and the latest-request generation fence.
`app/` supplies Android SQLite, durable choices, HTTPS transport and native UI.
The network boundary is a published GTFS archive download, not an invented REST
backend or a vehicle-tracking service.

## Schedule queries

The pinned projection preserves all 927,070 stop-time rows and all stop IDs. A
read lease opens one immutable database generation. SQL uses the stop/time index,
joins routes and trips, excludes prohibited pickup, and applies dated exceptions
before weekday calendars. Calendar-only and exception-only services are supported.

The Kotlin core considers neighbouring service dates, computes each date's epoch
as local noon minus twelve elapsed hours, then adds scheduled seconds. This handles
24+ hour values and daylight-saving transitions. Queries use a lower-inclusive,
upper-exclusive six-hour window, deterministic tie order and a twelve-row board
limit. The time conversion is not ordinary wall-clock midnight arithmetic.

All conversions use the [versioned Calgary clock policy](TIME_POLICY.md).
Historical platform rules apply before the final March 2026 clock jump; later
instants and local previews use the current permanent UTC−06 offset. This avoids
the obsolete November fallback still present on some supported Android devices.
The raw-CSV reference uses independent pinned IANA TZif rules.

Rows preserve the publisher's exact/estimated timepoint flag. Trip details carry
both pickup and drop-off permissions, including the supported case where neither
boarding nor alighting is allowed. A departure also carries its source hash; a
trip lookup against a different source is rejected rather than mixing generations
that happen to reuse a trip ID. Next-day labels show the actual local date.

## UI lifetime and persistence

`LatestRequest` combines coroutine cancellation with a monotonic request generation.
A late cancellation-uncooperative search cannot publish over a newer result.
Board, search and trip requests have separate fences. Publishing a new feed cancels
and clears obsolete trip/search state, then refreshes the board and any open search.
Errors are surfaced through a snackbar as well as the data view where appropriate.

Compose collects state with lifecycle awareness, and the visible board refreshes
its clock while the activity is started. SavedStateHandle retains small transient
choices through activity recreation. A separate SQLite user store durably retains
selected stop, preview instant and saved stop IDs across process death. Choice
writes are serialized, and the UI acknowledges them after the database write.
Replacing a timetable never replaces this user store.

## Update transaction

An explicit user action downloads the real publisher's HTTPS URL. Redirect count,
scheme, timeout and response size are bounded. Downloads use a unique temporary
file per attempt. The cancellation handler cancels the OkHttp call, and ownership
is retained until the callback has unwound, even if the awaiting coroutine has
already been cancelled. Cleanup cannot race a callback that still owns file I/O.

The ZIP importer requires the supported eight-member profile, checks expansion,
CSV width/field/row bounds and CRCs, rejects unsupported semantic features, and
writes a fresh staging database. Constraints, foreign-key checks, time ordering,
schema identity and database integrity are checked before activation. The database
page budget bounds staging growth. No unknown feed feature is silently expanded
into invented stop times.

Publication follows this sequence:

1. Validate and fsync the staging database.
2. Install it under its SHA-256 filename and sync the directory. A pending-generation
   guard protects this file from reader-triggered cleanup.
3. Check cancellation immediately before commit.
4. In a non-cancellable commit section, write a temporary pointer, call throwing
   `FileDescriptor.sync()`, and perform checked same-directory `Os.rename()`.
5. After successful rename, update the in-memory generation, then sync the directory.

The rename is the publication point. A pre-rename failure leaves both active
pointers old. A post-rename interruption is reconciled as an accepted new generation;
it must not be described as an aborted update. Android `AtomicFile.finishWrite`
is deliberately not used as a success signal because it can log failures without
throwing. Callers reconcile the accepted source hash if cancellation interrupts
return from the commit section.

The old generation remains readable through existing leases. Cleanup retains the
active generation, its predecessor and any leased generation. A new process checks
the accepted pointer and hash before opening it. Corruption fails closed; it does
not silently install a different timetable. This is a single application-process
writer design, not a multi-process database coordination service.

## Evidence boundaries

The independent Python oracle reads original CSV and does not use the Kotlin or
SQLite query implementation. Android instrumentation checks both bundled and newly
imported databases against its 66 cases. The exported Android-built database is
then compared field by field with the original source using a separate Python
reader. Performance records contain measured emulator query times and their exact
scope; planner evidence is not presented as device latency.

Recovery tests deliberately mutate provenance metadata and terminate a test process
at known boundaries. They are controlled fixtures, not publisher revisions. A
post-rename injected IOException models interruption at that boundary; it does not
prove physical power-loss durability or reproduce every filesystem failure.
