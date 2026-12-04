package app.suprsend.base

import android.annotation.SuppressLint
import android.provider.Settings
import app.suprsend.SSInternal

internal object DeviceInfo {

    fun getDeviceWidthPixel(): Int {
        return SSInternal.context.resources.displayMetrics.widthPixels
    }

    @SuppressLint("HardwareIds")
    fun getDeviceId(): String {
        return Settings.Secure.getString(SSInternal.context.contentResolver, Settings.Secure.ANDROID_ID)
    }
}
