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
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.core.app.NotificationCompat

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
            ACTION_SHOW_BUBBLE -> {
                showBubbleIfPermitted()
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
                // Session 0 = global output mix (seluruh suara media/aplikasi HP)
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
        if (!android.provider.Settings.canDrawOverlays(this)) return
        if (overlayView != null) {
            syncOverlayUi()
            return
        }

        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val inflater = LayoutInflater.from(this)
        overlayView = inflater.inflate(R.layout.overlay_bubble, null)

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
            x = 40
            y = 320
        }

        setupOverlayInteractions(overlayView!!)
        windowManager?.addView(overlayView, overlayParams)
        syncOverlayUi()
    }

    private fun setupOverlayInteractions(view: View) {
        val collapsed = view.findViewById<LinearLayout>(R.id.bubbleCollapsed)
        val expanded = view.findViewById<LinearLayout>(R.id.bubbleExpanded)
        val btnClose = view.findViewById<TextView>(R.id.btnClosePanel)
        val switchActive = view.findViewById<SwitchCompat>(R.id.switchOverlayActive)
        val seekDb = view.findViewById<SeekBar>(R.id.seekOverlayDb)

        // Draggable bubble + tap to expand
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var isClick = false

        collapsed.setOnTouchListener { _, event ->
            val params = overlayParams ?: return@setOnTouchListener false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    isClick = true
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    if (kotlin.math.abs(dx) > 10 || kotlin.math.abs(dy) > 10) {
                        isClick = false
                    }
                    params.x = initialX + dx
                    params.y = initialY + dy
                    windowManager?.updateViewLayout(view, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (isClick) {
                        collapsed.visibility = View.GONE
                        expanded.visibility = View.VISIBLE
                        syncOverlayUi()
                    }
                    true
                }
                else -> false
            }
        }

        btnClose.setOnClickListener {
            expanded.visibility = View.GONE
            collapsed.visibility = View.VISIBLE
        }

        switchActive.setOnCheckedChangeListener { _, isChecked ->
            VolumePrefs.setEnabled(this, isChecked)
            applyAudioGain()
            syncOverlayUi()
            updateNotification()
        }

        seekDb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val db = progress - 30 // 0..30 -> -30..0 dB
                    VolumePrefs.setGainDb(this@VolumeOverlayService, db)
                    if (!VolumePrefs.isEnabled(this@VolumeOverlayService)) {
                        VolumePrefs.setEnabled(this@VolumeOverlayService, true)
                    }
                    applyAudioGain()
                    syncOverlayUi()
                    updateNotification()
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        fun setPreset(db: Int) {
            VolumePrefs.setGainDb(this, db)
            VolumePrefs.setEnabled(this, true)
            applyAudioGain()
            syncOverlayUi()
            updateNotification()
        }

        view.findViewById<Button>(R.id.btnOv30).setOnClickListener { setPreset(-30) }
        view.findViewById<Button>(R.id.btnOv20).setOnClickListener { setPreset(-20) }
        view.findViewById<Button>(R.id.btnOv10).setOnClickListener { setPreset(-10) }
        view.findViewById<Button>(R.id.btnOv0).setOnClickListener { setPreset(0) }
    }

    private fun syncOverlayUi() {
        val view = overlayView ?: return
        val enabled = VolumePrefs.isEnabled(this)
        val db = VolumePrefs.getGainDb(this)

        view.findViewById<TextView>(R.id.tvBubbleDb).text = if (enabled) "${db}dB" else "OFF"
        view.findViewById<TextView>(R.id.tvOverlayDb).text = "$db dB"
        view.findViewById<SeekBar>(R.id.seekOverlayDb).progress = db + 30

        val sw = view.findViewById<SwitchCompat>(R.id.switchOverlayActive)
        if (sw.isChecked != enabled) {
            sw.isChecked = enabled
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "TG-V Volume Service",
                NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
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
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_ID, buildNotification())
    }

    override fun onDestroy() {
        releaseDynamicsProcessing()
        overlayView?.let { windowManager?.removeView(it) }
        overlayView = null
        super.onDestroy()
    }
}
