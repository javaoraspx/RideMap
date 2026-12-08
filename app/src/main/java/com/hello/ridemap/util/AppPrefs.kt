package com.hello.ridemap.util

import android.content.Context

/** 应用本地偏好设置 */
object AppPrefs {
    private const val PREFS = "ridemap_prefs"
    private const val KEY_SHOW_OVERVIEW = "show_overview"

    fun showOverview(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_SHOW_OVERVIEW, true)

    fun setShowOverview(context: Context, show: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_SHOW_OVERVIEW, show).apply()
    }
}
