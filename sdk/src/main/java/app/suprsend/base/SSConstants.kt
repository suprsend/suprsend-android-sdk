package app.suprsend.base

internal object SSConstants {

    const val DEFAULT_BASE_API_URL = "https://hub.suprsend.com"

    const val IMAGE_KIT_BASE_PATH = "https://ik.imagekit.io/l0quatz6utm"

    const val NOTIFICATION_PAYLOAD = "supr_send_n_pl"

    const val TAG_SUPRSEND = "suprsend"
    const val EVENT = "event"
    const val DISTINCT_ID = "distinct_id"
    const val TENANT_ID = "tenant_id"

    /** The tenant used in a URL path when no tenant is set, like the web and Swift SDKs. */
    const val DEFAULT_TENANT = "default"
    const val INSERT_ID = "\$insert_id"
    const val TIME = "\$time"
    const val IDENTIFIED_ID = "\$identified_id"
    const val IDENTIFY = "\$identify"
    const val PROPERTIES = "properties"

    const val SP_USER_PREFERENCES = "user_preferences"
    const val PUSH_BUNDLE_ID = "\$bundle_id"
    const val PUSH_ANDROID_TOKEN = "\$androidpush"
    const val PUSH_VENDOR_FCM = "fcm"
    const val PUSH_VENDOR = "\$pushvendor"
    const val ID_PROVIDER = "\$id_provider"
    const val DEVICE_ID = "\$device_id"

    // System events
    const val S_EVENT_NOTIFICATION_DELIVERED = "\$notification_delivered"
    const val S_EVENT_NOTIFICATION_CLICKED = "\$notification_clicked"
    const val S_EVENT_NOTIFICATION_DISMISS = "\$notification_dismiss"

    // Operators
    const val SET = "\$set"
    const val SET_ONCE = "\$set_once"
    const val ADD = "\$add"
    const val APPEND = "\$append"
    const val REMOVE = "\$remove"
    const val UNSET = "\$unset"
    const val EMAIL = "\$email"
    const val SMS = "\$sms"
    const val WHATS_APP = "\$whatsapp"
    const val SLACK = "\$slack"
    const val MS_TEAMS = "\$ms_teams"
    const val PREFERRED_LANGUAGE = "\$preferred_language"
    const val TIME_ZONE = "\$timezone"

    // Like the web and Swift SDKs: the user token is refreshed when it expires within this window.
    const val USER_TOKEN_REFRESH_BEFORE_MS = 30_000L

    // Saved-state keys
    const val CONFIG_HOST = "host"
    const val CONFIG_PUBLIC_KEY = "public_key"
    const val CONFIG_DISTINCT_ID = "distinct_id"
    // The last user identified on the server. Kept after logout, like the web SDK's ss_distinct_id, so the same user
    // logging in again needs no $identify call.
    const val CONFIG_IDENTIFIED_DISTINCT_ID = "identified_distinct_id"
    const val CONFIG_FCM_PUSH_TOKEN = "fcm_push_token"
    // "<token>::<distinctId>::<tenantId>" of the last push token sent successfully (the web SDK keeps a hash of the same).
    const val CONFIG_FCM_TOKEN_SYNCED_KEY = "fcm_push_token_synced_key"
    const val CONFIG_NOTIFICATION_GROUP_SHOWN = "notification_group_shown_%s"

    // Notification events queued while offline
    const val OFFLINE_NOTIFICATION_EVENTS = "offline_notification_events"
    const val OFFLINE_NOTIFICATION_EVENTS_MAX_COUNT = 100
    const val OFFLINE_NOTIFICATION_EVENTS_FLUSH_PERIOD_IN_SEC = 10
}
