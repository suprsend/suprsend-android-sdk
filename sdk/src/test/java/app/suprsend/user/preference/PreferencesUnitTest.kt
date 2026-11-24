package app.suprsend.user.preference

import app.suprsend.SSInternal
import app.suprsend.model.ErrorType
import app.suprsend.model.ResponseStatus
import app.suprsend.testing.FakeNetworkClient.Companion.ok
import app.suprsend.testing.FakeNetworkClient.Companion.status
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

        val digest = category.digestScheduleOptions!!.single()
        assertEquals("weekly", digest.id)
        assertEquals(DigestFrequency.WEEKLY, digest.frequency)
        assertEquals(1, digest.interval)
        assertEquals(listOf(WeekDay.MONDAY, WeekDay.FRIDAY), digest.weekdays?.value)
        assertEquals(listOf(WeekDay.MONDAY), digest.weekdays?.defaultValue)
        assertEquals(EditPolicy.EDITABLE, digest.time?.editPolicy)
        assertEquals(true, digest.isUserSelected)

        val properties = category.properties!!
        assertEquals(2, properties.size)
        val region = properties[0]
        assertEquals("region", region.key)
        assertEquals(PropertyValueType.STRING_CHOICE, region.valueType)
        assertEquals(PropertyValue.of("us"), region.value)
        assertEquals(PropertyValue.of("eu"), region.defaultValue)
        assertEquals(2, region.choices?.size)
        val threshold = properties[1]
        assertEquals("threshold", threshold.key)
        assertEquals(PropertyValueType.STRING, threshold.valueType)
        assertNull(threshold.value)
        assertEquals(PropertyValue.of("100"), threshold.defaultValue)
    }

    @Test
    fun returnScheduleOptions() {
        val options = UserPreferenceParser.parseCategory(JSONObject(categoryWithOptions("return", returnOptions()))).digestScheduleOptions!!

        assertEquals(listOf("immediately", "minutely", "daily"), options.map { it.id })
        val (immediately, minutely, daily) = options
        assertEquals(DigestFrequency.INSTANTLY, immediately.frequency)
        assertNull("instantly has no interval", immediately.interval)
        assertTrue(immediately.isDefault)
        assertTrue(immediately.isUserSelected)
        assertEquals(1, minutely.interval)
        assertFalse(minutely.isUserSelected)
        assertEquals(EditPolicy.LOCKED, daily.time?.editPolicy)
        assertEquals("08:07", daily.time?.defaultValue)
        assertNull("an unset value (\"\") is null", daily.time?.value)
    }

    @Test
    fun scheduleOptionsIgnoreDigestScheduleKey() {
        val options = UserPreferenceParser.parseCategory(JSONObject(AAAAAAAAA_CATEGORY_JSON)).digestScheduleOptions!!

        assertEquals(2, options.size)
        val (daily, weekdays) = options
        assertEquals(DigestFrequency.DAILY, daily.frequency)
        assertEquals(EditPolicy.EDITABLE, daily.time?.editPolicy)
        assertEquals("01:00", daily.time?.defaultValue)
        assertNull(daily.time?.value)
        assertTrue(daily.isDefault)
        assertFalse(daily.isUserSelected)
        assertEquals(DigestFrequency.WEEKLY_MONDAY_TO_FRIDAY, weekdays.frequency)
        assertEquals(EditPolicy.LOCKED, weekdays.weekdays?.editPolicy)
        assertEquals(
            listOf(WeekDay.MONDAY, WeekDay.TUESDAY, WeekDay.WEDNESDAY, WeekDay.THURSDAY, WeekDay.FRIDAY),
            weekdays.weekdays?.defaultValue
        )
        assertNull(weekdays.weekdays?.value)
    }

    @Test
    fun scheduleOptionsShapes() {
        fun parse(options: String) = UserPreferenceParser.parseCategory(JSONObject(categoryWithOptions("return", options))).digestScheduleOptions

        assertNull(parse("null"))
        assertNull(parse("{}"))
        assertEquals(emptyList<CategoryDigestSchedule>(), parse("""{"options": []}"""))
        val bad = """{"id": "fortnightly", "label": "Fortnightly", "frequency": "fortnightly", "is_default": false, "is_user_selected": false}"""
        val good = """{"id": "immediately", "label": "immediately", "frequency": "instantly", "is_default": true, "is_user_selected": true}"""
        assertEquals("a malformed option is skipped", listOf("immediately"), parse("""{"options": [$bad, $good]}""")?.map { it.id })
    }

    @Test
    fun digestUpdateReplyReplacesOptions() = runBlocking<Unit> {
        respond { request ->
            when {
                request.isFetch -> ok(seedWith(categoryWithOptions("marketing", returnOptions(selected = "immediately"))))
                request.method == "PATCH" -> ok(categoryWithOptions("marketing", returnOptions(selected = "minutely")))
                else -> null
            }
        }
        loadSeed()
        assertEquals("immediately", selectedSchedule(category("marketing")))

        val response = preferences.updateDigestScheduleInCategory("marketing", UpdateCategoryDigestSchedulePayload("minutely"))

        assertTrue(response.isSuccess())
        assertEquals("minutely", selectedSchedule(response.body))
        assertEquals("minutely", selectedSchedule(category("marketing")))
    }

    private fun selectedSchedule(category: Category?) = category?.digestScheduleOptions?.single { it.isUserSelected }?.id

    @Test
    fun categoryPropertiesShapes() {
        fun parse(properties: String) = UserPreferenceParser.parseCategory(
            JSONObject("""{"name":"Return","category":"return","preference":"opt_in","is_editable":true,"properties":$properties}""")
        ).properties

        assertNull(parse("null"))
        assertEquals(emptyList<CategoryProperties>(), parse("[]"))
        val bad = THRESHOLD_JSON.replace("\"string\"", "\"something_new\"")
        assertEquals(listOf("threshold"), parse("[$bad, $THRESHOLD_JSON]")?.map { it.key })
        assertEquals("a malformed item is skipped, not the whole list", 1, parse("[$bad, $THRESHOLD_JSON]")?.size)
    }

    @Test
    fun propertiesUpdateReplyIsMerged() = runBlocking<Unit> {
        val saved = THRESHOLD_JSON.replace("\"value\": null", "\"value\": \"200\"")
        respond { request ->
            if (request.method == "PATCH") {
                ok("""{"name":"Marketing","category":"marketing","preference":"opt_in","is_editable":true,"properties":[$saved]}""")
            } else null
        }
        loadSeed()

        val response = preferences.updatePropertiesInCategory(
            "marketing", listOf(UpdateCategoryPropertyPayload("threshold", PropertyValue.of("200")))
        )

        assertTrue(response.isSuccess())
        assertEquals(PropertyValue.of("200"), response.body?.properties?.single()?.value)
        assertEquals(PropertyValue.of("200"), category("marketing")?.properties?.single()?.value)
    }

    @Test
    fun categoryToleratesUnexpectedDigestAndPropertyShapes() {
        val category = UserPreferenceParser.parseCategory(
            JSONObject("""{"name":"Marketing","category":"marketing","preference":"opt_in","is_editable":true,"digest_schedule_options":[],"properties":"n/a"}""")
        )

        assertEquals("marketing", category.category)
        assertNull(category.digestScheduleOptions)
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
        assertEquals("weekly", merged.digestScheduleOptions?.single()?.id)
        assertEquals(listOf("region", "threshold"), merged.properties?.map { it.key })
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
        /** The staging `return` category's property. */
        const val THRESHOLD_JSON = """
            {"key": "threshold", "label": "Threshold", "value_type": "string", "default_value": "100", "is_optional": false,
             "edit_policy": "editable", "is_overridden": false, "value": null}
        """

        const val RICH_CATEGORY_JSON = """
            {
              "name": "Marketing",
              "category": "marketing",
              "preference": "opt_in",
              "is_editable": true,
              "channels": [],
              "digest_schedule_options": {
                "options": [
                  {
                    "id": "weekly",
                    "label": "Weekly",
                    "frequency": "weekly",
                    "interval": 1,
                    "weekdays": {"edit_policy": "editable", "default_value": ["mo"], "value": ["mo", "fr"]},
                    "time": {"edit_policy": "editable", "default_value": "09:00", "value": "10:30"},
                    "is_default": false,
                    "is_user_selected": true
                  }
                ]
              },
              "properties": [
                {
                  "key": "region",
                  "value": "us",
                  "label": "Region",
                  "edit_policy": "editable",
                  "is_optional": false,
                  "is_overridden": true,
                  "value_type": "string_choice",
                  "default_value": "eu",
                  "choices": [{"label": "US", "value": "us"}, {"label": "EU", "value": "eu"}]
                },
                $THRESHOLD_JSON
              ]
            }
        """

        /** Staging's `aaaaaaaaa` category: the plain `digest_schedule` key is ignored; options are read. */
        const val AAAAAAAAA_CATEGORY_JSON = """
            {
              "name": "aaaaaaaaa", "category": "aaaaaaaaa", "preference": "opt_in", "is_editable": true,
              "digest_schedule": {"id": "every-day-time-set-by-recipient-default-1-00-am",
                "label": "Every day · time set by recipient (default: 1:00 AM)", "frequency": "daily", "interval": 1,
                "time": "01:00", "is_default": true, "is_user_selected": false},
              "digest_schedule_options": {"options": [
                {"id": "every-day-time-set-by-recipient-default-1-00-am",
                 "label": "Every day · time set by recipient (default: 1:00 AM)", "frequency": "daily", "interval": 1,
                 "time": {"edit_policy": "editable", "default_value": "01:00", "value": ""}, "is_default": true,
                 "is_user_selected": false},
                {"id": "every-minute", "label": "Every minute", "frequency": "weekly_mo2fr", "interval": 1,
                 "time": {"edit_policy": "locked", "default_value": "00:00", "value": ""},
                 "weekdays": {"edit_policy": "locked", "default_value": ["mo", "tu", "we", "th", "fr"], "value": null},
                 "is_default": false, "is_user_selected": false}
              ]}
            }
        """

        fun categoryWithOptions(slug: String, options: String) =
            """{"name":"Return","category":"$slug","preference":"opt_in","is_editable":true,"channels":[],"digest_schedule_options":$options}"""

        /** Staging's `return` options, with [selected] as the user's choice. */
        fun returnOptions(selected: String = "immediately") = """
            {"options": [
              {"id": "immediately", "label": "immediately", "frequency": "instantly", "is_default": true,
               "is_user_selected": ${selected == "immediately"}},
              {"id": "minutely", "label": "Minutely", "frequency": "minutely", "interval": 1, "is_default": false,
               "is_user_selected": ${selected == "minutely"}},
              {"id": "daily", "label": "Daily", "frequency": "daily", "interval": 1,
               "time": {"edit_policy": "locked", "default_value": "08:07", "value": ""}, "is_default": false,
               "is_user_selected": ${selected == "daily"}}
            ]}
        """
    }
}
