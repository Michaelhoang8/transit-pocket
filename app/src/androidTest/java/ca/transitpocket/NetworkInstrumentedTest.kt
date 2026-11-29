package ca.transitpocket

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import ca.transitpocket.data.FeedUpdater
import ca.transitpocket.data.GenerationStore
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Explicit local HTTPS fault fixtures; these are not publisher updates. */
@RunWith(AndroidJUnit4::class)
class NetworkInstrumentedTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun fixture(work: suspend (MockWebServer, FeedUpdater, File) -> Unit) = runBlocking {
        val certificate =
            HeldCertificate.Builder()
                .commonName("localhost")
                .addSubjectAlternativeName("localhost")
                .build()
        val server = MockWebServer()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        server.useHttps(serverTls.sslSocketFactory(), false)
        server.start()
        val clientTls =
            HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        val client =
            FeedUpdater.defaultClient()
                .newBuilder()
                .sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager)
                .build()
        val file = File(context.cacheDir, "https-fixture.zip")
        try {
            work(server, FeedUpdater(context, GenerationStore(context), client), file)
        } finally {
            file.delete()
            server.shutdown()
            client.dispatcher.executorService.shutdown()
            client.connectionPool.evictAll()
        }
    }

    @Test
    fun boundedHttpsRedirectWritesExactFixtureBytes() = fixture { server, updater, file ->
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/actual"))
        server.enqueue(MockResponse().setBody("explicit fixture payload"))
        updater.download(server.url("/feed").toString(), file) {}
        assertEquals("explicit fixture payload", file.readText())
        assertEquals(2, server.requestCount)
    }

    @Test
    fun insecureRedirectIsRejectedWithoutFollowingIt() = fixture { server, updater, file ->
        server.enqueue(
            MockResponse().setResponseCode(302).setHeader("Location", "http://localhost/fixture")
        )
        var rejected = false
        try {
            updater.download(server.url("/feed").toString(), file) {}
        } catch (expected: IllegalArgumentException) {
            rejected = true
        }
        assertTrue(rejected)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun oversizedDeclaredBodyIsRejectedBeforeImport() = fixture { server, updater, file ->
        server.enqueue(MockResponse().setBody("fixture").setHeader("Content-Length", "50000001"))
        var rejected = false
        try {
            updater.download(server.url("/feed").toString(), file) {}
        } catch (expected: IllegalStateException) {
            rejected = true
        }
        assertTrue(rejected)
    }

    @Test
    fun publisherErrorIsAnErrorNotAnEmptySuccessfulSchedule() = fixture { server, updater, file ->
        server.enqueue(MockResponse().setResponseCode(503))
        var rejected = false
        try {
            updater.download(server.url("/feed").toString(), file) {}
        } catch (expected: IllegalStateException) {
            rejected = true
        }
        assertTrue(rejected)
        assertFalse(file.exists())
    }

    @Test
    fun cancellationClosesSlowResponseWithoutWaitingForReadTimeout() =
        fixture { server, updater, file ->
            coroutineScope {
                server.enqueue(
                    MockResponse().setBody("x".repeat(1000)).throttleBody(1, 1, TimeUnit.SECONDS)
                )
                val task =
                    launch(Dispatchers.IO) {
                        updater.download(server.url("/slow").toString(), file) { ensureActive() }
                    }
                withContext(Dispatchers.IO) {
                    assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
                }
                val started = android.os.SystemClock.elapsedRealtime()
                task.cancelAndJoin()
                assertTrue(android.os.SystemClock.elapsedRealtime() - started < 5000)
            }
        }

    @Test
    fun cancelledResponseCallbackIsJoinedBeforeTheTargetCanBeReused() = runBlocking {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val requests = AtomicInteger()
        val client =
            FeedUpdater.defaultClient()
                .newBuilder()
                .addInterceptor { chain ->
                    val number = requests.incrementAndGet()
                    val bytes = "controlled response $number".toByteArray()
                    val body =
                        object : ResponseBody() {
                            override fun contentType() = null

                            override fun contentLength(): Long {
                                if (number == 1) {
                                    entered.countDown()
                                    check(release.await(10, TimeUnit.SECONDS))
                                }
                                return bytes.size.toLong()
                            }

                            override fun source() = Buffer().write(bytes)
                        }
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("Fixture")
                        .body(body)
                        .build()
                }
                .build()
        val updater = FeedUpdater(context, GenerationStore(context), client)
        val file = File(context.cacheDir, "blocked-callback-fixture.zip")
        try {
            val first =
                launch(Dispatchers.IO) {
                    updater.download("https://fixture.invalid/", file) { ensureActive() }
                }
            assertTrue(withContext(Dispatchers.IO) { entered.await(5, TimeUnit.SECONDS) })
            first.cancel()
            delay(50)
            assertFalse("cancelled caller must still own its callback", first.isCompleted)
            release.countDown()
            first.join()
            updater.download("https://fixture.invalid/", file) { ensureActive() }
            assertEquals("controlled response 2", file.readText())
        } finally {
            release.countDown()
            file.delete()
            client.dispatcher.executorService.shutdown()
            client.connectionPool.evictAll()
        }
    }
}
