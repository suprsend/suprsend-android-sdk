package app.suprsend.android

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import androidx.appcompat.app.AppCompatActivity
import app.suprsend.android.databinding.ActivityLoginBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Swift example's LoginScreen: distinct id, optional tenant, user-token switch, Continue. */
class LoginActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLoginBinding
    private val scope = MainScope()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLoginBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.distinctIdInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                binding.continueButton.isEnabled = distinctId().isNotEmpty()
            }
        })
        binding.continueButton.setOnClickListener { submit() }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun distinctId() = binding.distinctIdInput.text.toString().trim()

    private fun submit() {
        val distinctId = distinctId()
        if (distinctId.isEmpty()) return
        val tenantId = binding.tenantIdInput.text.toString().trim().takeIf { it.isNotEmpty() }
        val enableUserToken = binding.userTokenSwitch.isChecked
        setInputsEnabled(false)

        scope.launch {
            withContext(Dispatchers.IO) {
                SuprSendTokenService.identify(applicationContext, distinctId, tenantId, enableUserToken)
            }
            ExampleStorage.saveUser(applicationContext, distinctId, tenantId, enableUserToken)
            AppRouter.open(this@LoginActivity, Screen.HOME)
        }
    }

    private fun setInputsEnabled(enabled: Boolean) {
        binding.distinctIdInput.isEnabled = enabled
        binding.tenantIdInput.isEnabled = enabled
        binding.userTokenSwitch.isEnabled = enabled
        binding.continueButton.isEnabled = enabled
    }
}
