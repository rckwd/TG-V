package com.tgv.volume

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.media.audiofx.BassBoost
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.core.app.NotificationCompat

class VolumeOverlayService : Service() {

    companion object {
        const val CHANNEL_ID = "tgv_volume_channel"
        const val NOTIF_ID = 101
        const val ACTION_UPDATE = "com.tgv.volume.ACTION_UPDATE"
        const val ACTION_TOGGLE_BUBBLE = "com.tgv.volume.ACTION_TOGGLE_BUBBLE"

        var lastError: String? = null
        var engineMode: String = "STANDBY" // FULL_DP, SAFE_DP, LE_FALLBACK, STANDBY, ERROR
        var diagSummary: String = ""
        var onStateUpdated: (() -> Unit)? = null
    }

    private var dynamicsProcessing: DynamicsProcessing? = null
    private var currentDpTier: String = "NONE" // FULL_DP, SAFE_DP_1CH, SAFE_DP_2CH
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var bassBoost: BassBoost? = null
    private var equalizer: Equalizer? = null

    private var windowManager: WindowManager? = null
    private var overlayView: View? = null
    private var overlayParams: WindowManager.LayoutParams? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(NOTIF_ID, buildNotification())
        applyAllAudioEffects()
        notifyUi()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE_BUBBLE -> {
                if (overlayView == null) showBubbleIfPermitted() else removeBubble()
            }
            else -> {
                applyAllAudioEffects()
                syncOverlayUi()
                updateNotification()
                notifyUi()
            }
        }
        return START_STICKY
    }

    private fun notifyUi() {
        try {
            onStateUpdated?.invoke()
        } catch (_: Exception) {
        }
    }

    private fun shortErr(e: Exception): String {
        val msg = e.message ?: e.javaClass.simpleName
        return if (msg.contains("Error: -")) {
            "Err ${msg.substringAfter("Error: ").trim()}"
        } else {
            msg.take(40)
        }
    }

    /**
     * Multi-engine cascade untuk HyperOS 3 / Redmi 13:
     * 1. DynamicsProcessing Full (PreEQ + Limiter postGain)
     * 2. DynamicsProcessing Safe 1ch
     * 3. DynamicsProcessing Safe 2ch
     * 4. Equalizer(0,0) cut untuk -dB jika HAL mengabaikan negative gain DP
     * 5. LoudnessEnhancer(0) + BassBoost(0,0) fallback untuk +dB / bass
     */
    private fun applyAllAudioEffects() {
        val quietEnabled = VolumePrefs.isEnabled(this)
        val quietDb = VolumePrefs.getGainDb(this).coerceIn(VolumePrefs.MIN_DB, VolumePrefs.MAX_DB)
        val quietMode = VolumePrefs.getQuietMode(this)

        val boostEnabled = VolumePrefs.isBoostEnabled(this)
        val boostPct = VolumePrefs.getBoostPct(this).coerceIn(0, 100)
        val boostDb = if (boostEnabled && boostPct > 0) (boostPct * 12f) / 100f else 0f

        val bassEnabled = VolumePrefs.isBassEnabled(this)
        val bassPct = VolumePrefs.getBassPct(this).coerceIn(0, 100)
        val bassActive = bassEnabled && bassPct > 0

        val targetGainDb = if (boostEnabled && boostPct > 0) {
            boostDb
        } else if (quietEnabled && quietDb != 0) {
            quietDb.toFloat()
        } else {
            0f
        }

        if (targetGainDb == 0f && !bassActive) {
            releaseAllEffects()
            lastError = null
            engineMode = "STANDBY"
            diagSummary = ""
            return
        }

        val diagParts = mutableListOf<String>()

        // 1. Coba DynamicsProcessing (Full -> Safe 1ch -> Safe 2ch)
        if (dynamicsProcessing == null) {
            var dpErr = ""

            // Tier 1: Full DP (PreEQ + Limiter)
            try {
                val cfg = DynamicsProcessing.Config.Builder(
                    DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                    1,
                    true, 2,
                    false, 0,
                    false, 0,
                    true
                ).build()
                val dp = DynamicsProcessing(0, 0, cfg)
                dp.setPreEqBandByChannelIndex(0, 0, DynamicsProcessing.EqBand(true, 120f, 0f))
                dp.setPreEqBandByChannelIndex(0, 1, DynamicsProcessing.EqBand(true, 250f, 0f))
                dp.setLimiterByChannelIndex(
                    0,
                    DynamicsProcessing.Limiter(true, true, 0, 1.0f, 60.0f, 4.0f, -1.0f, 0.0f)
                )
                dynamicsProcessing = dp
                currentDpTier = "FULL_DP"
            } catch (e: Exception) {
                dpErr = "Full:${shortErr(e)}"
                releaseDynamicsProcessing()
            }

            // Tier 2: Safe DP 1ch
            if (dynamicsProcessing == null) {
                try {
                    val cfg = DynamicsProcessing.Config.Builder(
                        DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                        1,
                        false, 0,
                        false, 0,
                        false, 0,
                        false
                    ).build()
                    dynamicsProcessing = DynamicsProcessing(0, 0, cfg)
                    currentDpTier = "SAFE_DP_1CH"
                } catch (e: Exception) {
                    dpErr += " | 1ch:${shortErr(e)}"
                    releaseDynamicsProcessing()
                }
            }

            // Tier 3: Safe DP 2ch (stereo)
            if (dynamicsProcessing == null) {
                try {
                    val cfg = DynamicsProcessing.Config.Builder(
                        DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                        2,
                        false, 0,
                        false, 0,
                        false, 0,
                        false
                    ).build()
                    dynamicsProcessing = DynamicsProcessing(0, 0, cfg)
                    currentDpTier = "SAFE_DP_2CH"
                } catch (e: Exception) {
                    dpErr += " | 2ch:${shortErr(e)}"
                    releaseDynamicsProcessing()
                }
            }

            if (dynamicsProcessing == null && dpErr.isNotEmpty()) {
                diagParts.add("DP[$dpErr]")
            }
        }

        // Jika DP berhasil hidup
        val dp = dynamicsProcessing
        if (dp != null) {
            releaseLoudnessFallback()
            try {
                if (targetGainDb < 0f) {
                    when (quietMode) {
                        VolumePrefs.QUIET_MODE_EQ -> {
                            dp.setInputGainAllChannelsTo(0f)
                            if (currentDpTier == "FULL_DP") {
                                dp.setLimiterAllChannelsTo(
                                    DynamicsProcessing.Limiter(true, true, 0, 1.0f, 60.0f, 4.0f, -1.0f, 0.0f)
                                )
                            }
                            val eqLabel = applyEqualizerCutFallback(targetGainDb)
                            diagParts.add("DP:OK($currentDpTier)")
                            diagParts.add(eqLabel)
                        }
                        VolumePrefs.QUIET_MODE_INPUT -> {
                            releaseEqualizerFallback()
                            dp.setInputGainAllChannelsTo(targetGainDb)
                            if (currentDpTier == "FULL_DP") {
                                dp.setLimiterAllChannelsTo(
                                    DynamicsProcessing.Limiter(true, true, 0, 1.0f, 60.0f, 4.0f, -1.0f, 0.0f)
                                )
                            }
                            diagParts.add("DP:OK($currentDpTier)")
                            diagParts.add("IG:${targetGainDb.toInt()}dB")
                        }
                        else -> {
                            // Default: POSTGAIN via Limiter.postGain (paling reliable untuk -dB di HyperOS 3)
                            releaseEqualizerFallback()
                            if (currentDpTier == "FULL_DP") {
                                dp.setInputGainAllChannelsTo(0f)
                                dp.setLimiterAllChannelsTo(
                                    DynamicsProcessing.Limiter(true, true, 0, 1.0f, 60.0f, 4.0f, -1.0f, targetGainDb)
                                )
                                diagParts.add("DP:OK(Full)")
                                diagParts.add("PG:${targetGainDb.toInt()}dB")
                            } else {
                                dp.setInputGainAllChannelsTo(targetGainDb)
                                diagParts.add("DP:OK($currentDpTier)")
                                diagParts.add("IG:${targetGainDb.toInt()}dB")
                            }
                        }
                    }
                } else {
                    // Normal (0 dB) atau Boost (+dB) -> identik dengan v2.4
                    releaseEqualizerFallback()
                    dp.setInputGainAllChannelsTo(targetGainDb)
                    if (currentDpTier == "FULL_DP") {
                        dp.setLimiterAllChannelsTo(
                            DynamicsProcessing.Limiter(true, true, 0, 1.0f, 60.0f, 4.0f, -1.0f, 0.0f)
                        )
                        diagParts.add("DP:OK(Full)")
                        if (targetGainDb > 0f) diagParts.add("IG:+${targetGainDb.toInt()}dB")
                    } else {
                        diagParts.add("DP:OK($currentDpTier)")
                    }
                }

                if (currentDpTier == "FULL_DP") {
                    val gain120 = if (bassActive) (bassPct * 10f) / 100f else 0f
                    val gain250 = if (bassActive) (bassPct * 5f) / 100f else 0f
                    dp.setPreEqBandAllChannelsTo(0, DynamicsProcessing.EqBand(bassActive, 120f, gain120))
                    dp.setPreEqBandAllChannelsTo(1, DynamicsProcessing.EqBand(bassActive, 250f, gain250))
                    releaseBassBoostFallback()
                } else {
                    val bbOk = applyBassBoostFallback(bassActive, bassPct)
                    if (bassActive) diagParts.add(if (bbOk) "BB:OK" else "BB:FAIL")
                }

                dp.enabled = true
                engineMode = if (currentDpTier == "FULL_DP") "FULL_DP" else "SAFE_DP"
                lastError = null
                diagSummary = diagParts.joinToString(" • ")
                return
            } catch (e: Exception) {
                diagParts.add("DPApply:${shortErr(e)}")
                releaseDynamicsProcessing()
            }
        }

        // 2. Fallback Engine jika DP diblokir HAL
        var leOk = false
        var eqOk = false
        var leStatus = "LE:SKIP"
        if (targetGainDb > 0f) {
            releaseEqualizerFallback()
            try {
                if (loudnessEnhancer == null) {
                    loudnessEnhancer = LoudnessEnhancer(0)
                }
                val gainMb = (targetGainDb * 100f).toInt().coerceIn(0, 1200)
                loudnessEnhancer?.setTargetGain(gainMb)
                loudnessEnhancer?.enabled = true
                leOk = true
                leStatus = "LE:OK(+${targetGainDb.toInt()}dB)"
            } catch (e: Exception) {
                leStatus = "LE:${shortErr(e)}"
                releaseLoudnessFallback()
            }
        } else if (targetGainDb < 0f) {
            releaseLoudnessFallback()
            val eqLabel = applyEqualizerCutFallback(targetGainDb)
            eqOk = eqLabel.startsWith("EQ:") && !eqLabel.contains("FAIL") && !eqLabel.contains("Err")
            leStatus = eqLabel
        } else {
            releaseLoudnessFallback()
            releaseEqualizerFallback()
        }
        diagParts.add(leStatus)

        var bbOk = false
        if (bassActive) {
            bbOk = applyBassBoostFallback(true, bassPct)
            diagParts.add(if (bbOk) "BB:OK($bassPct%)" else "BB:FAIL")
        } else {
            releaseBassBoostFallback()
        }

        diagSummary = diagParts.joinToString(" • ")
        if (leOk || eqOk || bbOk) {
            engineMode = "LE_FALLBACK"
            lastError = null
        } else {
            engineMode = "ERROR"
            lastError = diagSummary
        }
    }

    private fun applyEqualizerCutFallback(targetGainDb: Float): String {
        return try {
            if (equalizer == null) {
                equalizer = Equalizer(0, 0)
            }
            val eq = equalizer ?: return "EQ:FAIL"
            val range = eq.bandLevelRange
            val minMb = range[0].toInt() // biasanya -1500 mB (-15 dB)
            val bands = eq.numberOfBands.toInt()
            // Map -30..0 dB secara proporsional ke minMb..0 mB
            val ratio = (targetGainDb / VolumePrefs.MIN_DB.toFloat()).coerceIn(0f, 1f)
            val levelMb = (minMb * ratio).toInt().coerceIn(minMb, 0).toShort()
            for (b in 0 until bands) {
                eq.setBandLevel(b.toShort(), levelMb)
            }
            eq.enabled = true
            val actualDb = levelMb / 100
            "EQ:${actualDb}dB(${bands}b)"
        } catch (e: Exception) {
            releaseEqualizerFallback()
            "EQ:${shortErr(e)}"
        }
    }

    private fun releaseEqualizerFallback() {
        try {
            equalizer?.enabled = false
            equalizer?.release()
        } catch (_: Exception) {
        } finally {
            equalizer = null
        }
    }

    private fun applyBassBoostFallback(bassActive: Boolean, bassPct: Int): Boolean {
        if (!bassActive) {
            releaseBassBoostFallback()
            return false
        }
        return try {
            if (bassBoost == null) {
                bassBoost = BassBoost(0, 0)
            }
            val strength = ((bassPct * 1000) / 100).coerceIn(0, 1000).toShort()
            bassBoost?.setStrength(strength)
            bassBoost?.enabled = true
            true
        } catch (_: Exception) {
            releaseBassBoostFallback()
            false
        }
    }

    private fun releaseLoudnessFallback() {
        try {
            loudnessEnhancer?.enabled = false
            loudnessEnhancer?.release()
        } catch (_: Exception) {
        } finally {
            loudnessEnhancer = null
        }
    }

    private fun releaseBassBoostFallback() {
        try {
            bassBoost?.enabled = false
            bassBoost?.release()
        } catch (_: Exception) {
        } finally {
            bassBoost = null
        }
    }

    private fun releaseDynamicsProcessing() {
        try {
            dynamicsProcessing?.enabled = false
            dynamicsProcessing?.release()
        } catch (_: Exception) {
        } finally {
            dynamicsProcessing = null
            currentDpTier = "NONE"
        }
    }

    private fun releaseAllEffects() {
        releaseDynamicsProcessing()
        releaseEqualizerFallback()
        releaseLoudnessFallback()
        releaseBassBoostFallback()
    }

    private fun showBubbleIfPermitted() {
        if (!Settings.canDrawOverlays(this)) return
        if (overlayView != null) {
            syncOverlayUi()
            return
        }

        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        overlayView = LayoutInflater.from(this).inflate(R.layout.overlay_bubble, null)

        val layoutFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        overlayParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutFlag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 320
        }

        setupOverlayInteractions(overlayView!!)
        windowManager?.addView(overlayView, overlayParams)
        syncOverlayUi()
    }

    private fun removeBubble() {
        overlayView?.let { windowManager?.removeView(it) }
        overlayView = null
    }

    private fun setupOverlayInteractions(view: View) {
        val dragHandle = view.findViewById<TextView>(R.id.btnDragHandle)
        val btnDown = view.findViewById<TextView>(R.id.btnVolDown)
        val btnUp = view.findViewById<TextView>(R.id.btnVolUp)
        val btnPower = view.findViewById<TextView>(R.id.btnTogglePower)

        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f

        dragHandle.setOnTouchListener { _, event ->
            val params = overlayParams ?: return@setOnTouchListener false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initialX + (event.rawX - touchX).toInt()
                    params.y = initialY + (event.rawY - touchY).toInt()
                    try {
                        windowManager?.updateViewLayout(view, params)
                    } catch (_: Exception) {}
                    true
                }
                else -> false
            }
        }

        fun stepVolume(delta: Int) {
            val currentDb = if (VolumePrefs.isBoostEnabled(this) && VolumePrefs.getBoostPct(this) > 0) {
                (VolumePrefs.getBoostPct(this) * 12) / 100
            } else {
                VolumePrefs.getGainDb(this)
            }
            val next = (currentDb + delta).coerceIn(VolumePrefs.MIN_DB, 12)
            if (next > 0) {
                VolumePrefs.setEnabled(this, false)
                VolumePrefs.setBoostEnabled(this, true)
                VolumePrefs.setBoostPct(this, ((next * 100) / 12).coerceIn(0, 100))
            } else if (next < 0) {
                VolumePrefs.setBoostEnabled(this, false)
                VolumePrefs.setEnabled(this, true)
                VolumePrefs.setGainDb(this, next)
            } else {
                VolumePrefs.setEnabled(this, false)
                VolumePrefs.setBoostEnabled(this, false)
                VolumePrefs.setGainDb(this, 0)
            }
            applyAllAudioEffects()
            syncOverlayUi()
            updateNotification()
            notifyUi()
        }

        btnDown.setOnClickListener { stepVolume(-2) }
        btnUp.setOnClickListener { stepVolume(+2) }
        btnPower.setOnClickListener {
            val anyOn = VolumePrefs.isEnabled(this) || VolumePrefs.isBoostEnabled(this)
            if (anyOn) {
                VolumePrefs.setEnabled(this, false)
                VolumePrefs.setBoostEnabled(this, false)
            } else {
                VolumePrefs.setEnabled(this, VolumePrefs.getGainDb(this) != 0)
            }
            applyAllAudioEffects()
            syncOverlayUi()
            updateNotification()
            notifyUi()
        }
    }

    private fun dpToPx(dp: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, resources.displayMetrics).toInt()

    private fun syncOverlayUi() {
        val view = overlayView ?: return
        val enabled = VolumePrefs.isEnabled(this)
        val db = VolumePrefs.getGainDb(this)
        val boostOn = VolumePrefs.isBoostEnabled(this) && VolumePrefs.getBoostPct(this) > 0
        val boostPct = VolumePrefs.getBoostPct(this)
        val alphaPct = VolumePrefs.getOverlayAlpha(this)
        val scale = VolumePrefs.getOverlayScale(this) / 100f

        view.alpha = alphaPct / 100f

        val dragHandle = view.findViewById<TextView>(R.id.btnDragHandle)
        val btnDown = view.findViewById<TextView>(R.id.btnVolDown)
        val btnUp = view.findViewById<TextView>(R.id.btnVolUp)
        val btnPower = view.findViewById<TextView>(R.id.btnTogglePower)

        dragHandle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f * scale)

        val btnSize = dpToPx(28f * scale)
        btnDown.layoutParams = btnDown.layoutParams.apply { width = btnSize; height = btnSize }
        btnDown.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f * scale)

        btnUp.layoutParams = btnUp.layoutParams.apply { width = btnSize; height = btnSize }
        btnUp.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f * scale)

        when {
            boostOn -> {
                btnPower.text = "+${(boostPct * 12) / 100}dB"
                btnPower.setTextColor(0xFFFBBF24.toInt())
            }
            enabled && db != 0 -> {
                btnPower.text = "$db dB"
                btnPower.setTextColor(0xFF38BDF8.toInt())
            }
            else -> {
                btnPower.text = "OFF"
                btnPower.setTextColor(0xFF94A3B8.toInt())
            }
        }
        btnPower.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f * scale)

        overlayParams?.let {
            try {
                windowManager?.updateViewLayout(view, it)
            } catch (_: Exception) {}
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "TG-V Volume Service", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val statusText = if (diagSummary.isNotEmpty()) diagSummary else "Standby (Volume Normal)"
        val pending = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("TG-V v2.5")
            .setContentText(statusText)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentIntent(pending)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification() {
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification())
    }

    override fun onDestroy() {
        releaseAllEffects()
        removeBubble()
        super.onDestroy()
    }
}
