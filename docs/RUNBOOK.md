# Runbook

## Build and open

Use JDK 21, Python 3.12+, Android SDK platform 36, build tools 35.0.0, and an Android
11/API 30 or newer device. Verification uses an API 35 emulator. Set `JAVA_HOME`
and `ANDROID_HOME` for your installed tools, or let Android Studio create an
untracked `local.properties`. Do not commit machine paths or signing material.

From PowerShell:

```powershell
.\gradlew.bat --no-daemon :core:test :app:assembleDebug :app:assembleDebugAndroidTest
adb devices
adb -s emulator-5554 install -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5554 shell am start -n ca.transitpocket/.MainActivity
```

Replace `emulator-5554` with the device you deliberately selected. POSIX shells use
`bash gradlew` for the same tasks. The app installs a verified bundled database on
first launch and remains usable offline. Search a stop by name or number; distinct
stop IDs remain separate even when their names match.

The production default is current time. To inspect the retained October–December
2026 schedule later, open **Schedule data → Choose preview date and time**. The
board explicitly labels historical preview. Historical ambiguous local preview
times use Java's earlier-offset policy. The header displays ABT for the retained
November/December schedule, which has no fallback under Alberta's current rules.
See the [clock policy](TIME_POLICY.md) for historical DST tests and the independent
IANA reference.

## Reproduce data and correctness

```sh
python -m unittest discover -s tests -v
python scripts/verify_projection.py
python scripts/raw_feed_oracle.py
```

`verify_projection.py` expands the committed verified gzip into ignored `.runtime/`
if needed and compares every stored source field. `raw_feed_oracle.py` regenerates
the independent query expectations from the committed original ZIP. The original
source and schema hashes must remain consistent with the manifests.

`python scripts/build_database.py` rebuilds the projection and deterministic gzip.
It replaces only its exact disposable build database. Rebuilding with a different
SQLite version may produce different database bytes while preserving all fields;
review hashes and full-field reconciliation before accepting a new asset. The
verified committed asset is the default review path.

## Actual Android tests

After building both APKs and starting a chosen emulator:

```sh
python scripts/android_checks.py --serial emulator-5554 --install --collect --capture
python scripts/verify_projection.py --database .runtime/android-import.sqlite --report docs/validation/android-projection-verification.json
python scripts/recovery_checks.py --serial emulator-5554
```

Pass `--adb /path/to/adb` if it is not on PATH. Every device command uses the explicit
serial. The harness does not create/stop an emulator or restart the shared adb
server. It runs real instrumentation and verifies the returned test statuses;
process exit code alone is not accepted as evidence. The exported native database
is read through `run-as` from the debug app's internal cache, checked for a SQLite
header and matched to the digest reported by the Android test.

`--capture` takes native screenshots while exercising Compose. The UI tests include
recreation, normal/dark themes, 200% font scaling, landscape and an overnight preview.
The dedicated recovery harness expects controlled test-process deaths and then
starts a fresh process to verify the accepted generation at each boundary. It
preserves the normal app's user store.

After a successful UI workflow, record the native interactions and verify saved
choices across an actual application process restart:

```sh
python scripts/record_ui.py --serial emulator-5554
python scripts/persistence_check.py --serial emulator-5554
```

Recording requires `ffprobe` from FFmpeg on PATH (or `--ffprobe /path/to/ffprobe`).
It uses Android's native `screenrecord`, a unique output path and bounded process
cleanup; it does not stop the emulator. The persistence probe expects the UI
workflow to have selected and saved stop 6822 in explicitly labelled preview mode.

The default suite excludes `LivePublisherTest` and `CrashRecoveryTest`. The latter
is run only by the recovery harness. To deliberately verify the real network path:

```sh
adb -s emulator-5554 shell am instrument -w -r -e class ca.transitpocket.LivePublisherTest -e livePublisher true ca.transitpocket.test/androidx.test.runner.AndroidJUnitRunner
adb -s emulator-5554 pull /sdcard/Android/data/ca.transitpocket/files/live-publisher-check.json docs/validation/live-publisher-check.json
```

An assumed/skipped live test is not successful network evidence. CI uses local
HTTPS fixtures and the frozen original feed; it does not depend on the publisher
being available or unchanged.

## Formatting

```sh
python -m pip install -r requirements-dev.txt
python -m ruff check scripts tests
python -m ruff format --check scripts tests
python scripts/format_kotlin.py --check
```

The Kotlin wrapper verifies the pinned formatter hash before execution. Omitting
`--check` formats the project. After source changes, rebuild and regenerate native
test evidence so source/APK hashes remain aligned.

After all verification and documentation/media are final, run
`python scripts/evidence_manifest.py` to bind the retained artifacts. This requires
the complete native report, actual recovery and data agreement, and local JVM test
results; it rejects Android source changes made after the recorded execution.

## Failure handling and limits

A failed or cancelled update before publication retains the accepted timetable.
If commit has already occurred, the UI reconciles the new accepted source instead
of claiming the old schedule was retained. Database corruption prevents startup;
it is not silently replaced. User choices live separately and survive feed swaps.

Updates require the documented constrained Calgary feed profile. New archive
members, unsupported hierarchy/frequency/flexible-pickup semantics, malformed
times or references are explicit failures. There is no interpolation, route
planning, location tracking, accessibility inference or live vehicle prediction.

On Windows, Google emulator tooling may mishandle spaces in a path; use an existing
NTFS short path for your isolated SDK if necessary. No system hypervisor changes
are part of this repository. Never enable system features or reboot merely to run
these tests; use the provided Linux CI emulator workflow if local acceleration is
unavailable.
