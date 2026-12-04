package app.suprsend.android

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import app.suprsend.android.databinding.ActivityLoginBinding
import app.suprsend.model.ApiResponse
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.launch

/** Swift example's LoginScreen: distinct id, optional tenant, user-token switch, Continue. */
class LoginActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLoginBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Signed in while this screen was being recreated (e.g. rotated during login).
        if (ExampleStorage.distinctId(this) != null) {
            AppRouter.open(this, Screen.HOME)
            return
        }
        binding = ActivityLoginBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.distinctIdInput.afterTextChanged {
            binding.continueButton.isEnabled = distinctId().isNotEmpty()
        }
        binding.continueButton.setOnClickListener { submit() }
        SuprSendSession.loginInProgress?.let { awaitLogin(it) }
    }

    private fun distinctId() = binding.distinctIdInput.text.toString().trim()

    private fun submit() {
        val distinctId = distinctId()
        if (distinctId.isEmpty()) return
        val tenantId = binding.tenantIdInput.text.toString().trim().takeIf { it.isNotEmpty() }
        val enableUserToken = binding.userTokenSwitch.isChecked
        awaitLogin(SuprSendSession.login(StoredUser(distinctId, tenantId, enableUserToken)))
    }

    /** Opens Home once [login] succeeds; on failure stays here and shows why (the user isn't saved). */
    private fun awaitLogin(login: Deferred<ApiResponse>) {
        setInputsEnabled(false)
        lifecycleScope.launch {
            val response = login.await()
            if (response.isSuccess()) {
                AppRouter.open(this@LoginActivity, Screen.HOME)
            } else {
                setInputsEnabled(true)
                showToast(response.error?.message ?: "Couldn't sign in")
            }
        }
    }

    private fun setInputsEnabled(enabled: Boolean) {
        binding.distinctIdInput.isEnabled = enabled
        binding.tenantIdInput.isEnabled = enabled
        binding.userTokenSwitch.isEnabled = enabled
        binding.continueButton.isEnabled = enabled
    }
}
