package app.suprsend

/**
 * What [SuprSend.changeTenant] does with this device's FCM token when switching tenants.
 * Mirrors `pushTokenAction` in the web and Swift SDKs.
 */
enum class PushTokenAction {
    /** Leave the token attached to the current tenant. This is what `changeTenant(tenantId)` does. */
    NONE,

    /** Attach the token to the new tenant as well, keeping it on the current one. */
    COPY,

    /** Detach the token from the current tenant, then attach it to the new one. */
    MOVE
}
