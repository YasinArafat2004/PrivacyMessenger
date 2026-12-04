package com.yasin.privacymessenger

import android.content.Context
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import coil.load
import coil.transform.CircleCropTransformation
import com.yasin.privacymessenger.network.RetrofitClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Shows another user's profile photo, or the first letter of their name when
 * they have not set one.
 *
 * Usage (e.g. in a RecyclerView adapter's onBindViewHolder):
 *     AvatarLoader.bind(holder.ivAvatar, holder.tvAvatarLetter, contact.username, contact.displayName)
 *
 * Layout: put an ImageView and the existing letter TextView in one FrameLayout,
 * same size, ImageView on top.
 */
object AvatarLoader {

    private const val PREFS = "avatar_cache"
    private const val STALE_AFTER_MS = 60_000L

    private data class Entry(val url: String, val fetchedAt: Long) // url "" = no photo

    private val memory = ConcurrentHashMap<String, Entry>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    fun bind(
        imageView: ImageView,
        letterView: TextView,
        username: String,
        displayName: String
    ) {
        val appContext = imageView.context.applicationContext

        // Tag so a recycled row ignores results meant for its previous user.
        imageView.tag = username

        // 1. Show the letter right away.
        showLetter(imageView, letterView, displayName.ifBlank { username })

        // 2. Use the cached photo URL immediately, if we have one.
        val cached = memory[username] ?: readDisk(appContext, username)
        if (cached != null) {
            memory[username] = cached
            applyUrl(imageView, letterView, username, displayName, cached.url)
            if (System.currentTimeMillis() - cached.fetchedAt < STALE_AFTER_MS) return
        }

        // 3. Refresh from the server in the background.
        scope.launch {
            val fresh = try {
                withContext(Dispatchers.IO) {
                    val profile = RetrofitClient.userApi.search(username).body()?.data
                    if (profile == null) null else profile.profilePhotoUrl.orEmpty()
                }
            } catch (e: Exception) {
                null // offline: keep whatever is already shown
            } ?: return@launch

            val entry = Entry(fresh, System.currentTimeMillis())
            memory[username] = entry
            writeDisk(appContext, username, entry)

            if (imageView.tag == username && entry.url != cached?.url) {
                applyUrl(imageView, letterView, username, displayName, entry.url)
            }
        }
    }

    /** Call after the logged-in user changes their own photo. */
    fun invalidate(username: String) {
        memory.remove(username)
    }

    private fun applyUrl(
        imageView: ImageView,
        letterView: TextView,
        username: String,
        displayName: String,
        url: String
    ) {
        if (url.isBlank()) {
            showLetter(imageView, letterView, displayName.ifBlank { username })
            return
        }
        // INVISIBLE (not GONE) so Coil can measure the view and load into it.
        imageView.visibility = View.INVISIBLE
        imageView.load(url) {
            transformations(CircleCropTransformation())
            listener(
                onSuccess = { _, _ ->
                    if (imageView.tag == username) {
                        imageView.visibility = View.VISIBLE
                        letterView.visibility = View.GONE
                    }
                },
                onError = { _, _ ->
                    if (imageView.tag == username) {
                        showLetter(imageView, letterView, displayName.ifBlank { username })
                    }
                }
            )
        }
    }

    private fun showLetter(imageView: ImageView, letterView: TextView, name: String) {
        imageView.visibility = View.INVISIBLE
        letterView.text = initialOf(name)
        letterView.visibility = View.VISIBLE
    }

    private fun initialOf(name: String): String {
        val t = name.trim()
        if (t.isEmpty()) return "?"
        return String(Character.toChars(t.codePointAt(0))).uppercase()
    }

    private fun readDisk(context: Context, username: String): Entry? {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val url = p.getString("url_$username", null) ?: return null
        return Entry(url, p.getLong("time_$username", 0L))
    }

    private fun writeDisk(context: Context, username: String, entry: Entry) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("url_$username", entry.url)
            .putLong("time_$username", entry.fetchedAt)
            .apply()
    }
}
