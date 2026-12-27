package com.tgv.volume

import android.content.Context

object VolumePrefs {
    const val MIN_DB = -30
    const val MAX_DB = 0

    // Safe caps for Redmi 13 (HyperOS 3)
    const val MAX_BOOST_MB = 1200 // +12 dB max
    const val MAX_BASS_STRENGTH = 1000 // 0..1000 (0%..100%)

    const val QUIET_MODE_POSTGAIN = "POSTGAIN"
    const val QUIET_MODE_INPUT = "INPUT"
    const val QUIET_MODE_EQ = "EQ"

    private const val PREF_NAME = "tgv_v1_prefs"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_DB = "gain_db"
    private const val KEY_QUIET_MODE = "quiet_mode"
    private const val KEY_BOOST_ENABLED = "boost_enabled"
    private const val KEY_BOOST_PCT = "boost_pct" // 0..100 (%) -> 0..+12 dB
    private const val KEY_BASS_ENABLED = "bass_enabled"
    private const val KEY_BASS_PCT = "bass_pct" // 0..100 (%) -> 0..1000
    private const val KEY_ALPHA = "overlay_alpha" // 20..100 (%)
    private const val KEY_SCALE = "overlay_scale" // 60..130 (%)

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun getGainDb(context: Context): Int =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_DB, 0)
            .coerceIn(MIN_DB, MAX_DB)

    fun setGainDb(context: Context, db: Int) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
            .putInt(KEY_DB, db.coerceIn(MIN_DB, MAX_DB)).apply()
    }

    fun getQuietMode(context: Context): String =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString(KEY_QUIET_MODE, QUIET_MODE_POSTGAIN) ?: QUIET_MODE_POSTGAIN

    fun setQuietMode(context: Context, mode: String) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_QUIET_MODE, mode).apply()
    }

    fun isBoostEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getBoolean(KEY_BOOST_ENABLED, false)

    fun setBoostEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_BOOST_ENABLED, enabled).apply()
    }

    fun getBoostPct(context: Context): Int =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_BOOST_PCT, 0)
            .coerceIn(0, 100)

    fun setBoostPct(context: Context, pct: Int) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
            .putInt(KEY_BOOST_PCT, pct.coerceIn(0, 100)).apply()
    }

    fun isBassEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getBoolean(KEY_BASS_ENABLED, false)

    fun setBassEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_BASS_ENABLED, enabled).apply()
    }

    fun getBassPct(context: Context): Int =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_BASS_PCT, 0)
            .coerceIn(0, 100)

    fun setBassPct(context: Context, pct: Int) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
            .putInt(KEY_BASS_PCT, pct.coerceIn(0, 100)).apply()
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
