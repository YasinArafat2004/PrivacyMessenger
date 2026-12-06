package com.yasin.privacymessenger

import android.content.Intent
import android.widget.Button
import android.os.Bundle
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.util.Log
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import coil.load
import coil.transform.CircleCropTransformation
import com.google.gson.JsonElement
import com.google.gson.JsonParser
import com.yasin.privacymessenger.data.database.AppDatabase
import com.yasin.privacymessenger.network.RetrofitClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate

class SettingsActivity : AppCompatActivity() {

    companion object {
        const val PREFS_NAME = "app_settings"
        const val KEY_NIGHT_MODE = "night_mode"
    }

    private lateinit var tutorialWebView: WebView

    private lateinit var tvAvatar: TextView
    private lateinit var ivPhoto: ImageView
    private lateinit var tvName: TextView
    private lateinit var tvUsername: TextView
    private lateinit var tvBio: TextView
    private lateinit var llHighlights: LinearLayout
    private lateinit var tvNoHighlights: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        tvAvatar = findViewById(R.id.tvSettingsAvatar)
        ivPhoto = findViewById(R.id.ivSettingsPhoto)
        tvName = findViewById(R.id.tvSettingsName)
        tvUsername = findViewById(R.id.tvSettingsUsername)
        tvBio = findViewById(R.id.tvSettingsBio)
        llHighlights = findViewById(R.id.llHighlights)
        tvNoHighlights = findViewById(R.id.tvSettingsNoHighlights)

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

            else -> radioTheme.check(R.id.rbSystem)
        }

        radioTheme.setOnCheckedChangeListener { _, checkedId ->

            val selectedMode = when (checkedId) {
                R.id.rbLight -> AppCompatDelegate.MODE_NIGHT_NO
                R.id.rbDark -> AppCompatDelegate.MODE_NIGHT_YES
                R.id.rbSystem -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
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

    override fun onResume() {
        super.onResume()
        loadProfile()
    }

    // ==========================================
    // PROFILE HEADER: photo, name, bio, highlights
    // ==========================================
    private fun loadProfile() {
        lifecycleScope.launch {
            val account = withContext(Dispatchers.IO) {
                AppDatabase.getDatabase(applicationContext).userAccountDao().getAccount()
            } ?: return@launch

            // Show local details immediately.
            tvName.text = account.name
            tvUsername.text = "@${account.username}"
            tvAvatar.text = account.name.trim().firstOrNull()?.uppercase() ?: "?"

            // Show the last profile we saw, so the page is not empty while loading.
            val cache = getSharedPreferences("profile_cache", MODE_PRIVATE)
            val user = account.username
            applyProfile(
                bio = cache.getString("bio_$user", null),
                photoUrl = cache.getString("photo_$user", null),
                highlights = cache.getString("hl_$user", null)?.let {
                    try { JsonParser().parse(it) } catch (_: Exception) { null }
                }
            )

            try {
                val response = withContext(Dispatchers.IO) {
                    RetrofitClient.userApi.search(account.username)
                }

                if (!response.isSuccessful) {
                    Log.w("SettingsProfile", "Profile request failed: ${response.code()}")
                    Toast.makeText(
                        this@SettingsActivity,
                        "Could not load profile (error ${response.code()})",
                        Toast.LENGTH_LONG
                    ).show()
                    return@launch
                }

                val profile = response.body()?.data

                if (profile == null) {
                    Toast.makeText(
                        this@SettingsActivity,
                        "Your profile was not found on the server.",
                        Toast.LENGTH_LONG
                    ).show()
                    return@launch
                }

                tvName.text = profile.name

                cache.edit()
                    .putString("bio_$user", profile.bio)
                    .putString("photo_$user", profile.profilePhotoUrl)
                    .putString("hl_$user", profile.highlights?.toString())
                    .apply()

                applyProfile(profile.bio, profile.profilePhotoUrl, profile.highlights)

            } catch (e: Exception) {
                Log.e("SettingsProfile", "Profile load failed", e)
                Toast.makeText(
                    this@SettingsActivity,
                    "Could not load profile: ${e.message}",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun applyProfile(bio: String?, photoUrl: String?, highlights: JsonElement?) {
        tvBio.text = bio?.takeIf { it.isNotBlank() } ?: "No bio yet"
        showHighlights(highlights)

        if (!photoUrl.isNullOrBlank()) {
            ivPhoto.load(photoUrl) {
                transformations(CircleCropTransformation())
                listener(
                    onSuccess = { _, _ ->
                        ivPhoto.visibility = View.VISIBLE
                        tvAvatar.visibility = View.GONE
                    },
                    onError = { _, result ->
                        Log.e("SettingsProfile", "Photo failed to load: $photoUrl", result.throwable)
                    }
                )
            }
        } else {
            ivPhoto.visibility = View.INVISIBLE
            tvAvatar.visibility = View.VISIBLE
        }
    }

    /** Accepts a JSON array of strings/objects (or a single string/object). */
    private fun showHighlights(highlights: JsonElement?) {
        llHighlights.removeAllViews()

        val items = mutableListOf<String>()
        try {
            when {
                highlights == null || highlights.isJsonNull -> Unit
                highlights.isJsonArray -> highlights.asJsonArray.forEach { items += highlightText(it) }
                else -> items += highlightText(highlights)
            }
        } catch (_: Exception) { }

        val clean = items.map { it.trim() }.filter { it.isNotEmpty() }
        tvNoHighlights.visibility = if (clean.isEmpty()) View.VISIBLE else View.GONE

        val density = resources.displayMetrics.density
        for (text in clean) {
            val chip = TextView(this).apply {
                this.text = text
                textSize = 15f
                setTextColor(ContextCompat.getColor(this@SettingsActivity, R.color.pm_text_primary))
                setBackgroundResource(R.drawable.bg_chip_pm)
                val h = (14 * density).toInt()
                val v = (8 * density).toInt()
                setPadding(h, v, h, v)
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (8 * density).toInt() }
            llHighlights.addView(chip, lp)
        }
    }

    private fun highlightText(e: JsonElement): String = when {
        e.isJsonNull -> ""
        e.isJsonPrimitive -> e.asString
        e.isJsonObject -> {
            val o = e.asJsonObject
            listOf("title", "text", "label", "name")
                .firstNotNullOfOrNull { key -> o.get(key)?.takeIf { it.isJsonPrimitive }?.asString }
                ?: o.entrySet().joinToString(", ") { (key, value) ->
                    "$key: ${if (value.isJsonPrimitive) value.asString else value.toString()}"
                }
        }
        else -> e.toString()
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
