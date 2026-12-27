package com.tgv.volume

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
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

    private lateinit var btnModePostGain: Button
    private lateinit var btnModeInput: Button
    private lateinit var btnModeEq: Button

    private lateinit var switchBoost: SwitchCompat
    private lateinit var tvBoostValue: TextView
    private lateinit var seekBoost: SeekBar

    private lateinit var switchBass: SwitchCompat
    private lateinit var tvBassValue: TextView
    private lateinit var seekBass: SeekBar

    private lateinit var tvAlphaLabel: TextView
    private lateinit var seekAlpha: SeekBar
    private lateinit var tvScaleLabel: TextView
    private lateinit var seekScale: SeekBar

    private var isRefreshing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        switchActive = findViewById(R.id.switchActive)
        tvStatus = findViewById(R.id.tvStatus)
        tvDbValue = findViewById(R.id.tvDbValue)
        seekDb = findViewById(R.id.seekDb)

        btnModePostGain = findViewById(R.id.btnModePostGain)
        btnModeInput = findViewById(R.id.btnModeInput)
        btnModeEq = findViewById(R.id.btnModeEq)

        switchBoost = findViewById(R.id.switchBoost)
        tvBoostValue = findViewById(R.id.tvBoostValue)
        seekBoost = findViewById(R.id.seekBoost)

        switchBass = findViewById(R.id.switchBass)
        tvBassValue = findViewById(R.id.tvBassValue)
        seekBass = findViewById(R.id.seekBass)

        tvAlphaLabel = findViewById(R.id.tvAlphaLabel)
        seekAlpha = findViewById(R.id.seekAlpha)
        tvScaleLabel = findViewById(R.id.tvScaleLabel)
        seekScale = findViewById(R.id.seekScale)

        requestNotifPermissionIfNeeded()
        refreshUi()

        switchActive.setOnCheckedChangeListener { _, isChecked ->
            if (isRefreshing) return@setOnCheckedChangeListener
            if (isChecked) VolumePrefs.setBoostEnabled(this, false)
            VolumePrefs.setEnabled(this, isChecked)
            refreshUi()
            startVolumeService(VolumeOverlayService.ACTION_UPDATE)
        }

        // Quiet gain slider: 0..30 -> -30 dB .. 0 dB
        seekDb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val db = progress + VolumePrefs.MIN_DB
                    VolumePrefs.setGainDb(this@MainActivity, db)
                    if (db != 0) VolumePrefs.setBoostEnabled(this@MainActivity, false)
                    VolumePrefs.setEnabled(this@MainActivity, db != 0)
                    refreshUi()
                    startVolumeService(VolumeOverlayService.ACTION_UPDATE)
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        fun applyQuietPreset(db: Int) {
            VolumePrefs.setGainDb(this, db)
            if (db != 0) VolumePrefs.setBoostEnabled(this, false)
            VolumePrefs.setEnabled(this, db != 0)
            refreshUi()
            startVolumeService(VolumeOverlayService.ACTION_UPDATE)
        }

        findViewById<Button>(R.id.btnPreset30).setOnClickListener { applyQuietPreset(-30) }
        findViewById<Button>(R.id.btnPreset20).setOnClickListener { applyQuietPreset(-20) }
        findViewById<Button>(R.id.btnPreset10).setOnClickListener { applyQuietPreset(-10) }
        findViewById<Button>(R.id.btnPreset0).setOnClickListener { applyQuietPreset(0) }

        fun selectQuietMode(mode: String) {
            VolumePrefs.setQuietMode(this, mode)
            if (VolumePrefs.getGainDb(this) != 0) {
                VolumePrefs.setBoostEnabled(this, false)
                VolumePrefs.setEnabled(this, true)
            }
            refreshUi()
            startVolumeService(VolumeOverlayService.ACTION_UPDATE)
        }

        btnModePostGain.setOnClickListener { selectQuietMode(VolumePrefs.QUIET_MODE_POSTGAIN) }
        btnModeInput.setOnClickListener { selectQuietMode(VolumePrefs.QUIET_MODE_INPUT) }
        btnModeEq.setOnClickListener { selectQuietMode(VolumePrefs.QUIET_MODE_EQ) }

        // Boost Suara (0..100% -> 0..+12 dB)
        switchBoost.setOnCheckedChangeListener { _, isChecked ->
            if (isRefreshing) return@setOnCheckedChangeListener
            if (isChecked) VolumePrefs.setEnabled(this, false)
            VolumePrefs.setBoostEnabled(this, isChecked)
            refreshUi()
            startVolumeService(VolumeOverlayService.ACTION_UPDATE)
        }

        seekBoost.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    VolumePrefs.setBoostPct(this@MainActivity, progress)
                    if (progress > 0) VolumePrefs.setEnabled(this@MainActivity, false)
                    VolumePrefs.setBoostEnabled(this@MainActivity, progress > 0)
                    refreshUi()
                    startVolumeService(VolumeOverlayService.ACTION_UPDATE)
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        fun applyBoostPreset(pct: Int) {
            VolumePrefs.setBoostPct(this, pct)
            if (pct > 0) VolumePrefs.setEnabled(this, false)
            VolumePrefs.setBoostEnabled(this, pct > 0)
            refreshUi()
            startVolumeService(VolumeOverlayService.ACTION_UPDATE)
        }

        findViewById<Button>(R.id.btnBoost0).setOnClickListener { applyBoostPreset(0) }
        findViewById<Button>(R.id.btnBoost25).setOnClickListener { applyBoostPreset(25) }
        findViewById<Button>(R.id.btnBoost50).setOnClickListener { applyBoostPreset(50) }
        findViewById<Button>(R.id.btnBoost100).setOnClickListener { applyBoostPreset(100) }

        // Boost Bass (0..100%)
        switchBass.setOnCheckedChangeListener { _, isChecked ->
            if (isRefreshing) return@setOnCheckedChangeListener
            VolumePrefs.setBassEnabled(this, isChecked)
            refreshUi()
            startVolumeService(VolumeOverlayService.ACTION_UPDATE)
        }

        seekBass.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    VolumePrefs.setBassPct(this@MainActivity, progress)
                    VolumePrefs.setBassEnabled(this@MainActivity, progress > 0)
                    refreshUi()
                    startVolumeService(VolumeOverlayService.ACTION_UPDATE)
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        fun applyBassPreset(pct: Int) {
            VolumePrefs.setBassPct(this, pct)
            VolumePrefs.setBassEnabled(this, pct > 0)
            refreshUi()
            startVolumeService(VolumeOverlayService.ACTION_UPDATE)
        }

        findViewById<Button>(R.id.btnBass0).setOnClickListener { applyBassPreset(0) }
        findViewById<Button>(R.id.btnBass30).setOnClickListener { applyBassPreset(30) }
        findViewById<Button>(R.id.btnBass60).setOnClickListener { applyBassPreset(60) }
        findViewById<Button>(R.id.btnBass100).setOnClickListener { applyBassPreset(100) }

        // Alpha slider: 0..80 -> 20%..100%
        seekAlpha.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val alphaPct = progress + 20
                    VolumePrefs.setOverlayAlpha(this@MainActivity, alphaPct)
                    tvAlphaLabel.text = "Transparansi: $alphaPct%"
                    startVolumeService(VolumeOverlayService.ACTION_UPDATE)
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        // Scale slider: 0..70 -> 60%..130%
        seekScale.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val scalePct = progress + 60
                    VolumePrefs.setOverlayScale(this@MainActivity, scalePct)
                    tvScaleLabel.text = "Ukuran Floating: $scalePct%"
                    startVolumeService(VolumeOverlayService.ACTION_UPDATE)
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        findViewById<Button>(R.id.btnOverlay).setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Aktifkan izin 'Tampilkan di atas aplikasi lain'", Toast.LENGTH_LONG).show()
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            } else {
                startVolumeService(VolumeOverlayService.ACTION_TOGGLE_BUBBLE)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        VolumeOverlayService.onStateUpdated = {
            runOnUiThread { refreshUi() }
        }
        refreshUi()
    }

    override fun onPause() {
        VolumeOverlayService.onStateUpdated = null
        super.onPause()
    }

    private fun styleModeButton(btn: Button, active: Boolean) {
        val bg = if (active) 0xFF0284C7.toInt() else 0xFF0F172A.toInt()
        val fg = if (active) 0xFFF8FAFC.toInt() else 0xFF94A3B8.toInt()
        btn.backgroundTintList = ColorStateList.valueOf(bg)
        btn.setTextColor(fg)
    }

    private fun refreshUi() {
        isRefreshing = true
        try {
            val enabled = VolumePrefs.isEnabled(this)
            val db = VolumePrefs.getGainDb(this)
            val quietMode = VolumePrefs.getQuietMode(this)
            val boostOn = VolumePrefs.isBoostEnabled(this)
            val boostPct = VolumePrefs.getBoostPct(this)
            val bassOn = VolumePrefs.isBassEnabled(this)
            val bassPct = VolumePrefs.getBassPct(this)
            val alphaPct = VolumePrefs.getOverlayAlpha(this)
            val scalePct = VolumePrefs.getOverlayScale(this)

            if (switchActive.isChecked != enabled) switchActive.isChecked = enabled
            if (switchBoost.isChecked != boostOn) switchBoost.isChecked = boostOn
            if (switchBass.isChecked != bassOn) switchBass.isChecked = bassOn

            seekDb.progress = db - VolumePrefs.MIN_DB
            seekBoost.progress = boostPct
            seekBass.progress = bassPct

            styleModeButton(btnModePostGain, quietMode == VolumePrefs.QUIET_MODE_POSTGAIN)
            styleModeButton(btnModeInput, quietMode == VolumePrefs.QUIET_MODE_INPUT)
            styleModeButton(btnModeEq, quietMode == VolumePrefs.QUIET_MODE_EQ)

            val boostDb = (boostPct * 12) / 100
            tvBoostValue.text = if (boostOn && boostPct > 0) "+$boostDb dB ($boostPct%)" else "OFF ($boostPct%)"
            tvBoostValue.setTextColor(if (boostOn && boostPct > 0) 0xFFFBBF24.toInt() else 0xFF94A3B8.toInt())

            tvBassValue.text = if (bassOn && bassPct > 0) "$bassPct%" else "OFF ($bassPct%)"
            tvBassValue.setTextColor(if (bassOn && bassPct > 0) 0xFF34D399.toInt() else 0xFF94A3B8.toInt())

            when {
                boostOn && boostPct > 0 -> {
                    tvDbValue.text = "+$boostDb dB"
                    tvDbValue.setTextColor(0xFFFBBF24.toInt())
                }
                enabled && db != 0 -> {
                    tvDbValue.text = "$db dB"
                    tvDbValue.setTextColor(0xFF38BDF8.toInt())
                }
                else -> {
                    tvDbValue.text = "0 dB"
                    tvDbValue.setTextColor(0xFF94A3B8.toInt())
                }
            }

            val activeParts = mutableListOf<String>()
            if (boostOn && boostPct > 0) activeParts.add("Boost Suara +$boostDb dB")
            else if (enabled && db != 0) activeParts.add("Quiet $db dB")
            if (bassOn && bassPct > 0) activeParts.add("Bass $bassPct%")

            val diag = VolumeOverlayService.diagSummary
            tvStatus.text = when {
                diag.isNotEmpty() -> diag
                activeParts.isNotEmpty() -> "AKTIF • ${activeParts.joinToString(" • ")}"
                else -> "Nonaktif (Volume Standar HP)"
            }

            tvAlphaLabel.text = "Transparansi: $alphaPct%"
            seekAlpha.progress = alphaPct - 20
            tvScaleLabel.text = "Ukuran Floating: $scalePct%"
            seekScale.progress = scalePct - 60
        } finally {
            isRefreshing = false
        }
    }

    private fun startVolumeService(action: String) {
        val intent = Intent(this, VolumeOverlayService::class.java).apply { this.action = action }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
        tvStatus.postDelayed({ refreshUi() }, 180)
    }

    private fun requestNotifPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 201)
        }
    }
}
