package ca.transitpocket

import android.content.ContextWrapper
import android.os.Process
import androidx.test.platform.app.InstrumentationRegistry
import ca.transitpocket.data.*
import java.io.File
import java.io.FileOutputStream
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Only the explicit two-process recovery harness opts into these crashes. */
class CrashRecoveryTest {
    @Test
    fun controlledProcessDeathAndFreshProcessRecovery(): Unit = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.containsKey("recoveryMode"))
        val phase = checkNotNull(args.getString("checkpoint"))
        require(phase in listOf("imported", "installed", "pointer-written", "renamed"))
        val nonce = checkNotNull(args.getString("recoveryNonce"))
        require(nonce.matches(Regex("[a-f0-9]{32}")))
        require(args.getString("recoveryMode") in listOf("crash", "verify"))
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(target.cacheDir, "crash-recovery-$nonce-$phase").apply { mkdirs() }
        val context =
            object : ContextWrapper(target) {
                override fun getFilesDir() = root
            }
        val store = GenerationStore(context)
        store.initialize()
        val old = "fc11f07852e09f26eb809e9c93994ee835900b3c3c244cd8b5c29978dea0ef1e"
        val fixture = "9".repeat(64)
        if (args.getString("recoveryMode") == "crash") {
            assertEquals(old, store.sourceHash())
            store.replace(
                import = { stage ->
                    target.assets.open("schedule.payload").use { source ->
                        GZIPInputStream(source).use { input ->
                            stage.outputStream().use { input.copyTo(it) }
                        }
                    }
                    android.database.sqlite.SQLiteDatabase.openDatabase(stage.path, null, 0).use {
                        it.execSQL(
                            "UPDATE metadata SET value=? WHERE key='source_sha256'",
                            arrayOf(fixture),
                        )
                    }
                    fixture
                },
                checkpoint = { observed ->
                    if (observed == phase) {
                        FileOutputStream(File(root, "reached.txt")).use {
                            it.write(observed.toByteArray())
                            it.fd.sync()
                        }
                        Process.killProcess(Process.myPid())
                        error("Expected controlled process death")
                    }
                },
            )
        } else {
            assertEquals(phase, File(root, "reached.txt").readText())
            val expected = if (phase == "renamed") fixture else old
            assertEquals(expected, store.sourceHash())
            store.acquire().use { assertEquals(927070, it.info.departures) }
            File(target.getExternalFilesDir(null), "recovery-$phase.json")
                .writeText(
                    JSONObject()
                        .put("passed", true)
                        .put("checkpoint", phase)
                        .put("run_nonce", nonce)
                        .put("accepted_source", expected)
                        .put(
                            "fixture",
                            "Explicit metadata mutation and process kill; no publisher revision claim",
                        )
                        .toString(2)
                )
            root.deleteRecursively()
        }
    }
}
