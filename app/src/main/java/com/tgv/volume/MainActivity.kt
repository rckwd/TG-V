package com.tgv.volume

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var switchActive: SwitchCompat
    private lateinit var tvStatus: TextView
    private lateinit var tvDbValue: TextView
    private lateinit var seekDb: SeekBar

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        switchActive = findViewById(R.id.switchActive)
        tvStatus = findViewById(R.id.tvStatus)
        tvDbValue = findViewById(R.id.tvDbValue)
        seekDb = findViewById(R.id.seekDb)

        requestNotifPermissionIfNeeded()
        refreshUi()

        switchActive.setOnCheckedChangeListener { _, isChecked ->
            VolumePrefs.setEnabled(this, isChecked)
            refreshUi()
            startVolumeService(VolumeOverlayService.ACTION_UPDATE)
        }

        seekDb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val db = progress - 30 // 0..30 -> -30..0 dB
                    VolumePrefs.setGainDb(this@MainActivity, db)
                    if (!VolumePrefs.isEnabled(this@MainActivity)) {
                        VolumePrefs.setEnabled(this@MainActivity, true)
                    }
                    refreshUi()
                    startVolumeService(VolumeOverlayService.ACTION_UPDATE)
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        fun applyPreset(db: Int) {
            VolumePrefs.setGainDb(this, db)
            VolumePrefs.setEnabled(this, true)
            refreshUi()
            startVolumeService(VolumeOverlayService.ACTION_UPDATE)
        }

        findViewById<Button>(R.id.btnPreset30).setOnClickListener { applyPreset(-30) }
        findViewById<Button>(R.id.btnPreset20).setOnClickListener { applyPreset(-20) }
        findViewById<Button>(R.id.btnPreset10).setOnClickListener { applyPreset(-10) }
        findViewById<Button>(R.id.btnPreset0).setOnClickListener { applyPreset(0) }

        findViewById<Button>(R.id.btnOverlay).setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(
                    this,
                    "Aktifkan izin 'Tampilkan di atas aplikasi lain' untuk TG-V",
                    Toast.LENGTH_LONG
                ).show()
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
            } else {
                startVolumeService(VolumeOverlayService.ACTION_SHOW_BUBBLE)
                Toast.makeText(this, "Floating bubble TG-V aktif!", Toast.LENGTH_SHORT).show()
            }
        }

        findViewById<Button>(R.id.btnBatterySettings).setOnClickListener {
            try {
                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:$packageName")
                }
                startActivity(intent)
                Toast.makeText(
                    this,
                    "Pilih Penghemat Baterai -> Tanpa pembatasan",
                    Toast.LENGTH_LONG
                ).show()
            } catch (_: Exception) {
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
    }

    private fun refreshUi() {
        val enabled = VolumePrefs.isEnabled(this)
        val db = VolumePrefs.getGainDb(this)

        if (switchActive.isChecked != enabled) {
            switchActive.isChecked = enabled
        }
        tvDbValue.text = "$db dB"
        seekDb.progress = db + 30
        tvStatus.text = if (enabled) {
            "Aktif meredam suara sebesar $db dB"
        } else {
            "Nonaktif (Volume Standar HP)"
        }
    }

    private fun startVolumeService(action: String) {
        val intent = Intent(this, VolumeOverlayService::class.java).apply {
            this.action = action
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }

    private fun requestNotifPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    201
                )
            }
        }
    }
}
