package app.suprsend.user.preference

import android.os.Looper
import app.suprsend.base.Cancellable
import app.suprsend.base.ResponseCallback
import app.suprsend.model.ErrorType
import app.suprsend.user.preference.FakeNetworkClient.Companion.ok
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** The callback forms give the same result as the suspend forms, delivered on the main thread. */
class PreferencesCallbackTest : PreferenceTestBase() {

    private class Delivery<T>(val response: T, val onMainThread: Boolean)

    @Test
    fun getPreferencesDeliversOnMainThreadAndStoresData() {
        val delivery = awaitCallback<PreferenceAPIResponse> { preferences.getPreferences(callback = it) }

        assertTrue(delivery.onMainThread)
        assertTrue(delivery.response.isSuccess())
        assertSame(preferences.data, delivery.response.body)
        assertEquals(listOf("marketing", "newsletter"), delivery.response.body?.sections?.first()?.subcategories?.map { it.category })
    }

    @Test
    fun callbackFormsMatchSuspendForms() {
        respond { request ->
            when (request.endpoint) {
                "/category/" -> ok("""{"meta":{"count":1,"limit":10,"offset":0},"results":[${categoryJson("marketing")}]}""")
                "/category/marketing/" -> ok(categoryJson("marketing"))
                "/channel_preference/" -> ok("""{"channel_preferences":[{"channel":"email","is_restricted":true}]}""")
                else -> null
            }
        }
        val args = Preferences.CategoryArgs(limit = 10, offset = 0)

        assertEquals(
            runBlocking { preferences.getCategories(args) },
            awaitCallback<CategoriesAPIResponse> { preferences.getCategories(args, it) }.response
        )
        assertEquals(
            runBlocking { preferences.getCategory("marketing") },
            awaitCallback<CategoryAPIResponse> { preferences.getCategory("marketing", callback = it) }.response
        )
        assertEquals(
            runBlocking { preferences.getOverallChannelPreferences() },
            awaitCallback<PreferenceAPIResponse> { preferences.getOverallChannelPreferences(callback = it) }.response
        )
    }

    @Test
    fun categoryUpdateCallbacksReturnServerCategory() {
        respond { request -> if (request.method == "PATCH") ok(categoryJson("marketing", name = "Marketing (server)")) else null }
        loadSeed()

        val digest = awaitCallback<CategoryAPIResponse> {
            preferences.updateDigestScheduleInCategory("marketing", UpdateCategoryDigestSchedulePayload("daily"), callback = it)
        }.response
        val properties = awaitCallback<CategoryAPIResponse> {
            preferences.updatePropertiesInCategory(
                "marketing", listOf(UpdateCategoryPropertyPayload("region", PropertyValue.of("us"))), callback = it
            )
        }.response

        assertEquals("Marketing (server)", digest.body?.name)
        assertEquals("Marketing (server)", properties.body?.name)
        assertEquals(2, server.patches().size)
    }

    @Test
    fun validationErrorsArriveThroughCallback() {
        val category = awaitCallback<CategoryAPIResponse> { preferences.getCategory("", callback = it) }.response
        val digest = awaitCallback<CategoryAPIResponse> {
            preferences.updateDigestScheduleInCategory("", UpdateCategoryDigestSchedulePayload("daily"), callback = it)
        }.response

        assertEquals("Category parameter is missing", category.error?.message)
        assertEquals("Category parameter is missing", digest.error?.message)
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun unexpectedExceptionBecomesErrorResponse() {
        respond { throw IllegalStateException("boom") }

        val delivery = awaitCallback<PreferenceAPIResponse> { preferences.getPreferences(callback = it) }

        assertTrue(delivery.onMainThread)
        assertFalse(delivery.response.isSuccess())
        assertEquals(ErrorType.UNKNOWN_ERROR, delivery.response.error?.type)
        assertEquals("boom", delivery.response.error?.message)
    }

    @Test
    fun callbackIsNotCalledSynchronously() {
        val called = AtomicBoolean(false)
        preferences.getCategory("", callback = ResponseCallback { called.set(true) })
        assertFalse(called.get())
        deliverEvents()
        assertTrue(called.get())
    }

    @Test
    fun cancelledRequestSkipsCallback() {
        val fetchStarted = CountDownLatch(1)
        val release = CountDownLatch(1)
        respond { request ->
            if (request.isFetch) {
                fetchStarted.countDown()
                release.await(5, TimeUnit.SECONDS)
            }
            null
        }
        val called = AtomicBoolean(false)

        val request = preferences.getPreferences(callback = ResponseCallback { called.set(true) })
        pumpMainLooperUntil { fetchStarted.count == 0L }
        request.cancel()
        request.cancel() // safe to call twice
        release.countDown()
        pumpMainLooperUntil(timeoutMillis = 500) { false }

        assertFalse(called.get())
        assertEquals("the request already sent still completes", 1, server.fetches().size)
    }

    /** Starts a callback call, then runs the main looper until the callback fires (the request itself runs on IO). */
    private fun <T> awaitCallback(start: (ResponseCallback<T>) -> Cancellable): Delivery<T> {
        val delivery = AtomicReference<Delivery<T>>()
        start(ResponseCallback { response -> delivery.set(Delivery(response, Looper.myLooper() == Looper.getMainLooper())) })
        pumpMainLooperUntil { delivery.get() != null }
        val result = delivery.get()
        assertNotNull("callback was not called", result)
        return result
    }

    private fun pumpMainLooperUntil(timeoutMillis: Long = 3000, done: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (!done() && System.currentTimeMillis() < deadline) {
            deliverEvents()
            Thread.sleep(10)
        }
        deliverEvents()
    }

    private fun categoryJson(slug: String, name: String = "Marketing") = Fixtures.categoryJson(slug, name, "opt_in")
}
