package com.tgv.volume

import android.content.Context

object VolumePrefs {
    private const val PREF_NAME = "tgv_prefs"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_DB = "gain_db" // -30 to 0

    fun isEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, false)
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENABLED, enabled)
            .apply()
    }

    fun getGainDb(context: Context): Int {
        return context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_DB, -15)
    }

    fun setGainDb(context: Context, db: Int) {
        val clamped = db.coerceIn(-30, 0)
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_DB, clamped)
            .apply()
    }
}
