package com.yasin.privacymessenger

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.yasin.privacymessenger.data.database.AppDatabase
import com.yasin.privacymessenger.data.database.UserAccount
import com.yasin.privacymessenger.network.ProfileInfo
import com.yasin.privacymessenger.network.RetrofitClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Login for an existing user:
 *  1. enter username  -> server confirms the account exists
 *  2. enter 6-digit OTP -> saved locally, open HomeActivity
 */
class LoginActivity : AppCompatActivity() {

    private lateinit var etUsername: EditText
    private lateinit var btnSendOtp: Button
    private lateinit var otpSection: LinearLayout
    private lateinit var etOtp: EditText
    private lateinit var btnVerify: Button
    private lateinit var tvChangeUsername: TextView
    private lateinit var tvStatus: TextView

    /** Profile of the account the user is trying to log in to (set after step 1). */
    private var pendingProfile: ProfileInfo? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge()
        setContentView(R.layout.activity_login)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        etUsername = findViewById(R.id.etLoginUsername)
        btnSendOtp = findViewById(R.id.btnSendOtp)
        otpSection = findViewById(R.id.otpSection)
        etOtp = findViewById(R.id.etLoginOtp)
        btnVerify = findViewById(R.id.btnVerifyOtp)
        tvChangeUsername = findViewById(R.id.tvChangeUsername)
        tvStatus = findViewById(R.id.tvLoginStatus)

        findViewById<Button>(R.id.btnLoginBack).setOnClickListener { finish() }
        btnSendOtp.setOnClickListener { sendOtp() }
        btnVerify.setOnClickListener { verifyOtp() }
        tvChangeUsername.setOnClickListener { resetToUsernameStep() }
    }

    // ---------- Step 1: find the account, "send" the OTP ----------
    private fun sendOtp() {
        val username = etUsername.text.toString().trim().removePrefix("@")

        if (username.length < 4 || !username.matches(Regex("^[a-zA-Z0-9_]+$"))) {
            etUsername.error = "Enter your username (letters, numbers, underscore)"
            etUsername.requestFocus()
            return
        }

        tvStatus.text = ""
        btnSendOtp.isEnabled = false

        lifecycleScope.launch {
            try {
                val response = withContext(Dispatchers.IO) {
                    RetrofitClient.userApi.search(username)
                }

                if (!response.isSuccessful) {
                    tvStatus.text = "Server error (${response.code()}). Try again."
                    return@launch
                }

                val profile = response.body()?.data
                if (profile == null) {
                    tvStatus.text = "No account found with this username."
                    return@launch
                }

                pendingProfile = profile
                showOtpStep()
                // TODO: replace with a real OTP request to the server.
                Toast.makeText(
                    this@LoginActivity,
                    "OTP sent (testing mode: any 6 digits works)",
                    Toast.LENGTH_LONG
                ).show()

            } catch (e: Exception) {
                tvStatus.text = "Network error: ${e.message}"
            } finally {
                // Keep the button disabled while the OTP step is showing.
                btnSendOtp.isEnabled = pendingProfile == null
            }
        }
    }

    // ---------- Step 2: confirm OTP, log in ----------
    private fun verifyOtp() {
        val profile = pendingProfile ?: return resetToUsernameStep()
        val code = etOtp.text.toString().trim()

        if (!isOtpValid(code)) {
            etOtp.error = "Enter the 6-digit code"
            etOtp.requestFocus()
            return
        }

        btnVerify.isEnabled = false

        lifecycleScope.launch {
            try {
                val account = UserAccount(
                    id = 1,
                    phoneNumber = "",
                    name = profile.name,
                    username = profile.username
                )

                withContext(Dispatchers.IO) {
                    // Wipe the previous user's chats/contacts if a different user logs in.
                    SessionCleanup.prepareFor(applicationContext, profile.username)

                    AppDatabase.getDatabase(applicationContext)
                        .userAccountDao()
                        .insertAccount(account)
                }

                startActivity(
                    Intent(this@LoginActivity, HomeActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    }
                )
                finish()

            } catch (e: Exception) {
                btnVerify.isEnabled = true
                tvStatus.text = "Could not log in: ${e.message}"
            }
        }
    }

    /** For now any 6 digits is accepted. Swap this out when real OTP checking exists. */
    private fun isOtpValid(code: String): Boolean =
        code.length == 6 && code.all { it.isDigit() }

    // ---------- UI state helpers ----------
    private fun showOtpStep() {
        etUsername.isEnabled = false
        btnSendOtp.visibility = View.GONE
        otpSection.visibility = View.VISIBLE
        etOtp.requestFocus()
    }

    private fun resetToUsernameStep() {
        pendingProfile = null
        etOtp.text.clear()
        otpSection.visibility = View.GONE
        btnSendOtp.visibility = View.VISIBLE
        btnSendOtp.isEnabled = true
        btnVerify.isEnabled = true
        etUsername.isEnabled = true
        tvStatus.text = ""
        etUsername.requestFocus()
    }
}
