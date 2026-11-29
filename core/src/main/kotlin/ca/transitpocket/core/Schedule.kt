package ca.transitpocket.core

import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

data class Stop(val id: String, val code: String, val name: String)

data class ScheduledRow(
    val tripId: String,
    val sequence: Int,
    val stopId: String,
    val departureSeconds: Int,
    val route: String,
    val headsign: String,
    val exact: Boolean,
    val pickup: Boolean = true,
)

data class Departure(
    val row: ScheduledRow,
    val serviceDate: LocalDate,
    val instant: Instant,
    val sourceHash: String,
)

data class TripStop(
    val stop: Stop,
    val sequence: Int,
    val seconds: Int,
    val exact: Boolean,
    val pickup: Boolean,
    val dropoff: Boolean,
)

fun boardingNote(pickup: Boolean, dropoff: Boolean): String =
    when {
        !pickup && !dropoff -> "No boarding or alighting"
        !pickup -> "Drop-off only"
        !dropoff -> "Boarding only"
        else -> ""
    }

fun dateMarker(instant: Instant, referenceDate: LocalDate): String {
    val local = ServiceTime.local(instant)
    return if (local.toLocalDate() == referenceDate) ""
    else local.format(DateTimeFormatter.ofPattern("d MMM", Locale.CANADA))
}

data class FeedInfo(
    val sourceHash: String,
    val firstDay: LocalDate,
    val lastDay: LocalDate,
    val stops: Int,
    val routes: Int,
    val departures: Int,
)

/**
 * Calgary clock policy 2026-1: Alberta remains UTC-06 after its last spring jump.
 *
 * Older Android/JVM timezone databases still predict a November 2026 fallback. This explicit
 * current policy prevents that obsolete rule from shifting the published timetable. Earlier history
 * uses the platform's America/Edmonton rules. GTFS times are elapsed seconds from local noon minus
 * twelve elapsed hours.
 */
object ServiceTime {
    const val POLICY_VERSION = "Calgary-2026-1"
    private val historicalZone = ZoneId.of("America/Edmonton")
    private val permanentOffset = ZoneOffset.ofHours(-6)
    private val lastSpringJump = Instant.parse("2026-03-08T09:00:00Z")
    private val permanentLocalStart = LocalDateTime.of(2026, 3, 8, 3, 0)
    private val albertaTimeNameStart = Instant.parse("2026-11-01T06:00:00Z")

    fun local(instant: Instant): ZonedDateTime =
        instant.atZone(if (instant >= lastSpringJump) permanentOffset else historicalZone)

    /** Historical gaps move forward and overlaps choose the earlier offset. */
    fun fromLocal(value: LocalDateTime): Instant =
        value
            .atZone(if (value >= permanentLocalStart) permanentOffset else historicalZone)
            .toInstant()

    fun clockLabel(instant: Instant): String {
        val abbreviation =
            when {
                instant >= albertaTimeNameStart -> "ABT"
                instant >= lastSpringJump -> "MDT"
                else -> local(instant).format(DateTimeFormatter.ofPattern("z", Locale.CANADA))
            }
        return local(instant)
            .format(DateTimeFormatter.ofPattern("EEE d MMM \u00b7 HH:mm", Locale.CANADA)) +
            " " +
            abbreviation
    }

    fun epoch(day: LocalDate): Instant = fromLocal(day.atTime(12, 0)).minusSeconds(43200)

    fun instant(day: LocalDate, seconds: Int): Instant {
        require(seconds in 0 until 172800)
        return epoch(day).plusSeconds(seconds.toLong())
    }

    fun active(
        day: LocalDate,
        first: LocalDate,
        last: LocalDate,
        weekdayMask: Int,
        exception: Int?,
    ): Boolean =
        when (exception) {
            1 -> true
            2 -> false
            null -> day in first..last && weekdayMask and (1 shl (day.dayOfWeek.value - 1)) != 0
            else -> error("Unsupported service exception")
        }
}

interface ScheduleRead : AutoCloseable {
    val info: FeedInfo

    fun stop(id: String): Stop?

    fun search(query: String, limit: Int = 80): List<Stop>

    /** Applies service calendars/exceptions, pickup eligibility and [from,to) seconds. */
    fun scheduled(stopId: String, day: LocalDate, from: Int, to: Int): List<ScheduledRow>

    fun trip(tripId: String): List<TripStop>
}

class DepartureQuery {
    fun run(
        read: ScheduleRead,
        stopId: String,
        at: Instant,
        windowSeconds: Long = 21600,
        limit: Int = 12,
    ): List<Departure> {
        require(windowSeconds in 1..86400 && limit in 1..100)
        val end = at.plusSeconds(windowSeconds)
        val first = ServiceTime.local(at).toLocalDate().minusDays(2)
        val last = ServiceTime.local(end).toLocalDate().plusDays(1)
        val rows = mutableListOf<Departure>()
        var day = first
        while (!day.isAfter(last)) {
            val epoch = ServiceTime.epoch(day)
            // Ceiling handles an injected clock with fractional seconds correctly.
            fun secondsCeil(value: Instant): Long {
                val seconds = value.epochSecond - epoch.epochSecond
                return seconds + if (value.nano > 0) 1 else 0
            }
            val lower = secondsCeil(at).coerceIn(0, 172800).toInt()
            val upper = secondsCeil(end).coerceIn(0, 172800).toInt()
            if (lower < upper) {
                read.scheduled(stopId, day, lower, upper).forEach { row ->
                    val instant = ServiceTime.instant(day, row.departureSeconds)
                    if (row.pickup && instant >= at && instant < end)
                        rows += Departure(row, day, instant, read.info.sourceHash)
                }
            }
            day = day.plusDays(1)
        }
        return rows
            .sortedWith(
                compareBy<Departure>(
                    { it.instant },
                    { it.row.tripId },
                    { it.row.sequence },
                    { it.serviceDate },
                )
            )
            .take(limit)
    }
}

/** Trip IDs are only meaningful within the same accepted publisher snapshot. */
fun tripForDeparture(read: ScheduleRead, departure: Departure): List<TripStop> {
    check(read.info.sourceHash == departure.sourceHash) {
        "Schedule changed. Choose a departure again."
    }
    return read.trip(departure.row.tripId)
}

/** Production uses a real clock; preview is always a separately exposed UI state. */
class ScheduleClock(private val clock: Clock = Clock.systemUTC()) {
    fun now(preview: Instant?): Instant = preview ?: clock.instant()
}
