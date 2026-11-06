package app.suprsend.android

import android.os.Bundle
import android.util.Log
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.SimpleItemAnimator
import app.suprsend.Emitter
import app.suprsend.SuprSend
import app.suprsend.android.databinding.ActivityPreferencesBinding
import app.suprsend.user.preference.Category
import app.suprsend.user.preference.CategoryChannel
import app.suprsend.user.preference.ChannelLevelPreferenceOptions
import app.suprsend.user.preference.ChannelPreference
import app.suprsend.user.preference.PreferenceAPIResponse
import app.suprsend.user.preference.PreferenceData
import app.suprsend.user.preference.PreferenceOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Swift example's PreferenceScreen + PreferenceViewModel.
 *
 * Loading is a blocking network call (background thread). The three update calls are safe on the main thread:
 * they return the changed data at once, and the SDK sends the request 1s later. The server's result arrives
 * through the emitter listeners, which the SDK calls on the main thread.
 */
class PreferencesActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPreferencesBinding
    private lateinit var adapter: PreferenceAdapter
    private val scope = MainScope()
    private val preferences get() = SuprSend.getInstance().user.preferences
    private val emitter get() = SuprSend.getInstance().emitter
    private val listeners = mutableListOf<Emitter.Listener>()
    private val expandedChannels = mutableSetOf<String>()
    private var current: PreferenceData? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPreferencesBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.header.titleText.setText(R.string.preferences_title)
        binding.header.backButton.setOnClickListener { finish() }

        adapter = PreferenceAdapter(
            onCategoryToggle = ::updateCategory,
            onChannelTap = ::updateChannelInCategory,
            onChannelExpand = ::toggleExpanded,
            onChannelLevelSelect = ::updateOverallChannel
        )
        binding.preferenceList.layoutManager = LinearLayoutManager(this)
        binding.preferenceList.adapter = adapter
        // No cross-fade when a row rebinds after a toggle.
        (binding.preferenceList.itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations = false

        load()
    }

    override fun onStart() {
        super.onStart()
        listeners += emitter.on(Emitter.Event.PREFERENCES_UPDATED) { response -> response.body?.let(::render) }
        listeners += emitter.on(Emitter.Event.PREFERENCES_ERROR) { response ->
            Log.e(SuprSendConstants.TAG, "[Preferences] update error: ${response.error?.message ?: "unknown"}")
            showToast(response.error?.message ?: "Couldn't update preferences")
        }
    }

    override fun onStop() {
        listeners.forEach { emitter.off(it) }
        listeners.clear()
        super.onStop()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun load() {
        binding.loadingProgress.showIf(true)
        scope.launch {
            val response = withContext(Dispatchers.IO) { preferences.getPreferences() }
            binding.loadingProgress.showIf(false)
            val body = response.body
            if (body != null) {
                render(body)
            } else {
                Log.e(SuprSendConstants.TAG, "[Preferences] load error: ${response.error?.message}")
                binding.failedText.showIf(true)
            }
        }
    }

    private fun render(data: PreferenceData) {
        current = data
        binding.failedText.showIf(false)
        binding.preferenceList.showIf(true)
        adapter.submitList(PreferenceRow.from(data, expandedChannels))
    }

    private fun applyUpdate(response: PreferenceAPIResponse) {
        val body = response.body
        if (body != null) {
            render(body)
        } else {
            // The change was rejected locally (e.g. not editable): redraw so the control snaps back.
            Log.e(SuprSendConstants.TAG, "[Preferences] ${response.error?.message}")
            adapter.notifyDataSetChanged()
        }
    }

    private fun updateCategory(category: Category, optIn: Boolean) {
        applyUpdate(
            preferences.updateCategoryPreference(category.category, if (optIn) PreferenceOptions.OPT_IN else PreferenceOptions.OPT_OUT)
        )
    }

    private fun updateChannelInCategory(category: Category, channel: CategoryChannel) {
        if (!channel.isEditable) return
        val next = if (channel.preference == PreferenceOptions.OPT_IN) PreferenceOptions.OPT_OUT else PreferenceOptions.OPT_IN
        applyUpdate(preferences.updateChannelPreferenceInCategory(channel.channel, next, category.category))
    }

    private fun updateOverallChannel(channel: ChannelPreference, restricted: Boolean) {
        val preference = if (restricted) ChannelLevelPreferenceOptions.REQUIRED else ChannelLevelPreferenceOptions.ALL
        applyUpdate(preferences.updateOverallChannelPreference(channel.channel, preference))
    }

    private fun toggleExpanded(channel: ChannelPreference) {
        if (!expandedChannels.remove(channel.channel)) expandedChannels += channel.channel
        current?.let(::render)
    }
}
