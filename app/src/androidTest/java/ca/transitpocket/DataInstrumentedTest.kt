package ca.transitpocket

import android.content.Context
import android.content.ContextWrapper
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import ca.transitpocket.core.*
import ca.transitpocket.data.*
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DataInstrumentedTest {
    private val target = InstrumentationRegistry.getInstrumentation().targetContext
    private val assets = InstrumentationRegistry.getInstrumentation().context.assets

    private fun isolated(): Context =
        object : ContextWrapper(target) {
            private val root =
                File(target.cacheDir, "generation-test-${UUID.randomUUID()}").apply { mkdirs() }

            override fun getFilesDir(): File = root
        }

    private fun oracle(read: ScheduleRead): JSONObject {
        val source =
            assets.open("departure-oracle.json").bufferedReader().use { JSONObject(it.readText()) }
        val cases = source.getJSONArray("cases")
        val measurements = JSONArray()
        var count = 0
        for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            val started = SystemClock.elapsedRealtimeNanos()
            val actual =
                DepartureQuery()
                    .run(
                        read,
                        case.getString("stop_id"),
                        Instant.ofEpochSecond(case.getLong("at_epoch_seconds")),
                        case.getLong("window_seconds"),
                        case.getInt("limit"),
                    )
            val elapsed = SystemClock.elapsedRealtimeNanos() - started
            val expected = case.getJSONArray("expected")
            assertEquals("case $i count", expected.length(), actual.size)
            actual.forEachIndexed { index, row ->
                val wanted = expected.getJSONObject(index)
                assertEquals(wanted.getString("trip_id"), row.row.tripId)
                assertEquals(wanted.getInt("sequence"), row.row.sequence)
                assertEquals(wanted.getString("service_date"), row.serviceDate.toString())
                assertEquals(wanted.getLong("departure_epoch_seconds"), row.instant.epochSecond)
                assertEquals(wanted.getString("headsign"), row.row.headsign)
                assertEquals(wanted.getInt("timepoint") == 1, row.row.exact)
                assertEquals(source.getString("source_sha256"), row.sourceHash)
            }
            count += actual.size
            measurements.put(
                JSONObject()
                    .put("case", i)
                    .put("stop_id", case.getString("stop_id"))
                    .put("nanoseconds", elapsed)
                    .put("returned", actual.size)
            )
        }
        assertEquals(source.getInt("expected_departures"), count)
        return JSONObject()
            .put("cases", cases.length())
            .put("departures_compared", count)
            .put("passed", true)
            .put("timezone_rules", source.getJSONObject("timezone_rules"))
            .put("measurements", measurements)
            .put(
                "timing_scope",
                "66 sequential Android SQLite/core queries on one acquired generation; no controlled cold-cache claim; comparison time excluded.",
            )
    }

    private fun clockOracle(): JSONObject {
        val source =
            assets.open("timezone/clock-oracle.json").bufferedReader().use {
                JSONObject(it.readText())
            }
        val instants = source.getJSONArray("instant_cases")
        for (i in 0 until instants.length()) {
            val case = instants.getJSONObject(i)
            val actual = ServiceTime.local(Instant.parse(case.getString("instant")))
            assertEquals(LocalDateTime.parse(case.getString("local")), actual.toLocalDateTime())
            assertEquals(case.getInt("offset_seconds"), actual.offset.totalSeconds)
        }
        val epochs = source.getJSONArray("epoch_cases")
        for (i in 0 until epochs.length()) {
            val case = epochs.getJSONObject(i)
            assertEquals(
                case.getLong("epoch_seconds"),
                ServiceTime.epoch(LocalDate.parse(case.getString("service_date"))).epochSecond,
            )
        }
        val previews = source.getJSONArray("preview_cases")
        for (i in 0 until previews.length()) {
            val case = previews.getJSONObject(i)
            val actual = ServiceTime.fromLocal(LocalDateTime.parse(case.getString("local")))
            assertEquals(case.getLong("expected_epoch_seconds"), actual.epochSecond)
            assertEquals(
                LocalDateTime.parse(case.getString("resolved_local")),
                ServiceTime.local(actual).toLocalDateTime(),
            )
        }
        val probe = Instant.parse("2026-11-11T14:00:00Z")
        return JSONObject()
            .put("passed", true)
            .put("policy", ServiceTime.POLICY_VERSION)
            .put("iana_version", source.getString("iana_version"))
            .put("tzif_sha256", source.getString("tzif_sha256"))
            .put("instant_cases", instants.length())
            .put("epoch_cases", epochs.length())
            .put("preview_cases", previews.length())
            .put(
                "platform_november_offset_seconds",
                ZoneId.of("America/Edmonton").rules.getOffset(probe).totalSeconds,
            )
            .put("app_november_offset_seconds", ServiceTime.local(probe).offset.totalSeconds)
    }

    @Test
    fun bundledDatabaseMatchesAllRawFeedQueries() = runBlocking {
        val context = isolated()
        try {
            val store = GenerationStore(context)
            store.initialize()
            store.acquire().use { read ->
                assertEquals(6213, read.info.stops)
                assertEquals(261, read.info.routes)
                assertEquals(927070, read.info.departures)
                val result = oracle(read).put("clock_policy", clockOracle())
                File(target.getExternalFilesDir(null), "bundled-query-verification.json")
                    .writeText(result.toString(2))
            }
        } finally {
            context.filesDir.deleteRecursively()
        }
    }

    @Test
    fun actualAndroidImportMatchesRawFeedAndExportsForFullFieldReconciliation() {
        val source = File(target.cacheDir, "native-source.zip")
        val output = File(target.cacheDir, "imported-schedule.sqlite")
        output.delete()
        assets.open("CT_GTFS.zip").use { input -> source.outputStream().use { input.copyTo(it) } }
        try {
            val started = SystemClock.elapsedRealtimeNanos()
            val digest = GtfsImporter(target).build(source, output)
            val elapsed = SystemClock.elapsedRealtimeNanos() - started
            assertEquals("fc11f07852e09f26eb809e9c93994ee835900b3c3c244cd8b5c29978dea0ef1e", digest)
            SqlSchedule(GenerationStore.open(output)).use { read ->
                assertEquals(927070, read.info.departures)
                val result =
                    oracle(read)
                        .put("import_nanoseconds", elapsed)
                        .put("database_sha256", GenerationStore.sha(output))
                File(target.getExternalFilesDir(null), "native-import-verification.json")
                    .writeText(result.toString(2))
            }
        } finally {
            source.delete()
        }
    }

    @Test
    fun failedPublicationRetainsOldScheduleAtEveryPrecommitBoundary() = runBlocking {
        val context = isolated()
        try {
            val store = GenerationStore(context)
            store.initialize()
            val original = store.sourceHash()
            for ((index, failAt) in
                listOf("imported", "installed", "pointer-written").withIndex()) {
                var caught = false
                val differentSource = (index + 1).toString().repeat(64)
                try {
                    store.replace(
                        import = { stage ->
                            mutatedBundle(stage, differentSource)
                            differentSource
                        },
                        checkpoint = { if (it == failAt) error("Controlled interruption $failAt") },
                    )
                } catch (expected: IllegalStateException) {
                    caught = true
                }
                assertTrue(caught)
                assertEquals(original, store.sourceHash())
                val restarted = GenerationStore(context)
                restarted.initialize()
                assertEquals(original, restarted.sourceHash())
                restarted.acquire().use { assertEquals(927070, it.info.departures) }
            }
        } finally {
            context.filesDir.deleteRecursively()
        }
    }

    @Test
    fun oldReaderLeaseSurvivesAtomicReplacementAndTripHashFenceRejectsMixedSnapshot() =
        runBlocking {
            val context = isolated()
            try {
                val store = GenerationStore(context)
                store.initialize()
                val originalFile =
                    File(context.filesDir, "schedules").listFiles()!!.single {
                        it.extension == "sqlite"
                    }
                val old = store.acquire()
                val at = Instant.parse("2026-11-11T15:00:00Z")
                val departure = DepartureQuery().run(old, "6822", at).first()
                val next =
                    "0"
                        .repeat(
                            64
                        ) // Explicit controlled provenance fixture, never a publisher revision.
                store.replace(
                    import = { stage ->
                        mutatedBundle(stage, next)
                        next
                    },
                    checkpoint = {
                        if (it == "installed") assertEquals(927070, old.info.departures)
                    },
                )
                assertEquals(departure.sourceHash, old.info.sourceHash)
                assertTrue(tripForDeparture(old, departure).isNotEmpty())
                store.acquire().use { current ->
                    assertEquals(next, current.info.sourceHash)
                    assertThrows(IllegalStateException::class.java) {
                        tripForDeparture(current, departure)
                    }
                }
                store.replace(
                    import = { stage ->
                        mutatedBundle(stage, "1".repeat(64))
                        "1".repeat(64)
                    }
                )
                assertTrue(originalFile.exists())
                assertEquals("6822", old.stop("6822")!!.id)
                old.close()
                assertFalse(originalFile.exists())
            } finally {
                context.filesDir.deleteRecursively()
            }
        }

    @Test
    fun corruptedActiveFileFailsClosedInsteadOfSilentlyInstallingAnotherFeed() = runBlocking {
        val context = isolated()
        try {
            val store = GenerationStore(context)
            store.initialize()
            File(context.filesDir, "schedules")
                .listFiles()!!
                .single { it.extension == "sqlite" }
                .appendText("corruption")
            var failed = false
            try {
                GenerationStore(context).initialize()
            } catch (expected: IllegalStateException) {
                failed = true
            }
            assertTrue(failed)
        } finally {
            context.filesDir.deleteRecursively()
        }
    }

    @Test
    fun checkedRenameFailureDoesNotAdvanceMemoryOrRestartPointer() = runBlocking {
        val context = isolated()
        val directory = File(context.filesDir, "schedules")
        try {
            val store = GenerationStore(context)
            store.initialize()
            val old = store.sourceHash()
            val originalMode = android.system.Os.stat(directory.path).st_mode and 511
            var failed = false
            try {
                store.replace(
                    import = { stage ->
                        mutatedBundle(stage, "8".repeat(64))
                        "8".repeat(64)
                    },
                    checkpoint = {
                        if (it == "pointer-written")
                            android.system.Os.chmod(
                                directory.path,
                                365,
                            ) // 0555, explicit fault fixture.
                    },
                )
            } catch (expected: android.system.ErrnoException) {
                failed = true
            } finally {
                android.system.Os.chmod(directory.path, originalMode)
            }
            assertTrue(failed)
            assertEquals(old, store.sourceHash())
            val reopened = GenerationStore(context)
            reopened.initialize()
            assertEquals(old, reopened.sourceHash())
        } finally {
            context.filesDir.deleteRecursively()
        }
    }

    @Test
    fun mutatedRealTripPreservesNoBoardingAndNoAlightingFlags() {
        val file = File(target.cacheDir, "boarding-fixture.sqlite")
        try {
            copyBundle(file)
            var trip = ""
            var sequence = 0
            android.database.sqlite.SQLiteDatabase.openDatabase(file.path, null, 0).use { db ->
                db.rawQuery("SELECT trip_id,sequence FROM stop_times LIMIT 1", null).use {
                    it.moveToFirst()
                    trip = it.getString(0)
                    sequence = it.getInt(1)
                }
                db.execSQL(
                    "UPDATE stop_times SET pickup=1,dropoff=1 WHERE trip_id=? AND sequence=?",
                    arrayOf<Any>(trip, sequence),
                )
            }
            SqlSchedule(GenerationStore.open(file)).use { read ->
                val row = read.trip(trip).single { it.sequence == sequence }
                assertFalse(row.pickup)
                assertFalse(row.dropoff)
                assertEquals("No boarding or alighting", boardingNote(row.pickup, row.dropoff))
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun cancellationBeforeCommitKeepsOldPointerAndAfterCommitRetainsNewPointer() = runBlocking {
        for (phase in listOf("imported", "installed", "renamed", "committed")) {
            val context = isolated()
            try {
                val store = GenerationStore(context)
                store.initialize()
                val old = store.sourceHash()
                val reached = CompletableDeferred<Unit>()
                val release = CountDownLatch(1)
                val next = "7".repeat(64)
                val task =
                    launch(Dispatchers.IO) {
                        try {
                            store.replace(
                                import = { stage ->
                                    mutatedBundle(stage, next)
                                    next
                                },
                                checkpoint = {
                                    if (it == phase) {
                                        reached.complete(Unit)
                                        release.await()
                                    }
                                },
                            )
                        } catch (expected: CancellationException) {
                            /* Caller must reconcile accepted state. */
                        }
                    }
                reached.await()
                task.cancel()
                release.countDown()
                task.join()
                val expected = if (phase in listOf("renamed", "committed")) next else old
                assertEquals("accepted generation at $phase", expected, store.sourceHash())
                val reopened = GenerationStore(context)
                reopened.initialize()
                assertEquals(expected, reopened.sourceHash())
            } finally {
                context.filesDir.deleteRecursively()
            }
        }
    }

    @Test
    fun failureAfterRenameReportsAcceptedGenerationOnRestart() = runBlocking {
        val context = isolated()
        try {
            val store = GenerationStore(context)
            store.initialize()
            val next = "6".repeat(64)
            var failed = false
            try {
                store.replace(
                    import = { stage ->
                        mutatedBundle(stage, next)
                        next
                    },
                    checkpoint = {
                        if (it == "renamed")
                            throw java.io.IOException(
                                "Controlled post-rename durability interruption"
                            )
                    },
                )
            } catch (expected: java.io.IOException) {
                failed = true
            }
            assertTrue(failed)
            assertEquals(next, store.sourceHash())
            val reopened = GenerationStore(context)
            reopened.initialize()
            assertEquals(next, reopened.sourceHash())
        } finally {
            context.filesDir.deleteRecursively()
        }
    }

    @Test
    fun favouriteAndClockChoicesSurviveDatabaseReopening() {
        val db = "user-state.sqlite"
        // Test owns only a distinct contextual files/database namespace.
        val context =
            object : ContextWrapper(target) {
                val folder =
                    File(target.cacheDir, "user-test-${UUID.randomUUID()}").apply { mkdirs() }

                override fun getDatabasePath(name: String) = File(folder, name)

                override fun openOrCreateDatabase(
                    name: String,
                    mode: Int,
                    factory: android.database.sqlite.SQLiteDatabase.CursorFactory?,
                ) =
                    android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(
                        getDatabasePath(name),
                        factory,
                    )

                override fun openOrCreateDatabase(
                    name: String,
                    mode: Int,
                    factory: android.database.sqlite.SQLiteDatabase.CursorFactory?,
                    errorHandler: android.database.DatabaseErrorHandler?,
                ) =
                    android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(
                        getDatabasePath(name).path,
                        factory,
                        errorHandler,
                    )
            }
        try {
            UserStore(context).use {
                it.save(Stop("6822", "6822", "Genuine source stop ID"))
                it.set("selected", "6822")
                it.set("preview", "2026-11-11T15:00:00Z")
            }
            UserStore(context).use {
                assertEquals("6822", it.saved().single().id)
                assertEquals("6822", it.value("selected"))
                assertEquals("2026-11-11T15:00:00Z", it.value("preview"))
            }
        } finally {
            context.getDatabasePath(db).parentFile!!.deleteRecursively()
        }
    }

    private fun copyBundle(targetFile: File) {
        target.assets.open("schedule.payload").use { input ->
            java.util.zip.GZIPInputStream(input).use { gzip ->
                targetFile.outputStream().use { gzip.copyTo(it) }
            }
        }
    }

    private fun mutatedBundle(targetFile: File, fixtureSource: String) {
        copyBundle(targetFile)
        android.database.sqlite.SQLiteDatabase.openDatabase(targetFile.path, null, 0).use { db ->
            db.execSQL(
                "UPDATE metadata SET value=? WHERE key='source_sha256'",
                arrayOf(fixtureSource),
            )
        }
    }
}
