package com.yasin.privacymessenger

import android.content.Context
import com.yasin.privacymessenger.data.database.AppDatabase

/**
 * Logout only deletes the account row, so the previous user's contacts and
 * messages stay in the local database. Call [prepareFor] (on a background
 * thread) right before saving a newly logged-in / signed-up account: if it is
 * a different user than last time, all local chat data is cleared.
 * The same user logging back in keeps their history.
 */
object SessionCleanup {

    private const val PREFS = "session"
    private const val KEY_LAST_USERNAME = "last_username"

    fun prepareFor(context: Context, username: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val last = prefs.getString(KEY_LAST_USERNAME, null)

        if (!last.equals(username, ignoreCase = true)) {
            AppDatabase.getDatabase(context).clearAllTables()
        }

        prefs.edit().putString(KEY_LAST_USERNAME, username).apply()
    }
}
