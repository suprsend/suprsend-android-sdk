package app.suprsend.user.preference

import android.content.Context
import app.suprsend.Emitter
import app.suprsend.SSInternal
import app.suprsend.base.Cancellable
import app.suprsend.base.KeyedDebouncer
import app.suprsend.base.MainThreadDispatcher
import app.suprsend.base.ResponseCallback
import app.suprsend.base.SSConstants
import app.suprsend.base.sdkCoroutineScope
import app.suprsend.log.Logger
import app.suprsend.model.ErrorType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Reads and updates the user's notification preferences.
 *
 * - `get…` and digest/properties updates: `suspend` (any thread), or a callback form that runs on the main thread and returns a [Cancellable].
 * - `update…Preference`: changes [data] at once and sends the request 1s later; the result arrives via [Emitter].
 * - [reset] drops any pending work of the previous user.
 */
class Preferences internal constructor(private val emitter: Emitter) {

    /** Arguments for getting/updating preferences. A null [showOptOutChannels] reuses the last [getPreferences] value, or `true`. */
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

    // Bumped by reset(), so work started for a previous user is dropped.
    @Volatile
    private var session = 0

    /** The latest preference data, or null before [getPreferences] succeeds. */
    val data: PreferenceData?
        get() = current

    private val categoryDebouncer = KeyedDebouncer<PendingCategoryUpdate>(DEBOUNCE_MILLIS) { sendQueuedCategoryUpdate(it) }
    private val channelDebouncer = KeyedDebouncer<PendingChannelUpdate>(DEBOUNCE_MILLIS) { sendQueuedChannelUpdate(it) }

    /** Clears cached data and cancels queued updates. Called by `SuprSend.reset()`. */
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

    /** Gets all preferences and stores them as [data]. */
    @JvmSynthetic
    suspend fun getPreferences(args: Args? = null): PreferenceAPIResponse {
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
        return withContext(Dispatchers.IO) { fetchPreferences(user, stored) }
    }

    /** Callback form of [getPreferences]; runs on the main thread. */
    @JvmOverloads
    fun getPreferences(args: Args? = null, callback: ResponseCallback<PreferenceAPIResponse>): Cancellable =
        launchWithCallback(callback, { PreferenceAPIResponse.failure(it) }) { getPreferences(args) }

    /** Gets a page of categories. */
    @JvmSynthetic
    suspend fun getCategories(args: CategoryArgs? = null): CategoriesAPIResponse {
        val query = listOf(
            "tenant_id" to (args?.tenantId ?: configTenantId()),
            "show_opt_out_channels" to (args?.showOptOutChannels ?: true).toString(),
            "tags" to UserPreferenceParser.encodeTags(args?.tags),
            "locale" to args?.locale,
            "limit" to args?.limit?.toString(),
            "offset" to args?.offset?.toString()
        )
        val distinctId = SSInternal.suprSendData.distinctId
        return withContext(Dispatchers.IO) {
            UserPreferenceRemote.call(distinctId, "category", query).toCategoriesResponse()
        }
    }

    /** Callback form of [getCategories]; runs on the main thread. */
    @JvmOverloads
    fun getCategories(args: CategoryArgs? = null, callback: ResponseCallback<CategoriesAPIResponse>): Cancellable =
        launchWithCallback(callback, { CategoriesAPIResponse.failure(it) }) { getCategories(args) }

    /** Gets one category. */
    @JvmSynthetic
    suspend fun getCategory(category: String, args: Args? = null): CategoryAPIResponse {
        if (category.isEmpty()) return CategoryAPIResponse.error(missingParameter("Category"))
        val query = listOf(
            "tenant_id" to (args?.tenantId ?: configTenantId()),
            "show_opt_out_channels" to (args?.showOptOutChannels ?: true).toString(),
            "locale" to args?.locale
        )
        val distinctId = SSInternal.suprSendData.distinctId
        return withContext(Dispatchers.IO) {
            UserPreferenceRemote.call(distinctId, UserPreferenceRemote.categoryPath(category), query).toCategoryResponse()
        }
    }

    /** Callback form of [getCategory]; runs on the main thread. */
    @JvmOverloads
    fun getCategory(category: String, args: Args? = null, callback: ResponseCallback<CategoryAPIResponse>): Cancellable =
        launchWithCallback(callback, { CategoryAPIResponse.failure(it) }) { getCategory(category, args) }

    /** Gets overall channel preferences. Only `tenantId` from [args] is used. */
    @JvmSynthetic
    suspend fun getOverallChannelPreferences(args: Args? = null): PreferenceAPIResponse {
        val query = listOf("tenant_id" to (args?.tenantId ?: configTenantId()))
        val distinctId = SSInternal.suprSendData.distinctId
        return withContext(Dispatchers.IO) {
            UserPreferenceRemote.call(distinctId, "channel_preference", query).toPreferenceResponse()
        }
    }

    /** Callback form of [getOverallChannelPreferences]; runs on the main thread. */
    @JvmOverloads
    fun getOverallChannelPreferences(args: Args? = null, callback: ResponseCallback<PreferenceAPIResponse>): Cancellable =
        launchWithCallback(callback, { PreferenceAPIResponse.failure(it) }) { getOverallChannelPreferences(args) }

    // endregion

    // region optimistic, debounced updates (any thread)

    /** Opts the user in/out of a category. Returns the updated [data]; the request is sent 1s later. */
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
            // With opt-out channels shown, opting in sends no channel list so the backend decides.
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

    /** Opts the user in/out of a channel in a category (opting in also opts the category in). Returns the updated [data]. */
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

    /** Updates an overall channel preference. Returns the updated [data]; the request is sent 1s later. */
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

    // region immediate updates

    /** Updates a category's digest schedule. Sent immediately; on success the result is merged into [data]. */
    @JvmSynthetic
    suspend fun updateDigestScheduleInCategory(
        category: String,
        digestSchedule: UpdateCategoryDigestSchedulePayload,
        args: Args? = null
    ): CategoryAPIResponse {
        if (category.isEmpty()) return CategoryAPIResponse.error(missingParameter("Category"))
        val (lookup, user) = synchronized(lock) { lookupCategoryLocked(category) to captureSession() }
        val found = lookup.category ?: return CategoryAPIResponse.error(lookup.error)
        val body = UserPreferenceParser.digestScheduleBody(digestSchedule, found.preference)
        return withContext(Dispatchers.IO) { sendCategoryUpdateNow(user, category, body, args) }
    }

    /** Callback form of [updateDigestScheduleInCategory]; runs on the main thread. */
    @JvmOverloads
    fun updateDigestScheduleInCategory(
        category: String,
        digestSchedule: UpdateCategoryDigestSchedulePayload,
        args: Args? = null,
        callback: ResponseCallback<CategoryAPIResponse>
    ): Cancellable = launchWithCallback(callback, { CategoryAPIResponse.failure(it) }) {
        updateDigestScheduleInCategory(category, digestSchedule, args)
    }

    /** Updates a category's properties. Sent immediately; on success the result is merged into [data]. */
    @JvmSynthetic
    suspend fun updatePropertiesInCategory(
        category: String,
        properties: List<UpdateCategoryPropertyPayload>,
        args: Args? = null
    ): CategoryAPIResponse {
        if (category.isEmpty()) return CategoryAPIResponse.error(missingParameter("Category"))
        val (lookup, user) = synchronized(lock) { lookupCategoryLocked(category) to captureSession() }
        val found = lookup.category ?: return CategoryAPIResponse.error(lookup.error)
        val body = UserPreferenceParser.propertiesBody(properties, found.preference)
        return withContext(Dispatchers.IO) { sendCategoryUpdateNow(user, category, body, args) }
    }

    /** Callback form of [updatePropertiesInCategory]; runs on the main thread. */
    @JvmOverloads
    fun updatePropertiesInCategory(
        category: String,
        properties: List<UpdateCategoryPropertyPayload>,
        args: Args? = null,
        callback: ResponseCallback<CategoryAPIResponse>
    ): Cancellable = launchWithCallback(callback, { CategoryAPIResponse.failure(it) }) {
        updatePropertiesInCategory(category, properties, args)
    }

    // endregion

    // region callback delivery

    /** Runs [block] and delivers its result (or [onFailure] on exception) to [callback] on the main thread unless cancelled. */
    private fun <T> launchWithCallback(
        callback: ResponseCallback<T>,
        onFailure: (Exception) -> T,
        block: suspend () -> T
    ): Cancellable {
        val job = sdkCoroutineScope.launch(MainThreadDispatcher) {
            val response = try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.e(SSConstants.TAG_SUPRSEND, "Preference request failed", e)
                onFailure(e)
            }
            // Outside the try, so an exception thrown by the callback is not reported back to it.
            if (isActive) callback.onResponse(response)
        }
        return object : Cancellable {
            override fun cancel() = job.cancel()
        }
    }

    // endregion

    // region sending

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
        if (response.error == null) {
            if (body == null) {
                return PreferenceAPIResponse.error(ResponseError(ErrorType.UNKNOWN_ERROR, "Empty preference response"), response.statusCode)
            }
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
        // Refetch, then emit the local store (same as the web SDK).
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

    /** Emits the outcome and, on success, merges the server's category into [data] without a refetch. */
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
            // Merge (not replace) keeps pending edits on other categories; skip if the reply is for another tenant.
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
        // An unexpected shape gives a null body (no merge), not an error.
        return CategoryAPIResponse.success(statusCode, json?.let { UserPreferenceParser.parseCategoryReply(it) })
    }

    private fun RemoteResult.toCategoriesResponse(): CategoriesAPIResponse {
        error?.let { return CategoriesAPIResponse.error(it, statusCode) }
        val body = try {
            json?.let { UserPreferenceParser.parseCategoriesData(it) }
        } catch (e: Exception) {
            null
        }
        return CategoriesAPIResponse.success(statusCode, body)
    }

    // endregion

    internal companion object {
        const val DEBOUNCE_MILLIS = 1000L
        private const val CALL_GET_PREFERENCES = "Call getPreferences method before performing action"

        /** Removes the SharedPreferences cache left by SDK 2.x; preferences are now kept in memory only. */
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
