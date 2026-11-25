package app.suprsend.android

import android.content.Intent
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class PreferencesActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPreferencesBinding
    private lateinit var adapter: PreferenceAdapter
    private val scope = MainScope()
    private val preferences get() = SuprSend.getInstance().user.preferences
    private val emitter get() = SuprSend.getInstance().emitter
    private val listeners = mutableListOf<Emitter.Listener>()
    private val expandedChannels = mutableSetOf<String>()
    private var current: PreferenceData? = null

    /** The options of the last load; [onStart] loads again when the saved ones differ (changed on the options screen). */
    private var loadedWith: PreferenceRequestOptions? = null
    private var loadJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPreferencesBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.header.titleText.setText(R.string.preferences_title)
        binding.header.backButton.setOnClickListener { finish() }
        binding.header.actionButton.apply {
            setImageResource(R.drawable.ic_settings)
            contentDescription = getString(R.string.preference_options_title)
            showIf(true)
            setOnClickListener { startActivity(Intent(this@PreferencesActivity, PreferenceOptionsActivity::class.java)) }
        }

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
    }

    override fun onStart() {
        super.onStart()
        listeners += emitter.on(Emitter.Event.PREFERENCES_UPDATED) { response -> response.body?.let(::render) }
        listeners += emitter.on(Emitter.Event.PREFERENCES_ERROR) { response ->
            showToast(response.error?.message ?: "Couldn't update preferences")
        }
        // First start, or back from the options screen with new options.
        val options = ExampleStorage.preferenceOptions(this)
        if (options != loadedWith) load(options)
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

    /** Gets the preferences with [options]; the SDK reuses them for the updates made on this screen. */
    private fun load(options: PreferenceRequestOptions) {
        loadedWith = options
        loadJob?.cancel()
        binding.preferenceList.showIf(false)
        binding.failedText.showIf(false)
        binding.loadingProgress.showIf(true)
        loadJob = scope.launch {
            // Opened straight after a restart (deep link, or restored by Android): the launch identify may still be running.
            val ready = SuprSendSession.ready()
            val response = if (ready.isSuccess()) preferences.getPreferences(options.toArgs()) else null
            binding.loadingProgress.showIf(false)
            val body = response?.body
            if (body != null) {
                render(body)
            } else {
                Log.e(SuprSendConstants.TAG, "[Preferences] load error: ${response?.error?.message ?: ready.error?.message}")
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
            // Rejected by the SDK (e.g. not editable): redraw so the switch snaps back.
            Log.e(SuprSendConstants.TAG, "[Preferences] ${response.error?.message}")
            adapter.notifyDataSetChanged()
        }
    }

    private fun updateCategory(category: Category, optIn: Boolean) {
        applyUpdate(preferences.updateCategoryPreference(category.category, PreferenceOptions.from(optIn)))
    }

    private fun updateChannelInCategory(category: Category, channel: CategoryChannel) {
        val next = PreferenceOptions.from(channel.preference != PreferenceOptions.OPT_IN)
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
