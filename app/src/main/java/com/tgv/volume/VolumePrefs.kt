package com.tgv.volume

import android.content.Context

object VolumePrefs {
    private const val PREF_NAME = "tgv_prefs"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_DB = "gain_db"
    private const val KEY_ALPHA = "overlay_alpha" // 20..100 (%)
    private const val KEY_SCALE = "overlay_scale" // 60..130 (%)

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun getGainDb(context: Context): Int =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getInt(KEY_DB, -15)

    fun setGainDb(context: Context, db: Int) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
            .putInt(KEY_DB, db.coerceIn(-30, 0)).apply()
    }

    fun getOverlayAlpha(context: Context): Int =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getInt(KEY_ALPHA, 75)

    fun setOverlayAlpha(context: Context, alpha: Int) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
            .putInt(KEY_ALPHA, alpha.coerceIn(20, 100)).apply()
    }

    fun getOverlayScale(context: Context): Int =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getInt(KEY_SCALE, 85)

    fun setOverlayScale(context: Context, scale: Int) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
            .putInt(KEY_SCALE, scale.coerceIn(60, 130)).apply()
    }
}
