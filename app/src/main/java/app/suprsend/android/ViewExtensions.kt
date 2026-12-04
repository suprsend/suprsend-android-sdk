package app.suprsend.android

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.roundToInt

private const val TOAST_TAG = "example_toast"

/** Black capsule at the bottom for 2s (Swift example's ToastOverlay). */
fun Activity.showToast(message: String) {
    val root = findViewById<ViewGroup>(android.R.id.content)
    root.findViewWithTag<View>(TOAST_TAG)?.let { root.removeView(it) }

    val toast = TextView(this).apply {
        tag = TOAST_TAG
        text = message
        textSize = 13f
        setTextColor(Color.WHITE)
        setBackgroundResource(R.drawable.bg_toast)
        setPadding(dp(14), dp(10), dp(14), dp(10))
        alpha = 0f
    }
    val params = FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
        Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
    ).apply { bottomMargin = dp(40) }
    root.addView(toast, params)

    toast.animate().alpha(1f).setDuration(200).start()
    toast.postDelayed({
        toast.animate().alpha(0f).setDuration(200).withEndAction { root.removeView(toast) }.start()
    }, 2000)
}

fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

fun View.showIf(visible: Boolean) {
    visibility = if (visible) View.VISIBLE else View.GONE
}

/** Runs [action] after every edit of the text. */
fun EditText.afterTextChanged(action: () -> Unit) {
    addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        override fun afterTextChanged(s: Editable?) = action()
    })
}
