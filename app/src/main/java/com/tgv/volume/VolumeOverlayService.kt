package com.tgv.volume

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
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
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import kotlin.math.abs

class VolumeOverlayService : Service() {

    companion object {
        const val CHANNEL_ID = "tgv_volume_channel"
        const val NOTIF_ID = 101
        const val ACTION_UPDATE = "com.tgv.volume.ACTION_UPDATE"
        const val ACTION_TOGGLE_BUBBLE = "com.tgv.volume.ACTION_TOGGLE_BUBBLE"
    }

    private var dynamicsProcessing: DynamicsProcessing? = null
    private var windowManager: WindowManager? = null
    private var overlayView: View? = null
    private var overlayParams: WindowManager.LayoutParams? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(NOTIF_ID, buildNotification())
        applyAudioGain()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE_BUBBLE -> {
                if (overlayView == null) showBubbleIfPermitted() else removeBubble()
            }
            else -> {
                applyAudioGain()
                syncOverlayUi()
                updateNotification()
            }
        }
        return START_STICKY
    }

    private fun applyAudioGain() {
        val enabled = VolumePrefs.isEnabled(this)
        val db = VolumePrefs.getGainDb(this)

        if (!enabled) {
            releaseDynamicsProcessing()
            return
        }

        try {
            if (dynamicsProcessing == null) {
                val config = DynamicsProcessing.Config.Builder(
                    DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                    1,
                    false, 0,
                    false, 0,
                    false, 0,
                    false
                ).build()
                dynamicsProcessing = DynamicsProcessing(0, 0, config)
            }
            dynamicsProcessing?.setInputGainAllChannelsTo(db.toFloat())
            dynamicsProcessing?.enabled = true
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun releaseDynamicsProcessing() {
        try {
            dynamicsProcessing?.enabled = false
            dynamicsProcessing?.release()
        } catch (_: Exception) {
        } finally {
            dynamicsProcessing = null
        }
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
            y = 300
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
        val tvDb = view.findViewById<TextView>(R.id.tvBubbleDb)
        val btnDown = view.findViewById<TextView>(R.id.btnVolDown)
        val btnUp = view.findViewById<TextView>(R.id.btnVolUp)

        fun attachDrag(target: View, onTap: (() -> Unit)? = null) {
            var initialX = 0
            var initialY = 0
            var touchX = 0f
            var touchY = 0f
            var isClick = false

            target.setOnTouchListener { _, event ->
                val params = overlayParams ?: return@setOnTouchListener false
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        initialX = params.x
                        initialY = params.y
                        touchX = event.rawX
                        touchY = event.rawY
                        isClick = true
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX - touchX).toInt()
                        val dy = (event.rawY - touchY).toInt()
                        if (abs(dx) > 8 || abs(dy) > 8) isClick = false
                        params.x = initialX + dx
                        params.y = initialY + dy
                        windowManager?.updateViewLayout(view, params)
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (isClick) onTap?.invoke()
                        true
                    }
                    else -> false
                }
            }
        }

        attachDrag(dragHandle)
        attachDrag(tvDb) {
            val next = !VolumePrefs.isEnabled(this)
            VolumePrefs.setEnabled(this, next)
            applyAudioGain()
            syncOverlayUi()
            updateNotification()
        }

        fun stepVolume(delta: Int) {
            val current = VolumePrefs.getGainDb(this)
            val nextDb = (current + delta).coerceIn(-30, 0)
            VolumePrefs.setGainDb(this, nextDb)
            VolumePrefs.setEnabled(this, true)
            applyAudioGain()
            syncOverlayUi()
            updateNotification()
        }

        btnDown.setOnClickListener { stepVolume(-2) }
        btnUp.setOnClickListener { stepVolume(+2) }
    }

    private fun dpToPx(dp: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, resources.displayMetrics).toInt()

    private fun syncOverlayUi() {
        val view = overlayView ?: return
        val enabled = VolumePrefs.isEnabled(this)
        val db = VolumePrefs.getGainDb(this)
        val alphaPct = VolumePrefs.getOverlayAlpha(this)
        val scale = VolumePrefs.getOverlayScale(this) / 100f

        // Apply transparency
        view.alpha = alphaPct / 100f

        // Apply dynamic sizing so the hit-box also shrinks/grows cleanly
        val root = view.findViewById<LinearLayout>(R.id.overlayRoot)
        val dragHandle = view.findViewById<TextView>(R.id.btnDragHandle)
        val tvDb = view.findViewById<TextView>(R.id.tvBubbleDb)
        val btnDown = view.findViewById<TextView>(R.id.btnVolDown)
        val btnUp = view.findViewById<TextView>(R.id.btnVolUp)

        val btnSize = dpToPx(30f * scale)
        val dbWidth = dpToPx(46f * scale)

        root.setPadding(dpToPx(6f * scale), dpToPx(4f * scale), dpToPx(6f * scale), dpToPx(4f * scale))

        dragHandle.layoutParams = dragHandle.layoutParams.apply { height = btnSize }
        dragHandle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f * scale)

        btnDown.layoutParams = btnDown.layoutParams.apply { width = btnSize; height = btnSize }
        btnDown.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f * scale)

        btnUp.layoutParams = btnUp.layoutParams.apply { width = btnSize; height = btnSize }
        btnUp.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f * scale)

        tvDb.layoutParams = tvDb.layoutParams.apply { width = dbWidth; height = btnSize }
        tvDb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f * scale)
        tvDb.text = if (enabled) "${db}dB" else "OFF"
        tvDb.setTextColor(if (enabled) 0xFF38BDF8.toInt() else 0xFF94A3B8.toInt())

        overlayParams?.let { windowManager?.updateViewLayout(view, it) }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "TG-V Volume Service", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val enabled = VolumePrefs.isEnabled(this)
        val db = VolumePrefs.getGainDb(this)
        val text = if (enabled) "Aktif: $db dB (di bawah standar HP)" else "Standby (Nonaktif)"

        val pending = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("TG-V — Tong Gandeng Volume")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentIntent(pending)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification() {
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification())
    }

    override fun onDestroy() {
        releaseDynamicsProcessing()
        removeBubble()
        super.onDestroy()
    }
}
