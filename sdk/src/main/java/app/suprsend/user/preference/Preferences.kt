package app.suprsend.user.preference

import android.content.Context
import androidx.annotation.WorkerThread
import app.suprsend.Emitter
import app.suprsend.SSInternal
import app.suprsend.base.KeyedDebouncer
import app.suprsend.base.SSConstants
import app.suprsend.log.Logger
import app.suprsend.model.ErrorType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.isActive

/**
 * Reads and updates the user's notification preferences. Ported from the Swift SDK's `Preferences`.
 *
 * - `get…` methods and the digest/properties updates are blocking network calls: use a background thread.
 * - `updateCategoryPreference`, `updateChannelPreferenceInCategory` and `updateOverallChannelPreference`
 *   can be called from any thread, including main. They change [data] right away, return it, and send the
 *   request 1s later (rapid changes to the same category/channel are combined into one request). The
 *   result arrives through [Emitter] events: `PREFERENCES_UPDATED` or `PREFERENCES_ERROR`.
 *
 * Android-specific safety, beyond the Swift port:
 * - Data is immutable and replaced on every change, so UI diffing sees changes and threads never see half-updated data.
 * - Every queued or in-flight request remembers which login it belongs to; after [reset] (logout) it is dropped
 *   instead of being applied to the next user.
 */
class Preferences internal constructor(private val emitter: Emitter) {

    /**
     * Arguments for getting/updating preferences. All fields are optional. A null [showOptOutChannels] means
     * "not specified": the SDK falls back to the value from the latest [getPreferences] call, or `true`.
     */
    data class Args @JvmOverloads constructor(
        val tenantId: String? = null,
        val showOptOutChannels: Boolean? = null,
        val tags: PreferenceTags? = null,
        val locale: String? = null
    )

    /** Arguments for [getCategories]. */
    data class CategoryArgs @JvmOverloads constructor(
        val tenantId: String? = null,
        val showOptOutChannels: Boolean? = null,
        val tags: PreferenceTags? = null,
        val locale: String? = null,
        val limit: Int? = null,
        val offset: Int? = null
    )

    private val lock = Any()

    @Volatile
    private var current: PreferenceData? = null

    @Volatile
    internal var preferenceArgs: Args? = null
        private set

    /** "Login number": [reset] bumps it, so work started for a previous user is recognised and dropped. */
    @Volatile
    private var session = 0

    /** The latest preference data, or null before [getPreferences] succeeds. Immutable snapshot. */
    val data: PreferenceData?
        get() = current

    private val categoryDebouncer = KeyedDebouncer<PendingCategoryUpdate>(DEBOUNCE_MILLIS) { sendQueuedCategoryUpdate(it) }
    private val channelDebouncer = KeyedDebouncer<PendingChannelUpdate>(DEBOUNCE_MILLIS) { sendQueuedChannelUpdate(it) }

    /** Clears cached data and arguments, and cancels every queued update. Called by `SuprSend.reset()`. */
    fun reset() {
        synchronized(lock) {
            session++
            categoryDebouncer.cancelAll()
            channelDebouncer.cancelAll()
            current = null
            preferenceArgs = null
        }
    }

    // region reads

    /** Gets the user's whole preference data and stores it as [data]. */
    @WorkerThread
    @JvmOverloads
    fun getPreferences(args: Args? = null): PreferenceAPIResponse {
        val stored = Args(
            tenantId = args?.tenantId ?: configTenantId(),
            showOptOutChannels = args?.showOptOutChannels ?: true,
            tags = args?.tags,
            locale = args?.locale
        )
        val user = synchronized(lock) {
            preferenceArgs = stored
            captureSession()
        }
        return fetchPreferences(user, stored)
    }

    /** Gets a page of categories. */
    @WorkerThread
    @JvmOverloads
    fun getCategories(args: CategoryArgs? = null): CategoriesAPIResponse {
        val query = listOf(
            "tenant_id" to (args?.tenantId ?: configTenantId()),
            "show_opt_out_channels" to (args?.showOptOutChannels ?: true).toString(),
            "tags" to UserPreferenceParser.encodeTags(args?.tags),
            "locale" to args?.locale,
            "limit" to args?.limit?.toString(),
            "offset" to args?.offset?.toString()
        )
        return UserPreferenceRemote.call(SSInternal.suprSendData.distinctId, "category", query).toCategoriesResponse()
    }

    /** Gets one category. */
    @WorkerThread
    @JvmOverloads
    fun getCategory(category: String, args: Args? = null): CategoryAPIResponse {
        if (category.isEmpty()) return CategoryAPIResponse.error(missingParameter("Category"))
        val query = listOf(
            "tenant_id" to (args?.tenantId ?: configTenantId()),
            "show_opt_out_channels" to (args?.showOptOutChannels ?: true).toString(),
            "locale" to args?.locale
        )
        return UserPreferenceRemote
            .call(SSInternal.suprSendData.distinctId, UserPreferenceRemote.categoryPath(category), query)
            .toCategoryResponse()
    }

    /** Gets overall channel preferences. Only `tenantId` from [args] is used. */
    @WorkerThread
    @JvmOverloads
    fun getOverallChannelPreferences(args: Args? = null): PreferenceAPIResponse {
        val query = listOf("tenant_id" to (args?.tenantId ?: configTenantId()))
        return UserPreferenceRemote
            .call(SSInternal.suprSendData.distinctId, "channel_preference", query)
            .toPreferenceResponse()
    }

    // endregion

    // region optimistic, debounced updates (any thread)

    /** Opts the user in/out of a category. Returns the updated [data] immediately; the request is sent 1s later. */
    @JvmOverloads
    fun updateCategoryPreference(
        category: String,
        preference: PreferenceOptions,
        args: Args? = null
    ): PreferenceAPIResponse {
        if (category.isEmpty()) return PreferenceAPIResponse.error(missingParameter("Category"))
        synchronized(lock) {
            val lookup = lookupCategoryLocked(category)
            val data = lookup.data
            val found = lookup.category
            if (data == null || found == null) return PreferenceAPIResponse.error(lookup.error)
            if (!found.isEditable) return PreferenceAPIResponse.error(validationError("Category preference is not editable"))
            if (found.preference == preference) return PreferenceAPIResponse.success(body = data)

            val updated = found.copy(preference = preference)
            val newData = data.replaceCategory(category) { updated }
            current = newData

            val showOptOutChannels = resolveShowOptOutChannels(args)
            // With opt-out channels shown, opting in sends no channel list and the backend decides.
            val optOutChannels = if (showOptOutChannels && preference == PreferenceOptions.OPT_IN) null else updated.optOutChannels()
            categoryDebouncer.send(
                category,
                PendingCategoryUpdate(
                    user = captureSession(),
                    category = category,
                    body = UserPreferenceParser.categoryPreferenceBody(updated.preference, optOutChannels),
                    args = resolvedArgs(args, showOptOutChannels)
                )
            )
            return PreferenceAPIResponse.success(body = newData)
        }
    }

    /**
     * Opts the user in/out of one channel inside a category. Opting a channel in also opts its category in.
     * Returns the updated [data] immediately; the request is sent 1s later.
     */
    @JvmOverloads
    fun updateChannelPreferenceInCategory(
        channel: String,
        preference: PreferenceOptions,
        category: String,
        args: Args? = null
    ): PreferenceAPIResponse {
        if (channel.isEmpty()) return PreferenceAPIResponse.error(missingParameter("Channel"))
        if (category.isEmpty()) return PreferenceAPIResponse.error(missingParameter("Category"))
        synchronized(lock) {
            val lookup = lookupCategoryLocked(category)
            val data = lookup.data
            val found = lookup.category
            if (data == null || found == null) return PreferenceAPIResponse.error(lookup.error)
            val channels = found.channels
            val channelData = channels?.firstOrNull { it.channel == channel }
            if (channels == null || channelData == null) return PreferenceAPIResponse.error(validationError("Category's channel not found"))
            if (!channelData.isEditable) return PreferenceAPIResponse.error(validationError("Channel preference is not editable"))
            if (channelData.preference == preference) return PreferenceAPIResponse.success(body = data)

            val updated = found.copy(
                channels = channels.map { if (it.channel == channel) it.copy(preference = preference) else it },
                preference = if (preference == PreferenceOptions.OPT_IN) PreferenceOptions.OPT_IN else found.preference
            )
            val newData = data.replaceCategory(category) { updated }
            current = newData

            val showOptOutChannels = resolveShowOptOutChannels(args)
            // Swift also forces the category to opt-in here when opting a channel in; `updated` already did that.
            categoryDebouncer.send(
                category,
                PendingCategoryUpdate(
                    user = captureSession(),
                    category = category,
                    body = UserPreferenceParser.categoryPreferenceBody(updated.preference, updated.optOutChannels()),
                    args = resolvedArgs(args, showOptOutChannels)
                )
            )
            return PreferenceAPIResponse.success(body = newData)
        }
    }

    /** Updates an overall channel preference. Returns the updated [data] immediately; the request is sent 1s later. */
    @JvmOverloads
    fun updateOverallChannelPreference(
        channel: String,
        preference: ChannelLevelPreferenceOptions,
        args: Args? = null
    ): PreferenceAPIResponse {
        if (channel.isEmpty()) return PreferenceAPIResponse.error(missingParameter("Channel"))
        synchronized(lock) {
            val data = current ?: return PreferenceAPIResponse.error(validationError(CALL_GET_PREFERENCES))
            val channelPreferences = data.channelPreferences
                ?: return PreferenceAPIResponse.error(validationError("Channel preferences doesn't exist"))
            val found = channelPreferences.firstOrNull { it.channel == channel }
                ?: return PreferenceAPIResponse.error(validationError("Channel data not found"))
            val restricted = preference == ChannelLevelPreferenceOptions.REQUIRED
            if (found.isRestricted == restricted) return PreferenceAPIResponse.success(body = data)

            val newData = data.copy(
                channelPreferences = channelPreferences.map { if (it.channel == channel) it.copy(isRestricted = restricted) else it }
            )
            current = newData
            channelDebouncer.send(
                channel,
                PendingChannelUpdate(
                    user = captureSession(),
                    body = UserPreferenceParser.channelPreferenceBody(channel, restricted),
                    args = args
                )
            )
            return PreferenceAPIResponse.success(body = newData)
        }
    }

    // endregion

    // region immediate updates (background thread)

    /**
     * Updates a category's digest schedule. Sent immediately, not debounced. On success the response body is the
     * server's updated category, which is also merged into [data], and `PREFERENCES_UPDATED` fires.
     */
    @WorkerThread
    @JvmOverloads
    fun updateDigestScheduleInCategory(
        category: String,
        digestSchedule: UpdateCategoryDigestSchedulePayload,
        args: Args? = null
    ): CategoryAPIResponse {
        if (category.isEmpty()) return CategoryAPIResponse.error(missingParameter("Category"))
        val (lookup, user) = synchronized(lock) { lookupCategoryLocked(category) to captureSession() }
        val found = lookup.category ?: return CategoryAPIResponse.error(lookup.error)
        return sendCategoryUpdateNow(user, category, UserPreferenceParser.digestScheduleBody(digestSchedule, found.preference), args)
    }

    /**
     * Updates a category's properties. Sent immediately, not debounced. On success the response body is the
     * server's updated category, which is also merged into [data], and `PREFERENCES_UPDATED` fires.
     */
    @WorkerThread
    @JvmOverloads
    fun updatePropertiesInCategory(
        category: String,
        properties: List<UpdateCategoryPropertyPayload>,
        args: Args? = null
    ): CategoryAPIResponse {
        if (category.isEmpty()) return CategoryAPIResponse.error(missingParameter("Category"))
        val (lookup, user) = synchronized(lock) { lookupCategoryLocked(category) to captureSession() }
        val found = lookup.category ?: return CategoryAPIResponse.error(lookup.error)
        return sendCategoryUpdateNow(user, category, UserPreferenceParser.propertiesBody(properties, found.preference), args)
    }

    // endregion

    // region sending

    /** Who the user was when an action started; see [session]. */
    private class UserSession(val session: Int, val distinctId: String?)

    private class PendingCategoryUpdate(val user: UserSession, val category: String, val body: String, val args: Args)

    private class PendingChannelUpdate(val user: UserSession, val body: String, val args: Args?)

    private fun captureSession() = UserSession(session, SSInternal.suprSendData.distinctId)

    private fun isCurrent(user: UserSession) = user.session == session

    private fun fetchPreferences(user: UserSession, args: Args): PreferenceAPIResponse {
        val query = listOf(
            "tenant_id" to args.tenantId,
            "show_opt_out_channels" to (args.showOptOutChannels ?: true).toString(),
            "tags" to UserPreferenceParser.encodeTags(args.tags),
            "locale" to args.locale
        )
        val response = UserPreferenceRemote.call(user.distinctId, null, query).toPreferenceResponse()
        val body = response.body
        if (response.error == null && body == null) {
            return PreferenceAPIResponse.error(ResponseError(ErrorType.UNKNOWN_ERROR, "Empty preference response"), response.statusCode)
        }
        if (response.error == null) {
            synchronized(lock) { if (isCurrent(user)) current = body }
        }
        return response
    }

    private fun CoroutineScope.sendQueuedCategoryUpdate(pending: PendingCategoryUpdate) {
        if (!isCurrent(pending.user)) {
            Logger.i(SSConstants.TAG_SUPRSEND, "Dropped update for category ${pending.category}: user changed")
            return
        }
        val response = patchCategory(pending.user, pending.category, pending.body, pending.args)
        if (!isActive) return
        applyCategoryReply(pending.user, pending.category, pending.args, response)
    }

    private fun CoroutineScope.sendQueuedChannelUpdate(pending: PendingChannelUpdate) {
        if (!isCurrent(pending.user)) {
            Logger.i(SSConstants.TAG_SUPRSEND, "Dropped overall channel update: user changed")
            return
        }
        val query = listOf("tenant_id" to (pending.args?.tenantId ?: preferenceArgs?.tenantId ?: configTenantId()))
        val response = UserPreferenceRemote
            .call(pending.user.distinctId, "channel_preference", query, "PATCH", pending.body)
            .toPreferenceResponse()
        if (!isActive) return
        if (response.error != null) {
            if (isCurrent(pending.user)) emitter.emit(Emitter.Event.PREFERENCES_ERROR, response)
            return
        }
        // Like the web SDK: refetch, then emit the local store.
        fetchPreferences(pending.user, preferenceArgs ?: Args(tenantId = configTenantId(), showOptOutChannels = true))
        if (!isActive || !isCurrent(pending.user)) return
        emitter.emit(Emitter.Event.PREFERENCES_UPDATED, PreferenceAPIResponse.success(200, current))
    }

    private fun sendCategoryUpdateNow(user: UserSession, category: String, body: String, args: Args?): CategoryAPIResponse {
        val resolved = resolvedArgs(args, resolveShowOptOutChannels(args))
        return applyCategoryReply(user, category, resolved, patchCategory(user, category, body, resolved))
    }

    private fun patchCategory(user: UserSession, category: String, body: String, args: Args): CategoryAPIResponse {
        val query = listOf(
            "tenant_id" to (args.tenantId ?: preferenceArgs?.tenantId ?: configTenantId()),
            "show_opt_out_channels" to resolveShowOptOutChannels(args).toString(),
            "tags" to UserPreferenceParser.encodeTags(args.tags ?: preferenceArgs?.tags),
            "locale" to (args.locale ?: preferenceArgs?.locale)
        )
        return UserPreferenceRemote
            .call(user.distinctId, UserPreferenceRemote.categoryPath(category), query, "PATCH", body)
            .toCategoryResponse()
    }

    /** Emits the outcome and, on success, merges the server's category into [data] (no refetch, like the web SDK). */
    private fun applyCategoryReply(user: UserSession, category: String, args: Args, response: CategoryAPIResponse): CategoryAPIResponse {
        val error = response.error
        if (error != null) {
            if (isCurrent(user)) emitter.emit(Emitter.Event.PREFERENCES_ERROR, PreferenceAPIResponse.error(error, response.statusCode))
            return response
        }
        val snapshot = synchronized(lock) {
            if (!isCurrent(user)) return response
            val reply = response.body
            val data = current
            // Merging keeps pending edits on other categories; skip it if the reply is for another tenant.
            if (reply != null && data != null && args.tenantId == preferenceArgs?.tenantId && data.findCategory(category) != null) {
                current = data.replaceCategory(category) { it.mergedWith(reply) }
            }
            current
        }
        emitter.emit(Emitter.Event.PREFERENCES_UPDATED, PreferenceAPIResponse.success(response.statusCode, snapshot))
        return response
    }

    // endregion

    // region helpers

    private class CategoryLookup(val data: PreferenceData?, val category: Category?, val error: ResponseError?)

    /** Caller must hold [lock]. */
    private fun lookupCategoryLocked(category: String): CategoryLookup {
        val data = current ?: return CategoryLookup(null, null, validationError(CALL_GET_PREFERENCES))
        if (data.sections == null) return CategoryLookup(data, null, validationError("Sections doesn't exist"))
        val found = data.findCategory(category) ?: return CategoryLookup(data, null, validationError("Category not found"))
        return CategoryLookup(data, found, null)
    }

    private fun configTenantId(): String? = SSInternal.suprSendData.tenantId

    private fun resolveShowOptOutChannels(args: Args?): Boolean =
        args?.showOptOutChannels ?: preferenceArgs?.showOptOutChannels ?: true

    private fun resolvedArgs(args: Args?, showOptOutChannels: Boolean) = Args(
        tenantId = args?.tenantId ?: preferenceArgs?.tenantId ?: configTenantId(),
        showOptOutChannels = showOptOutChannels,
        tags = args?.tags ?: preferenceArgs?.tags,
        locale = args?.locale ?: preferenceArgs?.locale
    )

    private fun Category.optOutChannels(): List<String> =
        channels.orEmpty().filter { it.preference == PreferenceOptions.OPT_OUT }.map { it.channel }

    private fun RemoteResult.toPreferenceResponse(): PreferenceAPIResponse {
        error?.let { return PreferenceAPIResponse.error(it, statusCode) }
        val jo = json ?: return PreferenceAPIResponse.success(statusCode, null)
        return try {
            PreferenceAPIResponse.success(statusCode, UserPreferenceParser.parsePreferenceData(jo))
        } catch (e: Exception) {
            PreferenceAPIResponse.error(ResponseError(ErrorType.UNKNOWN_ERROR, "Invalid preference data"), statusCode)
        }
    }

    private fun RemoteResult.toCategoryResponse(): CategoryAPIResponse {
        error?.let { return CategoryAPIResponse.error(it, statusCode) }
        // Like Swift's `try? Category(from:)`: an unexpected shape gives a null body (no merge), not an error.
        return CategoryAPIResponse.success(statusCode, json?.let { UserPreferenceParser.parseCategoryReply(it) })
    }

    private fun RemoteResult.toCategoriesResponse(): CategoriesAPIResponse {
        error?.let { return CategoriesAPIResponse.error(it, statusCode) }
        val body = json?.let { jo ->
            try {
                UserPreferenceParser.parseCategoriesData(jo)
            } catch (e: Exception) {
                null
            }
        }
        return CategoriesAPIResponse.success(statusCode, body)
    }

    // endregion

    internal companion object {
        const val DEBOUNCE_MILLIS = 1000L
        private const val CALL_GET_PREFERENCES = "Call getPreferences method before performing action"

        /** SDK 2.x cached preferences in SharedPreferences; this version keeps them in memory only, so remove that copy. */
        fun clearLegacyStore(context: Context) {
            try {
                context.getSharedPreferences(SSConstants.SP_USER_PREFERENCES, Context.MODE_PRIVATE)
                    .edit()
                    .remove(SSConstants.SP_USER_PREFERENCES)
                    .apply()
            } catch (e: Exception) {
                Logger.e(SSConstants.TAG_SUPRSEND, "Failed to clear legacy preference cache", e)
            }
        }
    }
}
