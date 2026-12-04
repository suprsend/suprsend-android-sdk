package app.suprsend.android

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import app.suprsend.android.databinding.ActivityPreferenceOptionsBinding
import org.json.JSONException

/**
 * Opened from the gear on the Preferences screen: the arguments for `getPreferences` (tenant id, show opt-out channels,
 * tags, locale). Submit saves them in [ExampleStorage]; Preferences reloads with them when it shows again.
 */
class PreferenceOptionsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPreferenceOptionsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPreferenceOptionsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.header.titleText.setText(R.string.preference_options_title)
        binding.header.backButton.setOnClickListener { finish() }

        // On recreation (e.g. rotation) Android restores what was being typed instead.
        if (savedInstanceState == null) fill(ExampleStorage.preferenceOptions(this))
        binding.tagsInput.afterTextChanged { binding.tagsErrorText.showIf(false) }
        binding.submitButton.setOnClickListener { submit() }
    }

    private fun fill(options: PreferenceRequestOptions) {
        binding.tenantIdInput.setText(options.tenantId ?: "")
        binding.showOptOutSwitch.isChecked = options.showOptOutChannels
        binding.tagsInput.setText(options.tags ?: "")
        binding.localeInput.setText(options.locale ?: "")
    }

    private fun submit() {
        val options = PreferenceRequestOptions(
            tenantId = binding.tenantIdInput.text.toString().trim().ifEmpty { null },
            showOptOutChannels = binding.showOptOutSwitch.isChecked,
            tags = binding.tagsInput.text.toString().trim().ifEmpty { null },
            locale = binding.localeInput.text.toString().trim().ifEmpty { null }
        )
        try {
            PreferenceRequestOptions.parseTags(options.tags)
        } catch (e: JSONException) {
            binding.tagsErrorText.showIf(true)
            return
        }
        ExampleStorage.savePreferenceOptions(this, options)
        finish()
    }
}
