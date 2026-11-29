package ca.transitpocket.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import ca.transitpocket.core.Csv
import java.io.File
import java.io.FilterInputStream
import java.io.InputStreamReader
import java.nio.charset.CodingErrorAction
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.zip.CRC32
import java.util.zip.ZipFile

class GtfsImporter(private val context: Context) {
    fun build(source: File, target: File, cancelled: () -> Unit = {}): String {
        require(source.length() in 1..50_000_000 && !target.exists())
        val sourceHash = GenerationStore.sha(source)
        ZipFile(source).use { zip ->
            val entries = zip.entries().toList()
            require(entries.map { it.name }.toSet() == FILES && entries.size == FILES.size) {
                "Unsupported GTFS archive features"
            }
            require(entries.all { it.size >= 0 } && entries.sumOf { it.size } <= 200_000_000) {
                "GTFS expansion limit"
            }
            var expanded = 0L
            fun read(name: String, consume: (Map<String, String>) -> Unit) {
                val entry = zip.getEntry(name)
                val crc = CRC32()
                val bounded =
                    object : FilterInputStream(zip.getInputStream(entry)) {
                        override fun read(): Int {
                            val b = `in`.read()
                            if (b >= 0) {
                                expanded++
                                crc.update(b)
                                require(expanded <= 200_000_000)
                            }
                            return b
                        }

                        override fun read(b: ByteArray, off: Int, len: Int): Int {
                            val n = `in`.read(b, off, len)
                            if (n > 0) {
                                expanded += n
                                crc.update(b, off, n)
                                require(expanded <= 200_000_000)
                            }
                            return n
                        }
                    }
                bounded.use { input ->
                    if (name == "shapes.txt") {
                        val buffer = ByteArray(65536)
                        while (input.read(buffer) >= 0) cancelled()
                    } else {
                        val decoder =
                            Charsets.UTF_8.newDecoder()
                                .onMalformedInput(CodingErrorAction.REPORT)
                                .onUnmappableCharacter(CodingErrorAction.REPORT)
                        Csv.rows(InputStreamReader(input, decoder)) { row ->
                            cancelled()
                            consume(row)
                        }
                    }
                }
                require(crc.value == entry.crc) { "GTFS entry CRC mismatch" }
            }
            SQLiteDatabase.openOrCreateDatabase(target, null).use { db ->
                db.rawQuery("PRAGMA max_page_count=48828", null).use {
                    check(it.moveToFirst() && it.getLong(0) <= 48828)
                }
                db.rawQuery("PRAGMA journal_mode=DELETE", null).use {
                    check(it.moveToFirst() && it.getString(0) == "delete")
                }
                db.setForeignKeyConstraintsEnabled(true)
                context.assets
                    .open("schema.sql")
                    .bufferedReader()
                    .use { it.readText() }
                    .split(';')
                    .map(String::trim)
                    .filter(String::isNotEmpty)
                    .forEach(db::execSQL)
                db.beginTransaction()
                try {
                    var agencies = 0
                    read("agency.txt") { r ->
                        require(++agencies == 1 && r["agency_timezone"] == "America/Edmonton") {
                            "Unsupported agency timezone"
                        }
                        db.execSQL(
                            "INSERT INTO agency VALUES(?,?)",
                            arrayOf(text(r["agency_name"]), "America/Edmonton"),
                        )
                    }
                    require(agencies == 1)
                    fun rows(
                        name: String,
                        sql: String,
                        values: (Map<String, String>) -> List<Any?>,
                    ) {
                        db.compileStatement(sql).use { statement ->
                            read(name) { r ->
                                statement.clearBindings()
                                values(r).forEachIndexed { i, v ->
                                    when (v) {
                                        null -> statement.bindNull(i + 1)
                                        is Double -> statement.bindDouble(i + 1, v)
                                        is Number -> statement.bindLong(i + 1, v.toLong())
                                        else -> statement.bindString(i + 1, v.toString())
                                    }
                                }
                                statement.executeInsert()
                            }
                        }
                    }
                    rows("stops.txt", "INSERT INTO stops VALUES(?,?,?,?,?)") { r ->
                        require(r["location_type"] in listOf("", "0")) {
                            "Station hierarchy is unsupported"
                        }
                        require(r["parent_station"].isNullOrEmpty()) {
                            "Station hierarchy is unsupported"
                        }
                        val lat = r.getValue("stop_lat").toDouble()
                        val lon = r.getValue("stop_lon").toDouble()
                        require(
                            lat.isFinite() &&
                                lon.isFinite() &&
                                lat in -90.0..90.0 &&
                                lon in -180.0..180.0
                        )
                        listOf(
                            id(r["stop_id"]),
                            text(r["stop_code"], 80, false),
                            text(r["stop_name"]),
                            lat,
                            lon,
                        )
                    }
                    rows("routes.txt", "INSERT INTO routes VALUES(?,?,?,?,?,?)") { r ->
                        val color = r.getValue("route_color")
                        val ink = r.getValue("route_text_color")
                        require(
                            listOf("continuous_pickup", "continuous_drop_off").all {
                                r[it].isNullOrEmpty() || r[it] == "1"
                            }
                        ) {
                            "Continuous pickup is unsupported"
                        }
                        require(
                            listOf(color, ink).all {
                                it.isEmpty() || it.matches(Regex("[0-9a-fA-F]{6}"))
                            }
                        )
                        listOf(
                            id(r["route_id"]),
                            text(r["route_short_name"], 80, false),
                            text(r["route_long_name"]),
                            integer(r["route_type"]),
                            color,
                            ink,
                        )
                    }
                    val calendars = mutableListOf<Map<String, String>>()
                    val exceptions = mutableListOf<Map<String, String>>()
                    read("calendar.txt") {
                        require(calendars.size < 10000)
                        calendars += it
                    }
                    read("calendar_dates.txt") {
                        require(exceptions.size < 100000)
                        exceptions += it
                    }
                    (calendars + exceptions)
                        .map { id(it["service_id"]) }
                        .distinct()
                        .forEach { db.execSQL("INSERT INTO services VALUES(?)", arrayOf(it)) }
                    calendars.forEach { r ->
                        val days =
                            listOf(
                                "monday",
                                "tuesday",
                                "wednesday",
                                "thursday",
                                "friday",
                                "saturday",
                                "sunday",
                            )
                        require(days.all { r[it] in listOf("0", "1") })
                        val mask = days.mapIndexed { i, key -> integer(r[key]) shl i }.sum()
                        db.execSQL(
                            "INSERT INTO calendar VALUES(?,?,?,?)",
                            arrayOf<Any>(
                                r.getValue("service_id"),
                                mask,
                                day(r["start_date"]),
                                day(r["end_date"]),
                            ),
                        )
                    }
                    exceptions.forEach { r ->
                        db.execSQL(
                            "INSERT INTO calendar_dates VALUES(?,?,?)",
                            arrayOf<Any>(
                                r.getValue("service_id"),
                                day(r["date"]),
                                integer(r["exception_type"]),
                            ),
                        )
                    }
                    rows("trips.txt", "INSERT INTO trips VALUES(?,?,?,?,?)") { r ->
                        listOf(
                            id(r["trip_id"]),
                            id(r["route_id"]),
                            id(r["service_id"]),
                            text(r["trip_headsign"], 300, false),
                            r["direction_id"]?.takeIf { it.isNotEmpty() }?.let(::integer),
                        )
                    }
                    rows("stop_times.txt", "INSERT INTO stop_times VALUES(?,?,?,?,?,?,?,?)") { r ->
                        require(
                            r.keys.none {
                                it in
                                    setOf(
                                        "start_pickup_drop_off_window",
                                        "end_pickup_drop_off_window",
                                        "location_group_id",
                                        "location_id",
                                    ) && !r[it].isNullOrEmpty()
                            }
                        ) {
                            "Flexible pickup is unsupported"
                        }
                        require(r["stop_headsign"].isNullOrEmpty()) {
                            "Stop-specific headsigns are unsupported"
                        }
                        require(
                            listOf("continuous_pickup", "continuous_drop_off").all {
                                r[it].isNullOrEmpty() || r[it] == "1"
                            }
                        ) {
                            "Continuous pickup is unsupported"
                        }
                        listOf(
                            id(r["trip_id"]),
                            integer(r["stop_sequence"]),
                            id(r["stop_id"]),
                            seconds(r["arrival_time"]),
                            seconds(r["departure_time"]),
                            integer(r["pickup_type"].orEmpty().ifEmpty { "0" }),
                            integer(r["drop_off_type"].orEmpty().ifEmpty { "0" }),
                            integer(r["timepoint"].orEmpty().ifEmpty { "1" }),
                        )
                    }
                    read("shapes.txt") {}
                    val metadata =
                        mapOf(
                            "source_sha256" to sourceHash,
                            "schema_version" to "1",
                            "timezone" to "America/Edmonton",
                            "time_epoch" to "service-day local noon minus 12 elapsed hours",
                            "origin" to "City of Calgary scheduled GTFS",
                        )
                    metadata.forEach { (k, v) ->
                        db.execSQL("INSERT INTO metadata VALUES(?,?)", arrayOf(k, v))
                    }
                    db.execSQL(
                        "INSERT INTO metadata SELECT 'max_departure_seconds',CAST(MAX(departure_seconds) AS TEXT) FROM stop_times"
                    )
                    db.rawQuery(
                            "SELECT COUNT(*) FROM (SELECT arrival_seconds,LAG(departure_seconds) OVER(PARTITION BY trip_id ORDER BY sequence) prior FROM stop_times) WHERE arrival_seconds<prior",
                            null,
                        )
                        .use {
                            require(it.moveToFirst() && it.getInt(0) == 0) { "Trip times regress" }
                        }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
                db.execSQL("ANALYZE")
            }
        }
        GenerationStore.validate(target, sourceHash)
        return sourceHash
    }

    companion object {
        val FILES =
            setOf(
                "agency.txt",
                "stops.txt",
                "routes.txt",
                "trips.txt",
                "calendar.txt",
                "calendar_dates.txt",
                "stop_times.txt",
                "shapes.txt",
            )

        fun text(value: String?, maximum: Int = 300, required: Boolean = true): String {
            require(
                value != null &&
                    value.length <= maximum &&
                    value.none { it.code < 32 || it.code == 127 } &&
                    (!required || value.isNotEmpty())
            )
            return value
        }

        fun id(value: String?) = text(value, 160)

        fun integer(value: String?): Int {
            require(value != null && value.matches(Regex("[0-9]{1,9}")))
            return value.toInt()
        }

        fun seconds(value: String?): Int {
            require(value != null && value.matches(Regex("[0-9]{1,2}:[0-5][0-9]:[0-5][0-9]")))
            val (h, m, s) = value.split(':').map(String::toInt)
            require(h < 48)
            return h * 3600 + m * 60 + s
        }

        fun day(value: String?): Long {
            require(value != null && value.matches(Regex("[0-9]{8}")))
            return LocalDate.parse(value, DateTimeFormatter.BASIC_ISO_DATE).toEpochDay()
        }
    }
}
