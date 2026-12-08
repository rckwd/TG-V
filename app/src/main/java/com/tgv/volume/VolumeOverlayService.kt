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
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.core.app.NotificationCompat
import kotlin.math.abs

class VolumeOverlayService : Service() {

    companion object {
        const val CHANNEL_ID = "tgv_volume_channel"
        const val NOTIF_ID = 101
        const val ACTION_UPDATE = "com.tgv.volume.ACTION_UPDATE"
        const val ACTION_SHOW_BUBBLE = "com.tgv.volume.ACTION_SHOW_BUBBLE"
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
            ACTION_SHOW_BUBBLE -> showBubbleIfPermitted()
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

        // Geser dari ikon titik-titik atau angka dB; ketuk angka dB untuk ON/OFF cepat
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

    private fun syncOverlayUi() {
        val view = overlayView ?: return
        val enabled = VolumePrefs.isEnabled(this)
        val db = VolumePrefs.getGainDb(this)
        val tvDb = view.findViewById<TextView>(R.id.tvBubbleDb)
        tvDb.text = if (enabled) "${db}dB" else "OFF"
        tvDb.setTextColor(if (enabled) 0xFF38BDF8.toInt() else 0xFF94A3B8.toInt())
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "TG-V Volume Service",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val enabled = VolumePrefs.isEnabled(this)
        val db = VolumePrefs.getGainDb(this)
        val text = if (enabled) "Aktif: $db dB (di bawah standar HP)" else "Standby (Nonaktif)"

        val openIntent = Intent(this, MainActivity::class.java)
        val pending = PendingIntent.getActivity(
            this, 0, openIntent,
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
        overlayView?.let { windowManager?.removeView(it) }
        overlayView = null
        super.onDestroy()
    }
}
