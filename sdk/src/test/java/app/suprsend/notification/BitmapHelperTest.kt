package app.suprsend.notification

import app.suprsend.SSInternal
import app.suprsend.testing.LocalHttpServer
import app.suprsend.testing.LocalHttpServer.Reply
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Base64

/** Notification images: bounded time and size, scaled down without dropping below the target size. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class BitmapHelperTest {

    private lateinit var server: LocalHttpServer

    @Before
    fun setUp() {
        SSInternal.context = RuntimeEnvironment.getApplication()
        server = LocalHttpServer()
    }

    @After
    fun tearDown() {
        server.close()
        BitmapHelper.connectTimeoutMillis = 10_000
        BitmapHelper.readTimeoutMillis = 15_000
    }

    @Test
    fun sampleSizeNeverDropsBelowTheMaxDimension() {
        assertEquals(1, BitmapHelper.calculateInSampleSize(1000, 500, 1440))
        assertEquals(1, BitmapHelper.calculateInSampleSize(2879, 100, 1440))
        assertEquals(2, BitmapHelper.calculateInSampleSize(2880, 1000, 1440))
        assertEquals(4, BitmapHelper.calculateInSampleSize(4000, 6000, 1440))
        assertEquals(2, BitmapHelper.calculateInSampleSize(512, 512, 256))
        assertEquals(1, BitmapHelper.calculateInSampleSize(-1, -1, 1440))
    }

    @Test
    fun imageIsDownloadedAndDecoded() {
        val png = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg=="
        )
        server.handler = { Reply(200, png) }

        assertNotNull(BitmapHelper.getBitmapFromUrl(server.url("/image.png"), 256))
    }

    @Test
    fun stalledImageHostReturnsNullWithinTheTimeout() {
        BitmapHelper.readTimeoutMillis = 200
        server.handler = { Reply(200, ByteArray(0), delayMillis = 3000) }
        val started = System.currentTimeMillis()

        assertNull(BitmapHelper.getBitmapFromUrl(server.url("/image.png"), 256))
        assertTrue("returned after the read timeout, not the server delay", System.currentTimeMillis() - started < 2000)
    }

    @Test
    fun oversizedImageIsSkipped() {
        server.handler = { Reply(200, ByteArray(0), contentLength = 6L * 1024 * 1024) }

        assertNull(BitmapHelper.getBitmapFromUrl(server.url("/image.png"), 256))
    }

    @Test
    fun errorStatusReturnsNull() {
        server.handler = { Reply(404, "missing") }

        assertNull(BitmapHelper.getBitmapFromUrl(server.url("/image.png"), 256))
    }

    @Test
    fun nonHttpUrlIsSkipped() {
        assertNull(BitmapHelper.getBitmapFromUrl("file:///etc/hosts", 256))
        assertTrue(server.requests.isEmpty())
    }
}
