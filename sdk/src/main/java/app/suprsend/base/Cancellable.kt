package app.suprsend.base

/** A request started with a callback. */
interface Cancellable {

    /** Stops the callback from being called; a request already sent still completes. Safe to call more than once. */
    fun cancel()
}
