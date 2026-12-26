package com.expenseflow.tracker.util

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import java.util.Locale

object ChromeLauncher {

    private const val PREFS_NAME = "expenseflow_prefs"
    private const val KEY_SERVER_URL = "server_url"
    private const val KEY_AUTO_CHROME = "auto_chrome"
    private const val DEFAULT_URL = "http://10.0.2.2:3000"

    fun getServerUrl(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return (prefs.getString(KEY_SERVER_URL, DEFAULT_URL) ?: DEFAULT_URL).trimEnd('/')
    }

    fun setServerUrl(context: Context, url: String) {
        val clean = url.trim().trimEnd('/').ifBlank { DEFAULT_URL }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SERVER_URL, clean)
            .apply()
    }

    fun isAutoChromeEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUTO_CHROME, true)
    }

    fun setAutoChromeEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AUTO_CHROME, enabled)
            .apply()
    }

    fun buildExpenseUri(context: Context, title: String, amount: Double, notes: String): Uri {
        val base = getServerUrl(context)
        return Uri.parse("$base/app.html").buildUpon()
            .appendQueryParameter("title", title)
            .appendQueryParameter("amount", String.format(Locale.US, "%.2f", amount))
            .appendQueryParameter("notes", notes)
            .build()
    }

    fun buildChromeIntent(uri: Uri): Intent {
        return Intent(Intent.ACTION_VIEW, uri).apply {
            setPackage("com.android.chrome")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun openInChrome(context: Context, title: String, amount: Double, notes: String) {
        val uri = buildExpenseUri(context, title, amount, notes)
        try {
            context.startActivity(buildChromeIntent(uri))
        } catch (_: ActivityNotFoundException) {
            val fallback = Intent(Intent.ACTION_VIEW, uri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(fallback)
        }
    }
}
