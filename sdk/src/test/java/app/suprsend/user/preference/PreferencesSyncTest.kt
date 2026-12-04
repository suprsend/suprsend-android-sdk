package app.suprsend.user.preference

import android.os.Looper
import app.suprsend.Emitter
import app.suprsend.SSInternal
import app.suprsend.model.ApiResponse
import app.suprsend.model.ErrorType
import app.suprsend.model.ResponseStatus
import app.suprsend.testing.FakeNetworkClient.Companion.ok
import app.suprsend.testing.FakeNetworkClient.Companion.status
import app.suprsend.user.preference.Fixtures.categoryJson
import app.suprsend.user.preference.Fixtures.seedWith
import app.suprsend.user.preference.PreferenceOptions.OPT_IN
import app.suprsend.user.preference.PreferenceOptions.OPT_OUT
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** Ports the Swift SDK's PreferencesSyncTests, plus the Android-specific fixes (threads, snapshots, logout). */
class PreferencesSyncTest : PreferenceTestBase() {

    // region Swift PreferencesSyncTests

    @Test
    fun failedStatusWithoutErrorObjectIsAnErrorAndKeepsData() = runBlocking<Unit> {
        val fetches = AtomicInteger()
        respond { request ->
            if (!request.isFetch) null
            else if (fetches.incrementAndGet() == 1) ok(Fixtures.seedJson)
            else status(429, """{"message":"Too many requests"}""")
        }

        loadSeed()
        val loaded = preferences.data
        val second = preferences.getPreferences()

        assertEquals(ResponseStatus.ERROR, second.status)
        assertEquals(429, second.statusCode)
        assertEquals(ErrorType.UNKNOWN_ERROR, second.error?.type)
        assertSame(loaded, preferences.data)
    }

    @Test
    fun categoryUpdateMergesReplyWithoutRefetching() {
        respond { request ->
            when {
                request.method == "PATCH" && request.endpoint == "/category/marketing/" ->
                    ok(categoryJson("marketing", "Marketing (server)", "opt_out"))
                request.method == "PATCH" && request.endpoint == "/category/newsletter/" ->
                    ok(categoryJson("newsletter", "Newsletter (server)", "opt_out"))
                else -> null
            }
        }
        loadSeed()

        assertTrue(preferences.updateCategoryPreference("marketing", OPT_OUT).isSuccess())
        Thread.sleep(500)
        assertTrue(preferences.updateCategoryPreference("newsletter", OPT_OUT).isSuccess())
        // Marketing is sent at ~1.0s while newsletter is still debouncing; newsletter is sent at ~1.5s.
        waitForDebounce()

        assertEquals(2, updates.size)
        // The first merge (marketing) must keep the still-pending newsletter edit.
        assertEquals(OPT_OUT, category("newsletter", updates[0].body)?.preference)
        assertEquals("Marketing (server)", category("marketing")?.name)
        assertEquals("Newsletter (server)", category("newsletter")?.name)
        assertEquals(1, server.fetches().size)
        assertEquals(2, server.patches().size)

        val marketingBody = body(server.patches().first { it.endpoint == "/category/marketing/" })
        assertEquals("opt_out", marketingBody.getString("preference"))
        assertEquals(emptyList<String>(), strings(marketingBody.getJSONArray("opt_out_channels")))
    }

    @Test
    fun digestUpdateReturnsServerCategoryAndMergesIt() = runBlocking<Unit> {
        respond { request ->
            if (request.method == "PATCH" && request.endpoint == "/category/marketing/")
                ok(categoryJson("marketing", "Marketing (server)", "opt_in"))
            else null
        }
        loadSeed()

        val response = preferences.updateDigestScheduleInCategory(
            "marketing", UpdateCategoryDigestSchedulePayload(id = "weekly", time = "09:00")
        )

        assertTrue(response.isSuccess())
        assertEquals("marketing", response.body?.category)
        assertEquals("Marketing (server)", response.body?.name)
        assertEquals("Marketing (server)", category("marketing")?.name)
        assertEquals(1, server.fetches().size)

        val sent = body(server.patches().single())
        val schedule = sent.getJSONObject("digest_schedule")
        assertEquals("weekly", schedule.getString("id"))
        assertEquals("09:00", schedule.getString("time"))
        assertFalse(schedule.has("dtstart"))
        assertEquals("opt_in", sent.getString("preference"))

        deliverEvents()
        assertEquals(1, updates.size)
    }

    @Test
    fun readMethodsDecodeTheirBodies() = runBlocking<Unit> {
        respond { request ->
            when (request.endpoint) {
                "/category/" -> ok(
                    """{"meta":{"count":2,"limit":10,"offset":0},"results":[""" +
                        categoryJson("marketing", "Marketing", "opt_in") + "," +
                        categoryJson("newsletter", "Newsletter", "opt_out") + "]}"
                )
                "/category/marketing/" -> ok(categoryJson("marketing", "Marketing", "opt_in"))
                "/channel_preference/" -> ok("""{"channel_preferences":[{"channel":"email","is_restricted":true}]}""")
                else -> null
            }
        }

        val categories = preferences.getCategories(Preferences.CategoryArgs(limit = 10, offset = 0))
        assertEquals(listOf("marketing", "newsletter"), categories.body?.results?.map { it.category })
        assertEquals(2, categories.body?.meta?.count)
        assertTrue(server.requests.last().query.contains("limit=10&offset=0"))

        assertEquals("Marketing", preferences.getCategory("marketing").body?.name)

        val channels = preferences.getOverallChannelPreferences()
        assertEquals("email", channels.body?.channelPreferences?.first()?.channel)
        assertEquals(true, channels.body?.channelPreferences?.first()?.isRestricted)

        deliverEvents()
        assertTrue("reads must not emit events", updates.isEmpty())
    }

    // endregion

    // region URLs and errors

    @Test
    fun urlsUseV1RoutesAndEncodePathSegments() = runBlocking<Unit> {
        SSInternal.suprSendData.distinctId = "john doe+1"
        SSInternal.suprSendData.tenantId = "tenant a"

        preferences.getPreferences(Preferences.Args(tags = PreferenceTags.of(mapOf("b" to 1, "a" to "x"))))
        preferences.getCategory("a b/c")

        assertEquals(
            "https://host.test/v1/user/john%20doe%2B1/preference/?tenant_id=tenant%20a&show_opt_out_channels=true" +
                "&tags=%7B%22a%22%3A%22x%22%2C%22b%22%3A1%7D",
            server.requests[0].url
        )
        assertEquals(
            "https://host.test/v1/user/john%20doe%2B1/preference/category/a%20b%2Fc/?tenant_id=tenant%20a&show_opt_out_channels=true",
            server.requests[1].url
        )
    }

    @Test
    fun failedSendEmitsServerErrorAndKeepsOptimisticData() {
        respond { request ->
            if (request.method == "PATCH") status(400, """{"error":{"type":"VALIDATION_ERROR","message":"bad tenant"}}""")
            else null
        }
        loadSeed()

        preferences.updateCategoryPreference("marketing", OPT_OUT)
        waitForDebounce()

        assertEquals(1, errors.size)
        assertEquals(400, errors[0].statusCode)
        assertEquals(ErrorType.VALIDATION_ERROR, errors[0].error?.type)
        assertEquals("bad tenant", errors[0].error?.message)
        assertTrue(updates.isEmpty())
        // Swift parity: the optimistic change stays until the next getPreferences.
        assertEquals(OPT_OUT, category("marketing")?.preference)
    }

    @Test
    fun transportFailureIsANetworkError() {
        respond { request ->
            if (request.method == "PATCH") ApiResponse(ResponseStatus.ERROR, 500, "", exception = IOException("timeout"))
            else null
        }
        loadSeed()

        preferences.updateCategoryPreference("marketing", OPT_OUT)
        waitForDebounce()

        assertEquals(ErrorType.NETWORK_ERROR, errors.single().error?.type)
        assertEquals(500, errors.single().statusCode)
    }

    @Test
    fun overallChannelUpdateIsOptimisticThenRefetchesAndEmits() {
        respond { request ->
            if (request.method == "PATCH" && request.endpoint == "/channel_preference/")
                ok("""{"channel_preferences":[{"channel":"email","is_restricted":true}]}""")
            else null
        }
        loadSeed()

        val response = preferences.updateOverallChannelPreference("email", ChannelLevelPreferenceOptions.REQUIRED)
        assertEquals(true, response.body?.channelPreferences?.single()?.isRestricted)

        waitForDebounce()

        val sent = body(server.patches().single()).getJSONArray("channel_preferences").getJSONObject(0)
        assertEquals("email", sent.getString("channel"))
        assertEquals(true, sent.getBoolean("is_restricted"))
        assertEquals(2, server.fetches().size)
        assertEquals(1, updates.size)
    }

    @Test
    fun wireValuesIgnoreDeviceLocale() {
        val original = Locale.getDefault()
        Locale.setDefault(Locale("tr", "TR"))
        try {
            loadSeed()
            // Off then back on within the debounce: one request, for opt-in.
            preferences.updateCategoryPreference("marketing", OPT_OUT)
            preferences.updateCategoryPreference("marketing", OPT_IN)
            waitForDebounce()

            val sent = body(server.patches().single())
            assertEquals("opt_in", sent.getString("preference"))
            assertFalse("opt-in with opt-out channels shown leaves channels to the backend", sent.has("opt_out_channels"))
        } finally {
            Locale.setDefault(original)
        }
    }

    // endregion

    // region Android fix: listener thread

    @Test
    fun listenersRunOnTheMainThread() {
        loadSeed()
        val onMainThread = CopyOnWriteArrayList<Boolean>()
        emitter.on(Emitter.Event.PREFERENCES_UPDATED) { onMainThread.add(Looper.myLooper() == Looper.getMainLooper()) }

        preferences.updateCategoryPreference("marketing", OPT_OUT)
        Thread.sleep(1700)
        assertTrue("nothing runs on the background thread", onMainThread.isEmpty())

        deliverEvents()
        assertEquals(listOf(true), onMainThread)
    }

    @Test
    fun listenerRemovedBeforeDeliveryIsNotCalled() {
        loadSeed()
        val calls = AtomicInteger()
        val listener = emitter.on(Emitter.Event.PREFERENCES_UPDATED) { calls.incrementAndGet() }

        preferences.updateCategoryPreference("marketing", OPT_OUT)
        Thread.sleep(1700) // event is now queued on the main thread
        emitter.off(listener) // e.g. the screen's onPause
        deliverEvents()

        assertEquals(0, calls.get())
    }

    // endregion

    // region Android fix: immutable snapshots

    @Test
    fun updatesReturnNewSnapshotsAndNeverChangeOldOnes() {
        loadSeed()
        val before = preferences.data!!

        val response = preferences.updateCategoryPreference("marketing", OPT_OUT)

        assertEquals(OPT_IN, category("marketing", before)?.preference)
        assertEquals(OPT_OUT, category("marketing")?.preference)
        assertNotEquals(before, preferences.data)
        assertSame(preferences.data, response.body)
        assertSame("untouched categories are reused", category("newsletter", before), category("newsletter"))
    }

    @Test
    fun channelOptInSwitchesCategoryOnInTheNewSnapshotOnly() {
        val channels = """[{"channel":"email","preference":"opt_out","is_editable":true},{"channel":"sms","preference":"opt_out","is_editable":true}]"""
        respond { request -> if (request.isFetch) ok(seedWith(categoryJson("digest", "Digest", "opt_out", channels))) else null }
        loadSeed()
        val before = preferences.data!!

        val response = preferences.updateChannelPreferenceInCategory("email", OPT_IN, "digest")

        val after = category("digest", response.body)!!
        assertEquals(OPT_IN, after.preference)
        assertEquals(OPT_IN, after.channels!!.first { it.channel == "email" }.preference)
        assertEquals(OPT_OUT, category("digest", before)?.preference)
        assertEquals(OPT_OUT, category("digest", before)?.channels?.first { it.channel == "email" }?.preference)

        waitForDebounce()
        val sent = body(server.patches().single())
        assertEquals("opt_in", sent.getString("preference"))
        assertEquals(listOf("sms"), strings(sent.getJSONArray("opt_out_channels")))
    }

    @Test
    fun parallelTogglesLoseNoUpdates() {
        val slugs = (0 until 10).map { "c$it" }
        val bothIn = """[{"channel":"email","preference":"opt_in","is_editable":true},{"channel":"sms","preference":"opt_in","is_editable":true}]"""
        val bothOut = """[{"channel":"email","preference":"opt_out","is_editable":true},{"channel":"sms","preference":"opt_out","is_editable":true}]"""
        respond { request ->
            when {
                request.isFetch -> ok(seedWith(*slugs.map { categoryJson(it, it, "opt_in", bothIn) }.toTypedArray()))
                request.method == "PATCH" -> {
                    val slug = request.endpoint.removePrefix("/category/").removeSuffix("/")
                    ok(categoryJson(slug, "$slug (server)", "opt_in", bothOut))
                }
                else -> null
            }
        }
        loadSeed()

        val pool = Executors.newFixedThreadPool(8)
        val start = CountDownLatch(1)
        val tasks = (0 until 50).map { i ->
            pool.submit {
                start.await()
                // Each category gets both an email and an sms opt-out, from different threads.
                val channel = if ((i / 10) % 2 == 0) "email" else "sms"
                preferences.updateChannelPreferenceInCategory(channel, OPT_OUT, slugs[i % 10])
            }
        }
        start.countDown()
        tasks.forEach { it.get(5, TimeUnit.SECONDS) }
        pool.shutdown()

        slugs.forEach { slug ->
            assertEquals(slug, listOf(OPT_OUT, OPT_OUT), category(slug)?.channels?.map { it.preference })
        }

        waitForDebounce()
        assertEquals("one request per category", 10, server.patches().size)
        server.patches().forEach { patch ->
            assertEquals(setOf("email", "sms"), strings(body(patch).getJSONArray("opt_out_channels")).toSet())
        }
        slugs.forEach { assertEquals("$it (server)", category(it)?.name) }
    }

    // endregion

    // region Android fix: cross-user leak

    @Test
    fun logoutDropsQueuedUpdate() {
        loadSeed()
        preferences.updateCategoryPreference("marketing", OPT_OUT)

        preferences.reset()
        SSInternal.suprSendData.distinctId = "U2"
        loadSeed()
        waitForDebounce()

        assertTrue(server.patches().isEmpty())
        assertTrue(server.fetches().last().url.contains("/v1/user/U2/"))
        assertEquals(OPT_IN, category("marketing")?.preference)
        assertTrue(updates.isEmpty())
        assertTrue(errors.isEmpty())
    }

    @Test
    fun inFlightReplyForPreviousUserIsIgnored() {
        val patchStarted = CountDownLatch(1)
        val release = CountDownLatch(1)
        respond { request ->
            if (request.method == "PATCH") {
                patchStarted.countDown()
                release.await(5, TimeUnit.SECONDS)
                ok(categoryJson("marketing", "Marketing (U1 server)", "opt_out"))
            } else null
        }
        loadSeed()
        preferences.updateCategoryPreference("marketing", OPT_OUT)
        assertTrue(patchStarted.await(3, TimeUnit.SECONDS))

        preferences.reset()
        SSInternal.suprSendData.distinctId = "U2"
        loadSeed()
        release.countDown()
        Thread.sleep(300)
        deliverEvents()

        assertTrue(server.patches().single().url.contains("/v1/user/U1/"))
        assertEquals("Marketing", category("marketing")?.name)
        assertEquals(OPT_IN, category("marketing")?.preference)
        assertTrue(updates.isEmpty())
        assertTrue(errors.isEmpty())
    }

    @Test
    fun fetchReplyForPreviousUserIsIgnored() {
        val fetchStarted = CountDownLatch(1)
        val release = CountDownLatch(1)
        respond { request ->
            if (request.isFetch && request.url.contains("/user/U1/")) {
                fetchStarted.countDown()
                release.await(5, TimeUnit.SECONDS)
                ok(Fixtures.seedJson)
            } else null
        }
        val result = AtomicReference<PreferenceAPIResponse>()
        val thread = Thread { result.set(runBlocking { preferences.getPreferences() }) }.apply { start() }
        assertTrue(fetchStarted.await(3, TimeUnit.SECONDS))

        preferences.reset()
        SSInternal.suprSendData.distinctId = "U2"
        release.countDown()
        thread.join(3000)

        assertTrue(result.get().isSuccess())
        assertNull(preferences.data)
    }

    // endregion

    // region Tenant: updates go to the tenant the preferences were loaded for (web's resolveTenantId)

    @Test
    fun categoryUpdateAfterATenantChangeUsesTheLoadedDefaultTenant() {
        respond { request ->
            if (request.method == "PATCH") ok(categoryJson("marketing", "Marketing (server)", "opt_out")) else null
        }
        loadSeed() // no tenant: the default tenant's preferences
        SSInternal.suprSendData.tenantId = "T2"

        preferences.updateCategoryPreference("marketing", OPT_OUT)
        waitForDebounce()

        val patch = server.patches().single()
        assertFalse(patch.url, patch.query.contains("tenant_id"))
        assertEquals(1, updates.size)
        assertEquals("the reply is merged", "Marketing (server)", category("marketing")?.name)
    }

    @Test
    fun overallChannelUpdateAndRefetchAfterATenantChangeUseTheLoadedDefaultTenant() {
        loadSeed()
        SSInternal.suprSendData.tenantId = "T2"
        server.requests.clear()

        preferences.updateOverallChannelPreference("email", ChannelLevelPreferenceOptions.REQUIRED)
        waitForDebounce()

        assertEquals(listOf("PATCH", "GET"), server.requests.map { it.method })
        server.requests.forEach { assertFalse(it.url, it.query.contains("tenant_id")) }
        assertEquals(1, updates.size)
    }

    @Test
    fun digestUpdateAfterATenantChangeUsesTheLoadedDefaultTenant() = runBlocking<Unit> {
        loadSeed()
        SSInternal.suprSendData.tenantId = "T2"
        server.requests.clear()

        preferences.updateDigestScheduleInCategory("marketing", UpdateCategoryDigestSchedulePayload("daily"))

        val patch = server.patches().single()
        assertFalse(patch.url, patch.query.contains("tenant_id"))
    }

    @Test
    fun updatesKeepTheTenantThePreferencesWereLoadedFor() {
        SSInternal.suprSendData.tenantId = "T1"
        loadSeed()
        SSInternal.suprSendData.tenantId = "T2"

        preferences.updateCategoryPreference("marketing", OPT_OUT)
        waitForDebounce()

        val patch = server.patches().single()
        assertTrue(patch.url, patch.query.contains("tenant_id=T1"))
    }

    @Test
    fun tenantPassedToAnUpdateWins() {
        loadSeed()

        preferences.updateCategoryPreference("marketing", OPT_OUT, Preferences.Args(tenantId = "T3"))
        waitForDebounce()

        val patch = server.patches().single()
        assertTrue(patch.url, patch.query.contains("tenant_id=T3"))
    }

    // endregion
}
