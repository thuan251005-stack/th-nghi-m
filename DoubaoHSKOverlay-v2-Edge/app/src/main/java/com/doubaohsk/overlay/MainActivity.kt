package com.doubaohsk.overlay

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var tvOverlayStatus: TextView
    private lateinit var tvAccessibilityStatus: TextView
    private lateinit var tvKeyStatus: TextView
    private lateinit var btnToggleOverlay: Button
    private lateinit var etApiKey: EditText
    private lateinit var etTargetPackage: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvOverlayStatus = findViewById(R.id.tvOverlayStatus)
        tvAccessibilityStatus = findViewById(R.id.tvAccessibilityStatus)
        tvKeyStatus = findViewById(R.id.tvKeyStatus)
        btnToggleOverlay = findViewById(R.id.btnToggleOverlay)
        etApiKey = findViewById(R.id.etApiKey)
        etTargetPackage = findViewById(R.id.etTargetPackage)

        etApiKey.setText(AppPrefs.getApiKey(this))
        etTargetPackage.setText(AppPrefs.getTargetPackage(this))

        requestNotificationPermissionIfNeeded()

        findViewById<Button>(R.id.btnGrantOverlay).setOnClickListener {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        }

        findViewById<Button>(R.id.btnGrantAccessibility).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        findViewById<Button>(R.id.btnSaveSettings).setOnClickListener {
            AppPrefs.setApiKey(this, etApiKey.text.toString())
            AppPrefs.setTargetPackage(this, etTargetPackage.text.toString())
            etApiKey.setText(AppPrefs.getApiKey(this))
            refreshStatuses()
            val count = AppPrefs.getApiKeys(this).size
            Toast.makeText(this, "Đã lưu $count API Key!", Toast.LENGTH_SHORT).show()
        }

        btnToggleOverlay.setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Hãy cấp quyền Hiển thị trên ứng dụng khác trước", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (FloatingOverlayService.isRunning) {
                stopService(Intent(this, FloatingOverlayService::class.java).apply {
                    action = FloatingOverlayService.ACTION_STOP
                })
                btnToggleOverlay.text = "Bật cửa sổ nổi (Overlay)"
            } else {
                val intent = Intent(this, FloatingOverlayService::class.java).apply {
                    action = FloatingOverlayService.ACTION_START
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(intent)
                } else {
                    startService(intent)
                }
                btnToggleOverlay.text = "Tắt cửa sổ nổi (Overlay)"
            }
        }

        findViewById<Button>(R.id.btnOpenPromptWeb).setOnClickListener {
            startActivity(Intent(this, PromptActivity::class.java))
        }
    }

    override fun onResume() {
        super.onResume()
        refreshStatuses()
    }

    private fun refreshStatuses() {
        val overlayOk = Settings.canDrawOverlays(this)
        tvOverlayStatus.text = "Overlay (Hiển thị trên ứng dụng khác): " +
            if (overlayOk) "ĐÃ CẤP ✓" else "Chưa cấp"

        val accessOk = isAccessibilityEnabled()
        tvAccessibilityStatus.text = "Accessibility (Đọc text Live Doubao): " +
            if (accessOk) "ĐÃ BẬT ✓" else "Chưa bật"

        val keys = AppPrefs.getApiKeys(this)
        tvKeyStatus.text = if (keys.isEmpty()) {
            "Chưa có API Key (có thể dán nhiều key để tự xoay vòng)"
        } else {
            val active = AppPrefs.getActiveKeyIndex(this) + 1
            "Đã lưu ${keys.size} API Key · đang dùng key #$active (tự xoay vòng khi lỗi/hết quota)"
        }

        btnToggleOverlay.text = if (FloatingOverlayService.isRunning) {
            "Tắt cửa sổ nổi (Overlay)"
        } else {
            "Bật cửa sổ nổi (Overlay)"
        }
    }

    private fun isAccessibilityEnabled(): Boolean {
        val enabled = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabled.contains("$packageName/${DoubaoAccessibilityService::class.java.name}")
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    101
                )
            }
        }
    }
}
