package app.suprsend.user.preference

import app.suprsend.SSInternal
import app.suprsend.model.ErrorType
import app.suprsend.model.ResponseStatus
import app.suprsend.user.preference.FakeNetworkClient.Companion.ok
import app.suprsend.user.preference.FakeNetworkClient.Companion.status
import app.suprsend.user.preference.Fixtures.categoryJson
import app.suprsend.user.preference.Fixtures.seedWith
import app.suprsend.user.preference.PreferenceOptions.OPT_IN
import app.suprsend.user.preference.PreferenceOptions.OPT_OUT
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ports the Swift SDK's PreferencesTests: validation, reset, decoding and payload encoding. */
class PreferencesUnitTest : PreferenceTestBase() {

    @Test
    fun resetClearsCachedDataAndArgs() {
        SSInternal.suprSendData.tenantId = "tenant-a"
        loadSeed()
        assertNotNull(preferences.data)
        assertEquals("tenant-a", preferences.preferenceArgs?.tenantId)

        preferences.reset()

        assertNull(preferences.data)
        assertNull(preferences.preferenceArgs)
        val response = preferences.updateCategoryPreference("marketing", OPT_OUT)
        assertEquals(ResponseStatus.ERROR, response.status)
        assertEquals(ErrorType.VALIDATION_ERROR, response.error?.type)
    }

    @Test
    fun getPreferencesPinsResolvedTenant() = runBlocking<Unit> {
        SSInternal.suprSendData.tenantId = "tenant-a"
        preferences.getPreferences()
        assertEquals("tenant-a", preferences.preferenceArgs?.tenantId)
        assertEquals(true, preferences.preferenceArgs?.showOptOutChannels)

        SSInternal.suprSendData.tenantId = "tenant-b"
        assertEquals("tenant-a", preferences.preferenceArgs?.tenantId)
    }

    @Test
    fun categoryUpdatesRequireFetchedData() = runBlocking<Unit> {
        val digest = preferences.updateDigestScheduleInCategory("marketing", UpdateCategoryDigestSchedulePayload("daily"))
        val properties = preferences.updatePropertiesInCategory(
            "marketing", listOf(UpdateCategoryPropertyPayload("region", PropertyValue.of("us")))
        )
        val toggle = preferences.updateCategoryPreference("marketing", OPT_OUT)

        assertEquals(ErrorType.VALIDATION_ERROR, digest.error?.type)
        assertEquals(ErrorType.VALIDATION_ERROR, properties.error?.type)
        assertEquals("Call getPreferences method before performing action", toggle.error?.message)
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun categoryUpdatesRejectUnknownCategory() = runBlocking<Unit> {
        loadSeed()

        val digest = preferences.updateDigestScheduleInCategory("missing", UpdateCategoryDigestSchedulePayload("daily"))
        val properties = preferences.updatePropertiesInCategory(
            "missing", listOf(UpdateCategoryPropertyPayload("region", PropertyValue.of("us")))
        )

        assertEquals("Category not found", digest.error?.message)
        assertEquals("Category not found", properties.error?.message)
    }

    @Test
    fun emptyCategoryOrChannelIsRejectedBeforeAnyLookup() = runBlocking<Unit> {
        loadSeed()

        assertEquals("Category parameter is missing", preferences.updateCategoryPreference("", OPT_OUT).error?.message)
        assertEquals("Channel parameter is missing", preferences.updateChannelPreferenceInCategory("", OPT_OUT, "marketing").error?.message)
        assertEquals("Category parameter is missing", preferences.updateChannelPreferenceInCategory("email", OPT_OUT, "").error?.message)
        assertEquals("Category parameter is missing", preferences.updateDigestScheduleInCategory("", UpdateCategoryDigestSchedulePayload("daily")).error?.message)
        assertEquals("Category parameter is missing", preferences.updatePropertiesInCategory("", emptyList()).error?.message)
        assertEquals("Channel parameter is missing", preferences.updateOverallChannelPreference("", ChannelLevelPreferenceOptions.ALL).error?.message)
        val fetched = preferences.getCategory("")
        assertEquals("Category parameter is missing", fetched.error?.message)
        assertEquals(ErrorType.VALIDATION_ERROR, fetched.error?.type)
        assertEquals("only the seed fetch was sent", 1, server.requests.size)
    }

    @Test
    fun notEditableAndMissingTargetsAreRejected() {
        val locked = """{"name":"Locked","category":"locked","preference":"opt_in","is_editable":false,"channels":[{"channel":"email","preference":"opt_in","is_editable":false}]}"""
        respond { request -> if (request.isFetch) ok(seedWith(locked)) else null }
        loadSeed()

        assertEquals("Category preference is not editable", preferences.updateCategoryPreference("locked", OPT_OUT).error?.message)
        assertEquals("Channel preference is not editable", preferences.updateChannelPreferenceInCategory("email", OPT_OUT, "locked").error?.message)
        assertEquals("Category's channel not found", preferences.updateChannelPreferenceInCategory("sms", OPT_OUT, "locked").error?.message)
        assertEquals("Channel data not found", preferences.updateOverallChannelPreference("sms", ChannelLevelPreferenceOptions.ALL).error?.message)
    }

    @Test
    fun unchangedPreferenceSendsNothing() {
        loadSeed()

        val response = preferences.updateCategoryPreference("marketing", OPT_IN)

        assertTrue(response.isSuccess())
        waitForDebounce()
        assertTrue(server.patches().isEmpty())
    }

    @Test
    fun categoryUpdatesSendImmediatelyAndEmitErrors() = runBlocking<Unit> {
        loadSeed()
        SSInternal.suprSendData.distinctId = null // unauthenticated: both requests fail before any HTTP

        val digest = preferences.updateDigestScheduleInCategory(
            "marketing", UpdateCategoryDigestSchedulePayload(id = "weekly", weekdays = listOf(WeekDay.MONDAY))
        )
        val properties = preferences.updatePropertiesInCategory(
            "marketing", listOf(UpdateCategoryPropertyPayload("region", PropertyValue.of("us")))
        )

        assertEquals(ResponseStatus.ERROR, digest.status)
        assertEquals(ResponseStatus.ERROR, properties.status)
        deliverEvents()
        assertEquals(2, errors.size)
    }

    @Test
    fun categoryDecodesDigestScheduleAndProperties() {
        val category = UserPreferenceParser.parseCategory(JSONObject(RICH_CATEGORY_JSON))

        val digest = category.digestSchedule!!
        assertEquals("weekly", digest.id)
        assertEquals(DigestFrequency.WEEKLY, digest.frequency)
        assertEquals(listOf(WeekDay.MONDAY, WeekDay.FRIDAY), digest.weekdays?.value)
        assertEquals(listOf(WeekDay.MONDAY), digest.weekdays?.defaultValue)
        assertEquals(EditPolicy.EDITABLE, digest.time?.editPolicy)
        assertEquals(true, digest.isUserSelected)

        val properties = category.properties!!
        assertEquals("region", properties.key)
        assertEquals(PropertyValueType.STRING_CHOICE, properties.valueType)
        assertEquals(PropertyValue.of("us"), properties.value)
        assertEquals(PropertyValue.of("eu"), properties.defaultValue)
        assertEquals(2, properties.choices?.size)
    }

    @Test
    fun categoryToleratesUnexpectedDigestAndPropertyShapes() {
        val category = UserPreferenceParser.parseCategory(
            JSONObject("""{"name":"Marketing","category":"marketing","preference":"opt_in","is_editable":true,"digest_schedule":[],"properties":"n/a"}""")
        )

        assertEquals("marketing", category.category)
        assertNull(category.digestSchedule)
        assertNull(category.properties)
    }

    @Test
    fun unknownPreferenceValuesDecodeAsOptOut() {
        val category = UserPreferenceParser.parseCategory(
            JSONObject(
                """{"name":"Marketing","category":"marketing","preference":"something_new","is_editable":true,""" +
                    """"channels":[{"channel":"email","preference":"also_new","is_editable":true},{"channel":"sms","preference":"OPT_IN","is_editable":true}]}"""
            )
        )

        assertEquals(OPT_OUT, category.preference)
        assertEquals(OPT_OUT, category.channels?.first()?.preference)
        assertEquals(OPT_IN, category.channels?.last()?.preference)
    }

    @Test
    fun categoryResponseKeepsServerError() = runBlocking<Unit> {
        respond { request ->
            if (request.endpoint == "/category/marketing/") status(400, """{"error":{"type":"VALIDATION_ERROR","message":"bad tenant"}}""")
            else null
        }

        val response = preferences.getCategory("marketing")

        assertNull(response.body)
        assertEquals(ErrorType.VALIDATION_ERROR, response.error?.type)
        assertEquals("bad tenant", response.error?.message)
    }

    @Test
    fun malformedCategoryReplyIsNotMerged() = runBlocking<Unit> {
        respond { request -> if (request.method == "PATCH") ok("""{"category":"marketing"}""") else null }
        loadSeed()

        val response = preferences.updatePropertiesInCategory(
            "marketing", listOf(UpdateCategoryPropertyPayload("region", PropertyValue.of("us")))
        )

        assertTrue(response.isSuccess())
        assertNull(response.body)
        assertEquals("Marketing", category("marketing")?.name)
    }

    @Test
    fun mergeKeepsOmittedFields() {
        val local = UserPreferenceParser.parseCategory(JSONObject(RICH_CATEGORY_JSON))
        val reply = UserPreferenceParser.parseCategory(
            JSONObject("""{"name":"Marketing v2","category":"marketing","preference":"opt_out","is_editable":false}""")
        )

        val merged = local.mergedWith(reply)

        assertEquals("Marketing v2", merged.name)
        assertEquals(OPT_OUT, merged.preference)
        assertFalse(merged.isEditable)
        assertEquals("weekly", merged.digestSchedule?.id)
        assertEquals("region", merged.properties?.key)
        assertEquals(emptyList<CategoryChannel>(), merged.channels)
        assertEquals("the original is unchanged", "Marketing", local.name)
    }

    @Test
    fun categoryUpdatePayloadsEncodeServerKeys() {
        val digest = JSONObject(
            UserPreferenceParser.digestScheduleBody(
                UpdateCategoryDigestSchedulePayload(id = "weekly", time = "09:00", weekdays = listOf(WeekDay.MONDAY)), OPT_IN
            )
        )
        val properties = JSONObject(
            UserPreferenceParser.propertiesBody(
                listOf(
                    UpdateCategoryPropertyPayload("count", PropertyValue.of(3.0)),
                    UpdateCategoryPropertyPayload("tags", PropertyValue.of(listOf("a")))
                ),
                OPT_OUT
            )
        )

        val schedule = digest.getJSONObject("digest_schedule")
        assertEquals("weekly", schedule.getString("id"))
        assertEquals("09:00", schedule.getString("time"))
        assertEquals(listOf("mo"), strings(schedule.getJSONArray("weekdays")))
        assertFalse(schedule.has("dtstart"))
        assertEquals("opt_in", digest.getString("preference"))

        val items = properties.getJSONArray("properties")
        assertEquals("count", items.getJSONObject(0).getString("key"))
        assertEquals(3.0, items.getJSONObject(0).getDouble("value"), 0.0)
        assertEquals(listOf("a"), strings(items.getJSONObject(1).getJSONArray("value")))
        assertEquals("opt_out", properties.getString("preference"))
    }

    private companion object {
        const val RICH_CATEGORY_JSON = """
            {
              "name": "Marketing",
              "category": "marketing",
              "preference": "opt_in",
              "is_editable": true,
              "channels": [],
              "digest_schedule": {
                "id": "weekly",
                "label": "Weekly",
                "frequency": "weekly",
                "interval": 1,
                "weekdays": {"edit_policy": "editable", "default_value": ["mo"], "value": ["mo", "fr"]},
                "time": {"edit_policy": "editable", "default_value": "09:00", "value": "10:30"},
                "is_default": false,
                "is_user_selected": true
              },
              "properties": {
                "key": "region",
                "value": "us",
                "label": "Region",
                "edit_policy": "editable",
                "is_optional": false,
                "is_overridden": true,
                "value_type": "string_choice",
                "default_value": "eu",
                "choices": [{"label": "US", "value": "us"}, {"label": "EU", "value": "eu"}]
              }
            }
        """
    }
}
