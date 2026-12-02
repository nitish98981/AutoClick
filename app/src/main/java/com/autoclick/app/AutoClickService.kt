package com.autoclick.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlin.math.abs

class AutoClickService : AccessibilityService() {

    // Jin buttons par click karna hai (lowercase me likho)
    private val targets = listOf("claim", "get", "back")
    private var lastClick = 0L

    companion object {
        // ScreenCaptureService bhi ye dono use karti hai
        @Volatile
        var paused = false

        @Volatile
        var instance: AutoClickService? = null
    }

    private var wm: WindowManager? = null
    private var overlay: ControlView? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        showOverlay()
    }

    /** Screen par (x, y) jagah tap karo (icon detection ke liye) */
    fun tapAt(x: Float, y: Float) {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0, 60)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (paused) return // pause hai to kuch mat karo

        val now = System.currentTimeMillis()
        if (now - lastClick < 1500) return
        val root = rootInActiveWindow ?: return

        for (t in targets) {
            val nodes = root.findAccessibilityNodeInfosByText(t)
            for (n in nodes) {
                val txt = (n.text ?: n.contentDescription)
                    ?.toString()?.trim()?.lowercase()
                if (txt == t) {
                    if (clickNode(n)) {
                        lastClick = now
                        return
                    }
                }
            }
        }
    }

    private fun clickNode(node: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = node
        while (cur != null) {
            if (cur.isClickable) {
                return cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            cur = cur.parent
        }
        return false
    }

    // ---------- Floating Play/Pause button ----------

    private fun showOverlay() {
        if (overlay != null) return
        val manager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        wm = manager

        val size = (56 * resources.displayMetrics.density).toInt()
        val view = ControlView(this)

        val lp = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        lp.x = 16
        lp.y = 400

        view.setOnTouchListener(object : View.OnTouchListener {
            var startX = 0
            var startY = 0
            var touchX = 0f
            var touchY = 0f
            var moved = false

            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = lp.x
                        startY = lp.y
                        touchX = e.rawX
                        touchY = e.rawY
                        moved = false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = e.rawX - touchX
                        val dy = e.rawY - touchY
                        if (abs(dx) > 10 || abs(dy) > 10) moved = true
                        if (moved) {
                            lp.x = startX + dx.toInt()
                            lp.y = startY + dy.toInt()
                            manager.updateViewLayout(v, lp)
                        }
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!moved) {
                            paused = !paused
                            view.setPaused(paused)
                        }
                    }
                }
                return true
            }
        })

        manager.addView(view, lp)
        overlay = view
    }

    private fun removeOverlay() {
        overlay?.let { wm?.removeView(it) }
        overlay = null
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        instance = null
        removeOverlay()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        removeOverlay()
        super.onDestroy()
    }

    override fun onInterrupt() {}
}

// Green circle + pause bars = chal raha hai. Red circle + play triangle = paused.
private class ControlView(ctx: Context) : View(ctx) {
    private var paused = false
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

    fun setPaused(p: Boolean) {
        paused = p
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        bg.color = if (paused) Color.parseColor("#D32F2F") else Color.parseColor("#2E7D32")
        bg.alpha = 220
        c.drawCircle(w / 2, h / 2, w / 2, bg)

        if (paused) {
            val tri = Path().apply {
                moveTo(w * 0.38f, h * 0.28f)
                lineTo(w * 0.38f, h * 0.72f)
                lineTo(w * 0.74f, h * 0.50f)
                close()
            }
            c.drawPath(tri, fg)
        } else {
            c.drawRect(w * 0.32f, h * 0.28f, w * 0.45f, h * 0.72f, fg)
            c.drawRect(w * 0.55f, h * 0.28f, w * 0.68f, h * 0.72f, fg)
        }
    }
}
