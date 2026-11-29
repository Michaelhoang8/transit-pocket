package ca.transitpocket

import androidx.test.platform.app.InstrumentationRegistry
import ca.transitpocket.data.*
import java.io.File
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opt-in actual network evidence, excluded from deterministic CI. */
class LivePublisherTest {
    @Test
    fun deliberatePublisherRefresh() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("livePublisher") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = GenerationStore(context)
        store.initialize()
        val before = store.sourceHash()
        val started = android.os.SystemClock.elapsedRealtime()
        val message = FeedUpdater(context, store).refresh()
        File(context.getExternalFilesDir(null), "live-publisher-check.json")
            .writeText(
                JSONObject()
                    .put("checked_at_utc", Instant.now().toString())
                    .put("url", FeedUpdater.PUBLISHER_URL)
                    .put("source_before", before)
                    .put("source_after", store.sourceHash())
                    .put("result", message)
                    .put("elapsed_ms", android.os.SystemClock.elapsedRealtime() - started)
                    .put(
                        "scope",
                        "Actual HTTPS publisher download through the Android application's update implementation; not a fixture response.",
                    )
                    .toString(2)
            )
    }
}
