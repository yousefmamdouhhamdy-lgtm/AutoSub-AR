package com.autosub.ar

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private val OVERLAY_PERMISSION_REQ = 1001
    private val SCREEN_CAPTURE_REQ = 1002
    private lateinit var projectionManager: MediaProjectionManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        projectionManager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 80, 48, 48)
        }

        val title = TextView(this).apply {
            text = "AutoSub AR"
            textSize = 24f
            setPadding(0, 0, 0, 40)
        }

        val startBtn = Button(this).apply {
            text = "تشغيل الترجمة الفورية"
            setOnClickListener { checkPermissionsAndStart() }
        }

        val stopBtn = Button(this).apply {
            text = "إيقاف الخدمة"
            setOnClickListener {
                stopService(Intent(this@MainActivity, SubtitleService::class.java))
                Toast.makeText(this@MainActivity, "تم إيقاف الترجمة", Toast.LENGTH_SHORT).show()
            }
        }

        layout.addView(title)
        layout.addView(startBtn)
        layout.addView(stopBtn)
        setContentView(layout)
    }

    private fun checkPermissionsAndStart() {
        if (!Settings.canDrawOverlays(this)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivityForResult(intent, OVERLAY_PERMISSION_REQ)
            return
        }
        startActivityForResult(projectionManager.createScreenCaptureIntent(), SCREEN_CAPTURE_REQ)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == SCREEN_CAPTURE_REQ && resultCode == Activity.RESULT_OK && data != null) {
            val serviceIntent = Intent(this, SubtitleService::class.java).apply {
                putExtra("RESULT_CODE", resultCode)
                putExtra("DATA", data)
            }
            startForegroundService(serviceIntent)
            Toast.makeText(this, "تم التشغيل — افتح أي فيديو الآن", Toast.LENGTH_SHORT).show()
            finish()
        }
    }
}
