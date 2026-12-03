
package com.yasin.privacymessenger

import android.content.Intent
import android.widget.Button
import android.os.Bundle
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.RadioGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate

class SettingsActivity : AppCompatActivity() {

    companion object {
        const val PREFS_NAME = "app_settings"
        const val KEY_NIGHT_MODE = "night_mode"
    }

    private lateinit var tutorialWebView: WebView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        setupThemeSelector()
        setupTutorialVideo()
        findViewById<Button>(R.id.btnEditProfile).setOnClickListener {
            startActivity(
                Intent(this, EditProfileActivity::class.java)
            )
        }
}

    private fun setupThemeSelector() {
        val radioTheme = findViewById<RadioGroup>(R.id.radioTheme)

        val preferences = getSharedPreferences(
            PREFS_NAME,
            MODE_PRIVATE
        )

        val savedMode = preferences.getInt(
            KEY_NIGHT_MODE,
            AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        )

        when (savedMode) {
            AppCompatDelegate.MODE_NIGHT_NO ->
                radioTheme.check(R.id.rbLight)

            AppCompatDelegate.MODE_NIGHT_YES ->
                radioTheme.check(R.id.rbDark)

            else -> radioTheme.clearCheck()
        }

        radioTheme.setOnCheckedChangeListener { _, checkedId ->

            val selectedMode = when (checkedId) {
                R.id.rbLight -> AppCompatDelegate.MODE_NIGHT_NO
                R.id.rbDark -> AppCompatDelegate.MODE_NIGHT_YES
                else -> return@setOnCheckedChangeListener
            }

            preferences.edit()
                .putInt(KEY_NIGHT_MODE, selectedMode)
                .apply()

            AppCompatDelegate.setDefaultNightMode(selectedMode)
        }
    }

    private fun setupTutorialVideo() {
        tutorialWebView = findViewById(R.id.tutorialWebView)

        tutorialWebView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = true
        }

        tutorialWebView.webChromeClient = WebChromeClient()
        tutorialWebView.webViewClient = WebViewClient()

        val videoHtml = """
            <!DOCTYPE html>
            <html>
            <head>
                <meta name="viewport"
                    content="width=device-width, initial-scale=1.0">
                <style>
                    body {
                        margin: 0;
                        padding: 0;
                        background: #000;
                    }
                    .video-container {
                        position: relative;
                        width: 100%;
                        aspect-ratio: 16 / 9;
                    }
                    iframe {
                        position: absolute;
                        width: 100%;
                        height: 100%;
                        border: 0;
                    }
                </style>
            </head>
            <body>
                <div class="video-container">
                    <iframe
                        src="https://www.youtube.com/embed/XqZsoesa55w"
                        title="PrivacyMessenger tutorial"
                        allow="accelerometer; autoplay; clipboard-write;
                        encrypted-media; gyroscope; picture-in-picture;
                        web-share"
                        allowfullscreen>
                    </iframe>
                </div>
            </body>
            </html>
        """.trimIndent()

        tutorialWebView.loadDataWithBaseURL(
            "https://www.youtube.com",
            videoHtml,
            "text/html",
            "UTF-8",
            null
        )
    }

    override fun onPause() {
        if (::tutorialWebView.isInitialized) {
            tutorialWebView.onPause()
        }
        super.onPause()
    }

    override fun onDestroy() {
        if (::tutorialWebView.isInitialized) {
            tutorialWebView.stopLoading()
            tutorialWebView.destroy()
        }
        super.onDestroy()
    }
}

