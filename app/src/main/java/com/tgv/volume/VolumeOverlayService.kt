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
        var engineMode: String = "STANDBY" // FULL_DP, SAFE_DP, STANDBY, ERROR
        var bassFallbackActive: Boolean = false
        var onStateUpdated: (() -> Unit)? = null
    }

    private var dynamicsProcessing: DynamicsProcessing? = null
    private var currentDpTier: String = "NONE" // FULL_DP or SAFE_DP
    private var bassBoost: BassBoost? = null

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

    /**
     * Multi-tier DynamicsProcessing engine:
     * - Tier 1 (FULL_DP): PreEQ (120Hz/250Hz untuk Bass) + Limiter (anti-pecah saat Boost)
     * - Tier 2 (SAFE_DP): Config minimal PERSIS seperti v1.0 yang terbukti jalan di Redmi 13
     *   (tanpa PreEQ/Limiter), sehingga Quiet -30 dB & Boost +12 dB tetap aman meskipun
     *   HyperOS menolak Full DP dengan Error -3.
     */
    private fun applyAllAudioEffects() {
        val quietEnabled = VolumePrefs.isEnabled(this)
        val quietDb = VolumePrefs.getGainDb(this).coerceIn(VolumePrefs.MIN_DB, VolumePrefs.MAX_DB)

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
            bassFallbackActive = false
            return
        }

        // Pastikan engine DynamicsProcessing siap (Tier 1 -> fallback Tier 2 v1.0)
        if (dynamicsProcessing == null) {
            var fullErr: Exception? = null
            try {
                val configFull = DynamicsProcessing.Config.Builder(
                    DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                    1,
                    true, 2,   // preEq: Band 0 (120Hz), Band 1 (250Hz)
                    false, 0,  // mbc off
                    false, 0,  // postEq off
                    true       // limiter on
                ).build()
                val dp = DynamicsProcessing(0, 0, configFull)
                dp.setPreEqBandByChannelIndex(0, 0, DynamicsProcessing.EqBand(true, 120f, 0f))
                dp.setPreEqBandByChannelIndex(0, 1, DynamicsProcessing.EqBand(true, 250f, 0f))
                dp.setLimiterByChannelIndex(
                    0,
                    DynamicsProcessing.Limiter(
                        true, true, 0,
                        1.0f, 60.0f, 4.0f, -1.0f, 0.0f
                    )
                )
                dynamicsProcessing = dp
                currentDpTier = "FULL_DP"
                releaseBassBoostFallback()
            } catch (e: Exception) {
                fullErr = e
                releaseDynamicsProcessing()
            }

            if (dynamicsProcessing == null) {
                // Fallback Tier 2: PERSIS config TG-V v1.0 (terbukti jalan di Redmi 13 / HyperOS 3)
                try {
                    val configSafe = DynamicsProcessing.Config.Builder(
                        DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                        1,
                        false, 0,
                        false, 0,
                        false, 0,
                        false
                    ).build()
                    dynamicsProcessing = DynamicsProcessing(0, 0, configSafe)
                    currentDpTier = "SAFE_DP"
                } catch (e2: Exception) {
                    releaseDynamicsProcessing()
                    releaseBassBoostFallback()
                    currentDpTier = "NONE"
                    engineMode = "ERROR"
                    lastError = e2.message ?: fullErr?.message ?: e2.javaClass.simpleName
                    return
                }
            }
        }

        // Terapkan gain & bass
        try {
            dynamicsProcessing?.setInputGainAllChannelsTo(targetGainDb)

            if (currentDpTier == "FULL_DP") {
                val gain120 = if (bassActive) (bassPct * 10f) / 100f else 0f
                val gain250 = if (bassActive) (bassPct * 5f) / 100f else 0f
                dynamicsProcessing?.setPreEqBandAllChannelsTo(
                    0, DynamicsProcessing.EqBand(bassActive, 120f, gain120)
                )
                dynamicsProcessing?.setPreEqBandAllChannelsTo(
                    1, DynamicsProcessing.EqBand(bassActive, 250f, gain250)
                )
                releaseBassBoostFallback()
                bassFallbackActive = false
            } else {
                // SAFE_DP (v1.0): coba BassBoost opsional secara terpisah tanpa mengganggu DP
                applyBassBoostFallback(bassActive, bassPct)
            }

            dynamicsProcessing?.enabled = true
            lastError = null
            engineMode = currentDpTier
        } catch (e: Exception) {
            e.printStackTrace()
            lastError = e.message ?: e.javaClass.simpleName
            engineMode = "ERROR"
            releaseAllEffects()
        }
    }

    private fun applyBassBoostFallback(bassActive: Boolean, bassPct: Int) {
        if (!bassActive) {
            releaseBassBoostFallback()
            bassFallbackActive = false
            return
        }
        try {
            if (bassBoost == null) {
                bassBoost = BassBoost(0, 0)
            }
            val strength = ((bassPct * 1000) / 100).coerceIn(0, 1000).toShort()
            bassBoost?.setStrength(strength)
            bassBoost?.enabled = true
            bassFallbackActive = true
        } catch (_: Exception) {
            releaseBassBoostFallback()
            bassFallbackActive = false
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
        val parts = mutableListOf<String>()
        val quietOn = VolumePrefs.isEnabled(this) && VolumePrefs.getGainDb(this) != 0
        val boostOn = VolumePrefs.isBoostEnabled(this) && VolumePrefs.getBoostPct(this) > 0
        val bassOn = VolumePrefs.isBassEnabled(this) && VolumePrefs.getBassPct(this) > 0

        if (boostOn) {
            val pct = VolumePrefs.getBoostPct(this)
            parts.add("Boost +${(pct * 12) / 100} dB")
        } else if (quietOn) {
            parts.add("Quiet ${VolumePrefs.getGainDb(this)} dB")
        }
        if (bassOn) {
            parts.add("Bass ${VolumePrefs.getBassPct(this)}%")
        }
        val err = lastError
        val statusText = when {
            err != null -> "Error DP: $err"
            parts.isNotEmpty() && engineMode == "SAFE_DP" -> "Aman v1.0: ${parts.joinToString(" • ")}"
            parts.isNotEmpty() -> "Aktif: ${parts.joinToString(" • ")}"
            else -> "Standby (Volume Normal)"
        }

        val pending = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("TG-V v2.2 (Safe DP)")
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
