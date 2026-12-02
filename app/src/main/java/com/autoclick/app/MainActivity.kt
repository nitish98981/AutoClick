package com.autoclick.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private val reqCapture = 1001

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        root.addView(TextView(this).apply {
            text = "Step 1: Accessibility ON karo (Claim / Get / Back + tap ke liye zaroori)"
        })
        root.addView(Button(this).apply {
            text = "Accessibility Settings kholo"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        })

        root.addView(TextView(this).apply {
            text = "\nStep 2: Icon detection (Close X / Skip / Collect)"
        })
        root.addView(Button(this).apply {
            text = "Icon detection START"
            setOnClickListener {
                val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                startActivityForResult(mpm.createScreenCaptureIntent(), reqCapture)
            }
        })
        root.addView(Button(this).apply {
            text = "Icon detection STOP"
            setOnClickListener {
                startService(
                    Intent(this@MainActivity, ScreenCaptureService::class.java)
                        .setAction(ScreenCaptureService.ACTION_STOP)
                )
            }
        })

        root.addView(TextView(this).apply {
            text = "\nFloating button hata diya? Wapas laao:"
        })
        root.addView(Button(this).apply {
            text = "Floating button dikhao"
            setOnClickListener {
                val svc = AutoClickService.instance
                if (svc == null) {
                    Toast.makeText(this@MainActivity, "Pehle Accessibility ON karo", Toast.LENGTH_SHORT).show()
                } else {
                    svc.showOverlay()
                }
            }
        })

        setContentView(root)
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == reqCapture && resultCode == RESULT_OK && data != null) {
            val i = Intent(this, ScreenCaptureService::class.java)
                .putExtra(ScreenCaptureService.EXTRA_CODE, resultCode)
                .putExtra(ScreenCaptureService.EXTRA_DATA, data)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
        }
    }
}
