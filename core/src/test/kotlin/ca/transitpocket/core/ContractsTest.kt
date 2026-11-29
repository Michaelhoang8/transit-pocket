package ca.transitpocket.core

import java.io.StringReader
import java.time.*
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ContractsTest {
    @Test
    fun `fall transition uses noon-based epoch rather than midnight`() {
        val day = LocalDate.of(2025, 11, 2)
        assertEquals(Instant.parse("2025-11-02T07:00:00Z"), ServiceTime.epoch(day))
        assertEquals(Instant.parse("2025-11-02T08:30:00Z"), ServiceTime.instant(day, 5400))
        assertNotEquals(ServiceTime.fromLocal(day.atStartOfDay()), ServiceTime.epoch(day))
    }

    @Test
    fun `spring transition also follows elapsed service-day seconds`() {
        assertEquals(
            Instant.parse("2026-03-08T06:00:00Z"),
            ServiceTime.epoch(LocalDate.of(2026, 3, 8)),
        )
    }

    @Test
    fun `last spring jump and preview gap resolution use the same current policy`() {
        assertEquals(
            LocalDateTime.of(2026, 3, 8, 1, 59, 59),
            ServiceTime.local(Instant.parse("2026-03-08T08:59:59Z")).toLocalDateTime(),
        )
        assertEquals(
            LocalDateTime.of(2026, 3, 8, 3, 0),
            ServiceTime.local(Instant.parse("2026-03-08T09:00:00Z")).toLocalDateTime(),
        )
        assertEquals(
            Instant.parse("2026-03-08T09:30:00Z"),
            ServiceTime.fromLocal(LocalDateTime.of(2026, 3, 8, 2, 30)),
        )
    }

    @Test
    fun `November 2026 has no repeated hour and remains Alberta Time`() {
        val day = LocalDate.of(2026, 11, 1)
        assertEquals(Instant.parse("2026-11-01T06:00:00Z"), ServiceTime.epoch(day))
        assertEquals(Instant.parse("2026-11-01T07:30:00Z"), ServiceTime.instant(day, 5400))
        assertEquals(
            LocalDateTime.of(2026, 11, 1, 2, 30),
            ServiceTime.local(Instant.parse("2026-11-01T08:30:00Z")).toLocalDateTime(),
        )
        assertEquals(
            Instant.parse("2026-11-01T07:30:00Z"),
            ServiceTime.fromLocal(LocalDateTime.of(2026, 11, 1, 1, 30)),
        )
        assertTrue(
            ServiceTime.clockLabel(Instant.parse("2026-11-11T14:00:00Z")).endsWith("08:00 ABT")
        )
        assertEquals(
            ZoneOffset.ofHours(-6),
            ServiceTime.local(Instant.parse("2027-01-01T12:00:00Z")).offset,
        )
    }

    @Test
    fun `calendar exceptions override normal days and date ranges`() {
        val day = LocalDate.of(2026, 11, 11)
        assertFalse(ServiceTime.active(day, day, day, 127, 2))
        assertTrue(ServiceTime.active(day, day.minusDays(3), day.minusDays(1), 0, 1))
        assertFalse(ServiceTime.active(day, day, day, 0, null))
    }

    private class FakeRead(private val date: LocalDate, private val rows: List<ScheduledRow>) :
        ScheduleRead {
        override val info = FeedInfo("fixture", date, date, 1, 1, rows.size)

        override fun stop(id: String) = Stop(id, id, "Fixture stop")

        override fun search(query: String, limit: Int) = emptyList<Stop>()

        override fun scheduled(stopId: String, day: LocalDate, from: Int, to: Int) =
            if (day == date) rows.filter { it.departureSeconds >= from && it.departureSeconds < to }
            else emptyList()

        override fun trip(tripId: String) = emptyList<TripStop>()

        override fun close() {}
    }

    private fun row(seconds: Int, trip: String = "a", pickup: Boolean = true) =
        ScheduledRow(trip, 1, "stop", seconds, "1", "Fixture", false, pickup)

    @Test
    fun `neighbouring service date retains after-midnight departures`() {
        val day = LocalDate.of(2026, 11, 11)
        val at = Instant.parse("2026-11-12T06:30:00Z")
        val result = DepartureQuery().run(FakeRead(day, listOf(row(90000))), "stop", at)
        assertEquals(1, result.size)
        assertEquals(day, result.single().serviceDate)
        assertEquals(Instant.parse("2026-11-12T07:00:00Z"), result.single().instant)
    }

    @Test
    fun `window is lower inclusive upper exclusive with fractional clock`() {
        val day = LocalDate.of(2026, 11, 12)
        val epoch = ServiceTime.epoch(day)
        val read =
            FakeRead(day, listOf(row(3600, "a"), row(3601, "b"), row(3660, "c"), row(3661, "d")))
        assertEquals(
            listOf("a", "b"),
            DepartureQuery().run(read, "stop", epoch.plusSeconds(3600), 60).map { it.row.tripId },
        )
        assertEquals(
            listOf("b", "c"),
            DepartureQuery().run(read, "stop", epoch.plusSeconds(3600).plusNanos(1), 60).map {
                it.row.tripId
            },
        )
    }

    @Test
    fun `no-pickup excluded and ties have deterministic trip ordering`() {
        val day = LocalDate.of(2026, 11, 12)
        val read =
            FakeRead(day, listOf(row(3600, "z"), row(3600, "a"), row(3600, "blocked", false)))
        assertEquals(
            listOf("a", "z"),
            DepartureQuery().run(read, "stop", ServiceTime.epoch(day)).map { it.row.tripId },
        )
    }

    @Test
    fun `preview never mutates or replaces the production clock`() {
        val now = Instant.parse("2027-01-01T00:00:00Z")
        val preview = Instant.parse("2026-11-11T15:00:00Z")
        val clock = ScheduleClock(Clock.fixed(now, ZoneOffset.UTC))
        assertEquals(preview, clock.now(preview))
        assertEquals(now, clock.now(null))
    }

    @Test
    fun `stale uncooperative result cannot overwrite newer request`() = runTest {
        val fence = LatestRequest(this)
        val values = mutableListOf<Int>()
        lateinit var pending: Continuation<Int>
        fence.launch({ suspendCoroutine { pending = it } }, values::add)
        runCurrent()
        fence.launch({ 2 }, values::add)
        runCurrent()
        pending.resume(1)
        runCurrent()
        assertEquals(listOf(2), values)
    }

    @Test
    fun `closed request does not publish a late result`() = runTest {
        val fence = LatestRequest(this)
        val values = mutableListOf<Int>()
        lateinit var pending: Continuation<Int>
        fence.launch({ suspendCoroutine { pending = it } }, values::add)
        runCurrent()
        fence.cancel()
        pending.resume(1)
        runCurrent()
        assertTrue(values.isEmpty())
    }

    @Test
    fun `CSV preserves quoted delimiters newlines escapes and BOM`() {
        val rows = mutableListOf<Map<String, String>>()
        Csv.rows(StringReader("\uFEFF\"id\",name\r\n1,\"A, B\n\"\"West\"\"\"\r\n"), rows::add)
        assertEquals(mapOf("id" to "1", "name" to "A, B\n\"West\""), rows.single())
    }

    @Test
    fun `malformed CSV rejects duplicate headers ragged rows quotes and oversized fields`() {
        for (source in
            listOf(
                "a,a\n1,2",
                "a,b\n1",
                "a\n\"open",
                "a\n\"closed\"garbage",
                "a\n" + "x".repeat(4097),
                "a\nA\u0000B",
            )) {
            assertThrows(IllegalArgumentException::class.java) { Csv.rows(StringReader(source)) {} }
        }
    }

    @Test
    fun `invalid windows and unsupported scheduled seconds fail`() {
        val day = LocalDate.of(2026, 11, 12)
        val read = FakeRead(day, emptyList())
        assertThrows(IllegalArgumentException::class.java) {
            DepartureQuery().run(read, "stop", Instant.EPOCH, 0)
        }
        assertThrows(IllegalArgumentException::class.java) { ServiceTime.instant(day, 172800) }
    }

    @Test
    fun `reused trip ID from a new source cannot satisfy an old departure`() {
        val day = LocalDate.of(2026, 11, 12)
        val read = FakeRead(day, listOf(row(3600)))
        val old = Departure(row(3600), day, ServiceTime.instant(day, 3600), "older-source")
        assertThrows(IllegalStateException::class.java) { tripForDeparture(read, old) }
        assertTrue(tripForDeparture(read, old.copy(sourceHash = "fixture")).isEmpty())
    }

    @Test
    fun `boarding and alighting restrictions remain distinct`() {
        assertEquals("", boardingNote(true, true))
        assertEquals("Drop-off only", boardingNote(false, true))
        assertEquals("Boarding only", boardingNote(true, false))
        assertEquals("No boarding or alighting", boardingNote(false, false))
    }

    @Test
    fun `after-midnight display marker uses actual local date`() {
        val day = LocalDate.of(2026, 11, 11)
        val instant = ServiceTime.instant(day, 90000)
        assertEquals("12 Nov", dateMarker(instant, day))
        assertEquals("", dateMarker(instant, day.plusDays(1)))
    }
}
