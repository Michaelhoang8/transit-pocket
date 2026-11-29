package ca.transitpocket.data

import android.database.sqlite.SQLiteDatabase
import ca.transitpocket.core.*
import java.time.LocalDate

class SqlSchedule(private val db: SQLiteDatabase, private val release: () -> Unit = {}) :
    ScheduleRead {
    override val info: FeedInfo by lazy {
        val source =
            db.rawQuery("SELECT value FROM metadata WHERE key='source_sha256'", null).use {
                check(it.moveToFirst())
                it.getString(0)
            }
        val dates =
            db.rawQuery(
                    "SELECT MIN(day),MAX(day) FROM (SELECT start_day day FROM calendar UNION ALL SELECT end_day FROM calendar UNION ALL SELECT day FROM calendar_dates WHERE exception=1)",
                    null,
                )
                .use {
                    check(it.moveToFirst())
                    LocalDate.ofEpochDay(it.getLong(0)) to LocalDate.ofEpochDay(it.getLong(1))
                }
        fun count(table: String) =
            db.rawQuery("SELECT COUNT(*) FROM $table", null).use {
                it.moveToFirst()
                it.getInt(0)
            }
        FeedInfo(
            source,
            dates.first,
            dates.second,
            count("stops"),
            count("routes"),
            count("stop_times"),
        )
    }

    override fun stop(id: String): Stop? =
        db.rawQuery("SELECT stop_id,code,name FROM stops WHERE stop_id=?", arrayOf(id)).use {
            if (it.moveToFirst()) Stop(it.getString(0), it.getString(1), it.getString(2)) else null
        }

    override fun search(query: String, limit: Int): List<Stop> {
        require(query.length <= 160 && limit in 1..100)
        val escaped = query.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        return db.rawQuery(
                "SELECT stop_id,code,name FROM stops WHERE name LIKE ? ESCAPE '\\' OR code LIKE ? ESCAPE '\\' OR stop_id=? ORDER BY CASE WHEN code=? THEN 0 ELSE 1 END,name,stop_id LIMIT ?",
                arrayOf("%$escaped%", "$escaped%", query, query, limit.toString()),
            )
            .use { cursor ->
                buildList {
                    while (cursor.moveToNext()) add(
                        Stop(cursor.getString(0), cursor.getString(1), cursor.getString(2))
                    )
                }
            }
    }

    override fun scheduled(stopId: String, day: LocalDate, from: Int, to: Int): List<ScheduledRow> {
        val weekday = 1 shl (day.dayOfWeek.value - 1)
        val epoch = day.toEpochDay().toString()
        return db.rawQuery(
                DEPARTURES_SQL,
                arrayOf(
                    epoch,
                    stopId,
                    from.toString(),
                    to.toString(),
                    epoch,
                    epoch,
                    weekday.toString(),
                ),
            )
            .use { c ->
                buildList {
                    while (c.moveToNext()) add(
                        ScheduledRow(
                            c.getString(0),
                            c.getInt(1),
                            stopId,
                            c.getInt(2),
                            c.getString(3),
                            c.getString(4),
                            c.getInt(5) == 1,
                        )
                    )
                }
            }
    }

    override fun trip(tripId: String): List<TripStop> =
        db.rawQuery(
                "SELECT s.stop_id,s.code,s.name,st.sequence,st.departure_seconds,st.timepoint,st.pickup,st.dropoff FROM stop_times st JOIN stops s ON s.stop_id=st.stop_id WHERE st.trip_id=? ORDER BY st.sequence",
                arrayOf(tripId),
            )
            .use { c ->
                buildList {
                    while (c.moveToNext()) add(
                        TripStop(
                            Stop(c.getString(0), c.getString(1), c.getString(2)),
                            c.getInt(3),
                            c.getInt(4),
                            c.getInt(5) == 1,
                            c.getInt(6) == 0,
                            c.getInt(7) == 0,
                        )
                    )
                }
            }

    override fun close() {
        try {
            db.close()
        } finally {
            release()
        }
    }

    companion object {
        const val DEPARTURES_SQL =
            """SELECT st.trip_id,st.sequence,st.departure_seconds,r.short_name,t.headsign,st.timepoint
            FROM stop_times st JOIN trips t ON t.trip_id=st.trip_id JOIN routes r ON r.route_id=t.route_id
            LEFT JOIN calendar c ON c.service_id=t.service_id
            LEFT JOIN calendar_dates cd ON cd.service_id=t.service_id AND cd.day=?
            WHERE st.stop_id=? AND st.departure_seconds>=? AND st.departure_seconds<? AND st.pickup=0
            AND (cd.exception=1 OR (cd.exception IS NULL AND c.start_day<=? AND c.end_day>=? AND (c.weekday_mask & ?) != 0))"""
    }
}
