package ca.transitpocket.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Immutable DB files, atomic pointer publication and per-generation read leases. */
class GenerationStore(private val context: Context) {
    val directory = File(context.filesDir, "schedules").apply { mkdirs() }
    private val pointer = File(directory, "active.json")
    private val writer = Mutex()
    private val lock = Any()
    private var active: JSONObject? = null
    private val readers = mutableMapOf<String, Int>()
    private var previous: String? = null
    private var pending: String? = null

    suspend fun initialize() =
        withContext(Dispatchers.IO) {
            writer.withLock {
                if (active != null) return@withLock
                if (pointer.exists()) {
                    val saved = JSONObject(pointer.readText())
                    verifyPointer(saved)
                    synchronized(lock) { active = saved }
                } else {
                    val manifest =
                        context.assets.open("database-manifest.json").bufferedReader().use {
                            JSONObject(it.readText())
                        }
                    val stage = File(directory, "bundled.stage")
                    context.assets.open("schedule.payload").use { source ->
                        GZIPInputStream(source).use { input ->
                            FileOutputStream(stage).use { output ->
                                copyBounded(input, output, manifest.getLong("database_bytes"))
                                output.fd.sync()
                            }
                        }
                    }
                    check(
                        stage.length() == manifest.getLong("database_bytes") &&
                            sha(stage) == manifest.getString("database_sha256")
                    ) {
                        "Bundled schedule integrity failure"
                    }
                    publish(stage, manifest.getString("source_sha256"))
                }
                cleanup()
            }
        }

    fun acquire(): SqlSchedule =
        synchronized(lock) {
            val entry = checkNotNull(active) { "Schedule is not initialized" }
            val name = entry.getString("file")
            val db = open(File(directory, name))
            readers[name] = (readers[name] ?: 0) + 1
            SqlSchedule(db) {
                synchronized(lock) {
                    readers[name] = checkNotNull(readers[name]) - 1
                    cleanup()
                }
            }
        }

    fun sourceHash(): String =
        synchronized(lock) { checkNotNull(active).getString("source_sha256") }

    suspend fun replace(import: (File) -> String, checkpoint: (String) -> Unit = {}) =
        withContext(Dispatchers.IO) {
            writer.withLock {
                val stage = File(directory, "update.stage")
                stage.delete()
                try {
                    val sourceHash = import(stage)
                    checkpoint("imported")
                    currentCoroutineContext().ensureActive()
                    publish(stage, sourceHash, checkpoint)
                } finally {
                    stage.delete()
                    cleanup()
                }
            }
        }

    private suspend fun publish(
        stage: File,
        sourceHash: String,
        checkpoint: (String) -> Unit = {},
    ) {
        currentCoroutineContext().ensureActive()
        check(sourceHash.matches(Regex("[0-9a-f]{64}")))
        validate(stage, sourceHash)
        FileOutputStream(stage, true).use { it.fd.sync() }
        val digest = sha(stage)
        val name = "$digest.sqlite"
        val destination = File(directory, name)
        synchronized(lock) { pending = name }
        try {
            if (destination.exists()) {
                check(sha(destination) == digest)
                stage.delete()
            } else check(stage.renameTo(destination)) { "Cannot install schedule generation" }
            syncDirectory()
            checkpoint("installed")
            currentCoroutineContext().ensureActive()
            val next =
                JSONObject()
                    .put("file", name)
                    .put("sha256", digest)
                    .put("source_sha256", sourceHash)
            // Cancellation before this section retains the old pointer. Once commit
            // begins, finish publication; callers reconcile accepted state on cancellation.
            withContext(NonCancellable) {
                synchronized(lock) {
                    val temporary = File(directory, "active.pending")
                    try {
                        FileOutputStream(temporary).use { stream ->
                            stream.write(next.toString().toByteArray())
                            stream.fd.sync() // Throws; Android AtomicFile.finishWrite only logs
                            // failures.
                        }
                        checkpoint("pointer-written")
                        Os.rename(
                            temporary.path,
                            pointer.path,
                        ) // Same-directory atomic rename, throws on failure.
                        previous = active?.getString("file")
                        active = next
                    } finally {
                        temporary.delete()
                    }
                }
                checkpoint("renamed")
                syncDirectory()
                checkpoint("committed")
            }
        } finally {
            synchronized(lock) { pending = null }
        }
    }

    private fun verifyPointer(entry: JSONObject) {
        val name = entry.getString("file")
        check(name.matches(Regex("[0-9a-f]{64}\\.sqlite"))) { "Invalid schedule pointer" }
        val file = File(directory, name)
        check(sha(file) == entry.getString("sha256")) { "Active schedule integrity failure" }
        validate(file, entry.getString("source_sha256"))
    }

    private fun cleanup() =
        synchronized(lock) {
            val keep =
                setOfNotNull(active?.getString("file"), previous, pending) +
                    readers.filterValues { it > 0 }.keys
            directory
                .listFiles()
                ?.filter { it.name.matches(Regex("[0-9a-f]{64}\\.sqlite")) && it.name !in keep }
                ?.forEach { it.delete() }
        }

    private fun syncDirectory() {
        check(directory.isDirectory)
        val fd = Os.open(directory.path, OsConstants.O_RDONLY, 0)
        try {
            Os.fsync(fd)
        } finally {
            Os.close(fd)
        }
    }

    companion object {
        fun sha(file: File): String =
            file.inputStream().use { input ->
                val digest = MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(65536)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                }
                digest.digest().joinToString("") { "%02x".format(it) }
            }

        fun open(file: File): SQLiteDatabase =
            SQLiteDatabase.openDatabase(
                file.path,
                null,
                SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
            )

        fun validate(file: File, sourceHash: String) {
            check(file.length() in 4096..200_000_000) { "Schedule database exceeds supported size" }
            open(file).use { db ->
                fun scalar(sql: String) =
                    db.rawQuery(sql, null).use {
                        check(it.moveToFirst())
                        it.getString(0)
                    }
                check(
                    scalar("PRAGMA application_id") == "1414548308" &&
                        scalar("PRAGMA user_version") == "1"
                )
                check(scalar("PRAGMA quick_check") == "ok")
                db.rawQuery("PRAGMA foreign_key_check", null).use { check(!it.moveToFirst()) }
                check(scalar("SELECT value FROM metadata WHERE key='source_sha256'") == sourceHash)
                check(scalar("SELECT timezone FROM agency") == "America/Edmonton")
            }
        }

        fun copyBounded(
            input: java.io.InputStream,
            output: java.io.OutputStream,
            limit: Long,
        ): Long {
            val buffer = ByteArray(65536)
            var count = 0L
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                count += n
                check(count <= limit) { "Input size limit exceeded" }
                output.write(buffer, 0, n)
            }
            return count
        }
    }
}
