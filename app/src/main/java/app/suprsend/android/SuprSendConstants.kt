package app.suprsend.android

/** Values from app/secrets.properties (see secrets.example.properties). Empty values use the SDK's defaults. */
object SuprSendConstants {
    const val TAG = "SuprSendExample"

    val publicKey: String = BuildConfig.SS_PUBLIC_KEY
    val host: String? = BuildConfig.SS_HOST.takeIf { it.isNotBlank() }
    val tokenBaseUrl: String = BuildConfig.SS_TOKEN_BASE_URL
}
