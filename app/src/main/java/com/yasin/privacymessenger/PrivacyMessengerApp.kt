
package com.yasin.privacymessenger

import android.app.Application
import android.content.Intent
import androidx.appcompat.app.AppCompatDelegate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class PrivacyMessengerApp : Application() {

    private val appScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main
    )

    override fun onCreate() {
        super.onCreate()

        // Restore the user's saved theme.
        val preferences = getSharedPreferences(
            SettingsActivity.PREFS_NAME,
            MODE_PRIVATE
        )

        val savedMode = preferences.getInt(
            SettingsActivity.KEY_NIGHT_MODE,
            AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        )

        AppCompatDelegate.setDefaultNightMode(savedMode)

        // Existing incoming-call listener.
        appScope.launch {
            CallManager.incomingCall.collect { socketId ->

                if (socketId != null) {

                    val callerName =
                        CallManager.incomingCallerName.value ?: "Unknown"

                    val intent = Intent(
                        this@PrivacyMessengerApp,
                        CallActivity::class.java
                    ).apply {
                        putExtra("isIncoming", true)
                        putExtra("username", callerName)
                        putExtra("socketId", socketId)

                        addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_CLEAR_TOP
                        )
                    }

                    startActivity(intent)
                }
            }
        }
    }
}

