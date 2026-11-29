# Transit Pocket interview guide

## A 45–60 second explanation

“Transit Pocket is an offline Android timetable app built with Kotlin, Jetpack Compose and MVVM. It uses real City of Calgary GTFS data: a downloaded ZIP of CSV files projected into SQLite.

“The main challenge was correctness. Trips can run past midnight, holiday exceptions override weekly calendars, and a device can have outdated timezone rules. I separated those rules from the UI and compared results with an independent reader of the source feed.

“Updates create immutable database generations so existing queries stay consistent. I also handled cancellation around the commit boundary: an interrupted update must report whether the new schedule was actually installed. Automated emulator tests exercise those failure cases. It is a scheduled-service browser, not live arrival prediction.”

Use this as an explanation to practise, not a substitute for understanding the code. Describe implementation and review assistance honestly if asked; the recordings document automated execution, not a history of manual development.

## Likely follow-up questions

**Where did the data come from? Did you scrape it?**

“It is a publisher-provided ZIP downloaded from the [City of Calgary dataset](https://data.calgary.ca/Transportation-Transit/Calgary-Transit-Scheduling-Data/npk7-z3bj), not scraped web pages or generated transit activity. The ZIP contains CSV files for stops, routes, trips, stop times and service calendars. I retained the original archive, retrieval metadata, licence and hashes.” The snapshot includes 927,070 stop-time rows; it is a dated timetable, so the app labels historical preview explicitly. See the [source manifest](../data/source-manifest.json), [archive](../data/CT_GTFS.zip) and [data contract](DATA_CONTRACT.md).

**How does MVVM help here?**

“Compose renders state and sends user actions to the view model. The view model coordinates coroutines, saved choices, searches and updates; the data layer owns SQLite and feed publication. The schedule calculations live in a platform-independent Kotlin core.” StateFlow is collected with lifecycle awareness. SavedStateHandle and a separate user database preserve choices without putting favourites inside a replaceable timetable. A request-generation fence prevents an older search or board result from replacing a newer one. Start with [TransitViewModel](../app/src/main/java/ca/transitpocket/TransitViewModel.kt), [MainActivity](../app/src/main/java/ca/transitpocket/MainActivity.kt) and [LatestRequest](../core/src/main/kotlin/ca/transitpocket/core/LatestRequest.kt).

**Why is transit time handling harder than parsing HH:mm?**

“A time such as 25:10 belongs to its original service date even though the passenger sees it after midnight. I represent it as elapsed seconds and search neighbouring service dates. Weekly service has a date range and weekday mask; a dated exception can add or remove service.” Following the [GTFS time definition](https://gtfs.org/documentation/schedule/reference/#field-types), the conversion takes Calgary local noon, subtracts twelve elapsed hours, then adds the scheduled seconds. Historical DST days therefore need more care than adding seconds to midnight. The default six-hour window includes its lower boundary and excludes its upper boundary; results sort deterministically before taking the first twelve. See [ServiceTime and DepartureQuery](../core/src/main/kotlin/ca/transitpocket/core/Schedule.kt) and the independent [raw-feed oracle](../scripts/raw_feed_oracle.py).

**What did CI reveal about time zones?**

“Our initial tests assumed a November 2026 clock fallback. CI exposed that this assumption was obsolete, and older device timezone data could also shift the timetable by an hour. Alberta now stays at UTC−06; its last clock jump was March 8, 2026. I corrected the assumption and centralized the conversion policy.” The [Government of Alberta explanation](https://www.alberta.ca/albertas-new-time-system-abt) and [IANA 2026c release notes](https://data.iana.org/time-zones/tzdb-2026c/NEWS) establish the change.

`ServiceTime` uses UTC−06 from `2026-03-08T09:00:00Z` onward and platform America/Edmonton rules for earlier history. Display, preview input, service-day epochs and query dates all use that adapter. The regressions distinguish the real November 2, 2025 fallback, the March 8, 2026 spring gap, and November 2026 with no repeated hour. Historical preview gaps move forward; ambiguous historical times choose the earlier offset. This is a versioned Calgary policy, not a replacement for every timezone or a promise that future legislation updates automatically. The spring cutoff describes the last offset change, not the later legal adoption date.

**How did you make the queries efficient?**

“The departure candidate lookup uses an index on stop ID and departure seconds, then joins trips, routes and service-calendar eligibility. A query acquires one database generation, so the source metadata and returned rows remain consistent.” The [schema](../data/schema.sql) and [SQL queries](../app/src/main/java/ca/transitpocket/data/SqlSchedule.kt) show the implementation. The [projection verification](projection-verification.json) records indexed lookup evidence; an index plan alone is not a device-latency benchmark or a guarantee for every workload.

**What happens if an update fails or the user cancels?**

“The download owns a unique temporary file. Cancellation cancels the network call, but cleanup also waits for its callback to finish so a late callback cannot corrupt a subsequent attempt. The importer builds and validates a separate database. Publication synchronizes the pointer file and uses a checked same-directory rename. Only then does the in-memory active generation change.”

“The commit boundary matters: cancellation before it preserves the old pointer. After rename, an error cannot honestly be described as ‘old schedule retained’, so the view model reconciles the accepted source and refreshes the board. Existing readers retain their old files until their leases close. A departure also carries its source hash, preventing a trip click from resolving against a different snapshot.” See [FeedUpdater](../app/src/main/java/ca/transitpocket/data/FeedUpdater.kt) and [GenerationStore](../app/src/main/java/ca/transitpocket/data/GenerationStore.kt). This establishes local publication and recovery behavior, not power-loss guarantees for every filesystem.

**What did review uncover?**

Useful examples are cancellation arriving after import but before publication, a cancelled OkHttp callback outliving its caller, and Android AtomicFile logging some write failures rather than throwing them. The revised implementation checks cancellation at the publication boundary, joins callback ownership, and uses explicit checked synchronization/rename operations. Another correction preserves both pickup and drop-off flags: a stop that allows neither must not be labelled “drop-off only”. These cases have targeted regressions in the [Android data tests](../app/src/androidTest/java/ca/transitpocket/DataInstrumentedTest.kt), [network tests](../app/src/androidTest/java/ca/transitpocket/NetworkInstrumentedTest.kt) and [core tests](../core/src/test/kotlin/ca/transitpocket/core/ContractsTest.kt).

**How did you test it independently?**

“One Python checker compares stored projection fields directly with the original CSV records. A separate raw-feed reader produces expected departure queries without calling the Kotlin query implementation. Kotlin core tests cover scheduling and request behavior; Android instrumentation exercises the actual SQLite, importer and network/update code.” Fault tests use explicitly modified fixtures and controlled local responses. Their screenshots and recordings are automated emulator evidence, not observations of real buses, a physical-device performance study or proof of manual testing. Use the final retained validation reports for pass counts; do not quote an earlier run after code changes.

## Connect it to the role

The reference is Konrad's [Mobile Developer (Entry Level)](https://www.konrad.com/careers/job/mobile-developer-entry-level_7976082003), a Toronto hybrid posting; verification and scope are recorded in [job-source.json](job-source.json). This project provides concrete examples of native Android UI, Kotlin/MVVM, asynchronous networking, local persistence, maintainability, testing and code review.

Be precise about coverage: the network integration downloads a GTFS archive over HTTPS; it is not a custom REST/JSON backend. The project does not establish Swift/iOS experience, production users, employer affiliation or Alberta-remote eligibility. Its importer accepts a documented GTFS subset and rejects unsupported features; it does not implement full GTFS coverage, live vehicle positions, routing or arrival prediction.

## Show the work during a conversation

Start with one stop and its dated departures. Open a trip to explain service dates and boarding restrictions, then show the source hash and historical-preview label. For a technical follow-up, walk through one cancellation/publication regression rather than claiming that every failure is solved.

From the repository root, the offline source checks are:

~~~sh
python -m unittest discover -s tests -v
python scripts/verify_projection.py
~~~

With the project's Java/Android SDK environment configured, Windows PowerShell commands are:

~~~powershell
.\gradlew.bat :core:test :app:assembleDebug :app:assembleDebugAndroidTest
python scripts/android_checks.py --serial YOUR_DEVICE_SERIAL --install --collect
~~~

Use ./gradlew on macOS/Linux. Replace the serial with an existing, explicitly selected test device; the [instrumentation helper](../scripts/android_checks.py) does not create an emulator or restart the adb server. Its normal suite uses controlled fault fixtures; running it is not equivalent to a live publisher-update exercise. The [importer](../app/src/main/java/ca/transitpocket/data/GtfsImporter.kt), [projection checker](../scripts/verify_projection.py) and [data contract](DATA_CONTRACT.md) are useful files to keep open when discussing what is supported and what is deliberately rejected.
