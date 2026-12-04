package app.suprsend.event

import app.suprsend.SSInternal
import app.suprsend.base.NetworkInfo
import app.suprsend.base.SSConstants
import app.suprsend.base.launchOnSdk
import app.suprsend.log.Logger
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/**
 * Sends the notification events [PayloadOfflineStore] queued while offline, every
 * [SSConstants.OFFLINE_NOTIFICATION_EVENTS_FLUSH_PERIOD_IN_SEC] seconds, oldest first. Each one is removed by its
 * envelope id once sent; a failure or lost connection stops the run until the next tick.
 */
internal object EventFlushHandler {

    const val TAG = "offline_event_flush"

    /** The flush loop, in the SDK's scope; started once, by the first [start]. */
    private var flushJob: Job? = null

    @Synchronized
    fun start() {
        if (flushJob != null) return
        val periodInSec = SSConstants.OFFLINE_NOTIFICATION_EVENTS_FLUSH_PERIOD_IN_SEC
        Logger.i(SSConstants.TAG_SUPRSEND, "$TAG - Periodic Job started every $periodInSec sec")
        flushJob = launchOnSdk(TAG) {
            while (true) {
                delay(periodInSec * 1000L)
                tick()
            }
        }
    }

    private fun tick() {
        try {
            if (!NetworkInfo.isConnected()) return
            if (!SSInternal.isSuprSendDataInitialized()) return
            if (PayloadOfflineStore.size() == 0) return
            flushInternal()
        } catch (e: Exception) {
            Logger.e(TAG, "Error while flushing offline payloads", e)
        }
    }

    private fun flushInternal() {
        var flushedCount = 0
        while (true) {
            if (!NetworkInfo.isConnected()) {
                Logger.i(TAG, "Internet lost while flushing, will retry on next tick")
                return
            }

            // Removed by id afterwards: a store() during the request may have evicted it (see PayloadOfflineStore).
            val entry = PayloadOfflineStore.peek() ?: break

            val response = SSInternal.networkClient.httpCall(
                url = "${SSInternal.suprSendData.host}/v2/event",
                authorization = SSInternal.suprSendData.publicApiKey ?: "",
                requestJson = entry.payloadJson,
                headers = SSInternal.requestHeaders()
            )
            if (!response.isSuccess()) {
                Logger.i(TAG, "Flush paused after $flushedCount payloads, will retry on next tick")
                return
            }

            PayloadOfflineStore.removeById(entry.id)
            flushedCount++
        }
        Logger.i(TAG, "Offline payload flush completed, flushed=$flushedCount")
    }
}
