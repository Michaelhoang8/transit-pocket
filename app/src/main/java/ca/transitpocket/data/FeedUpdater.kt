package ca.transitpocket.data

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.*

class FeedUpdater(
    private val context: Context,
    private val store: GenerationStore,
    private val client: OkHttpClient = defaultClient(),
) {
    private val lock = Mutex()

    suspend fun refresh(): String =
        withContext(Dispatchers.IO) {
            lock.withLock {
                val feed = File.createTempFile("publisher-", ".zip", context.cacheDir)
                try {
                    val coroutine = coroutineContext
                    download(PUBLISHER_URL, feed) { coroutine.ensureActive() }
                    val digest = GenerationStore.sha(feed)
                    if (digest == store.sourceHash())
                        return@withContext "Publisher checked · same schedule"
                    store.replace(
                        import = { target ->
                            GtfsImporter(context).build(feed, target) { coroutine.ensureActive() }
                        }
                    )
                    "Schedule updated"
                } finally {
                    feed.delete()
                }
            }
        }

    /**
     * Production redirects remain HTTPS; fixture transports are injected in tests, never app
     * settings.
     */
    internal suspend fun download(initial: String, target: File, cancelled: () -> Unit) {
        var url = initial
        repeat(6) { redirect ->
            require(url.startsWith("https://")) { "Insecure feed redirect rejected" }
            val next =
                request(
                    Request.Builder()
                        .url(url)
                        .header("User-Agent", "TransitPocket/1.0 (offline schedule reader)")
                        .build()
                ) { result ->
                    if (result.code in setOf(301, 302, 303, 307, 308)) {
                        require(redirect < 5) { "Too many feed redirects" }
                        result.header("Location")?.let {
                            result.request.url.resolve(it)?.toString()
                        } ?: error("Missing feed redirect")
                    } else {
                        check(result.isSuccessful) { "Publisher returned HTTP ${result.code}" }
                        val body = checkNotNull(result.body) { "Empty publisher response" }
                        check(body.contentLength() <= 50_000_000) {
                            "Publisher ZIP exceeds size limit"
                        }
                        cancelled()
                        body.byteStream().use { input ->
                            FileOutputStream(target).use { output ->
                                val buffer = ByteArray(65536)
                                var count = 0L
                                while (true) {
                                    cancelled()
                                    val size = input.read(buffer)
                                    if (size < 0) break
                                    count += size
                                    check(count <= 50_000_000)
                                    output.write(buffer, 0, size)
                                }
                                check(count > 0)
                                output.fd.sync()
                            }
                        }
                        null
                    }
                }
            if (next == null) return
            url = next
        }
        error("Feed redirect limit")
    }

    private suspend fun <T> request(request: Request, consume: (Response) -> T): T {
        val completed = CompletableDeferred<Unit>()
        try {
            return suspendCancellableCoroutine { continuation ->
                val call = client.newCall(request)
                continuation.invokeOnCancellation { call.cancel() }
                try {
                    call.enqueue(
                        object : Callback {
                            override fun onFailure(call: Call, e: IOException) {
                                try {
                                    if (continuation.isActive) continuation.resumeWithException(e)
                                } finally {
                                    completed.complete(Unit)
                                }
                            }

                            override fun onResponse(call: Call, response: Response) {
                                try {
                                    val result = response.use(consume)
                                    if (continuation.isActive) continuation.resume(result)
                                } catch (failure: Exception) {
                                    if (continuation.isActive)
                                        continuation.resumeWithException(failure)
                                } finally {
                                    completed.complete(Unit)
                                }
                            }
                        }
                    )
                } catch (failure: Exception) {
                    completed.complete(Unit)
                    throw failure
                }
            }
        } finally {
            // A cancelled continuation can resume before its callback unwinds.
            // Join callback ownership before deleting its file or releasing the writer.
            withContext(NonCancellable) { completed.await() }
        }
    }

    companion object {
        const val PUBLISHER_URL = "https://data.calgary.ca/download/npk7-z3bj/application%2Fzip"

        fun defaultClient(): OkHttpClient =
            OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .callTimeout(120, TimeUnit.SECONDS)
                .build()
    }
}
