package com.autoclick.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlin.math.abs
import kotlin.math.sqrt

class AutoClickService : AccessibilityService() {

    // Jin text buttons par click karna hai (lowercase me likho)
    private val targets = listOf("claim", "get", "back")
    private var lastClick = 0L

    companion object {
        // ScreenCaptureService bhi ye dono use karti hai
        @Volatile
        var paused = false

        @Volatile
        var instance: AutoClickService? = null

        private const val POLL_MS = 700L       // har 0.7 sec text buttons check
        private const val CLICK_GAP_MS = 1200L // do text clicks ke beech gap
        private const val NEAR_DP = 70f        // X ke kitna paas chhodne par hat jaye
        private const val PREFS = "autoclick"
        private const val KEY_HIDDEN = "icon_hidden"
    }

    private val main = Handler(Looper.getMainLooper())

    // Text scan alag thread par: main thread (button / touch) kabhi atakta nahi
    private var scanThread: HandlerThread? = null
    private var scanHandler: Handler? = null

    private val poller = object : Runnable {
        override fun run() {
            try {
                scanTexts()
            } catch (t: Throwable) {
            }
            main.post { overlay?.setDetecting(ScreenCaptureService.running) }
            scanHandler?.postDelayed(this, POLL_MS)
        }
    }

    private var wm: WindowManager? = null
    private var overlay: ControlView? = null
    private var target: TargetView? = null

    private fun prefs() = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun setHidden(h: Boolean) = prefs().edit().putBoolean(KEY_HIDDEN, h).apply()
    private fun isHidden() = prefs().getBoolean(KEY_HIDDEN, false)

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        // Agar tumne X se button hata diya tha, to restart ke baad bhi wapas nahi aayega
        if (!isHidden()) attachOverlay()

        if (scanThread == null) {
            scanThread = HandlerThread("text-scan").also { it.start() }
            scanHandler = Handler(scanThread!!.looper)
        }
        scanHandler?.removeCallbacks(poller)
        scanHandler?.postDelayed(poller, POLL_MS)
    }

    /** Screen par (x, y) jagah tap karo (icon detection ke liye) */
    fun tapAt(x: Float, y: Float) {
        main.post {
            try {
                val path = Path().apply { moveTo(x, y) }
                val stroke = GestureDescription.StrokeDescription(path, 0, 60)
                dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
            } catch (e: Exception) {
            }
        }
    }

    // Har event par scan nahi karte (isse phone atakta tha). Poller har 0.7 sec khud dekhta hai.
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    private fun scanTexts() {
        if (paused) return // pause hai to kuch mat karo

        val now = System.currentTimeMillis()
        if (now - lastClick < CLICK_GAP_MS) return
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

    /** Floating button wapas dikhao (MainActivity ke button se) */
    fun showOverlay() {
        setHidden(false)
        attachOverlay()
    }

    private fun attachOverlay() {
        if (overlay != null) return
        val manager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        wm = manager

        val size = (56 * resources.displayMetrics.density).toInt()
        val view = ControlView(this)
        view.setPaused(paused)
        view.setDetecting(ScreenCaptureService.running)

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
                            if (target == null) showTarget()
                            lp.x = startX + dx.toInt()
                            lp.y = startY + dy.toInt()
                            manager.updateViewLayout(v, lp)
                            target?.setActive(isNearTarget(v))
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        val near = moved && isNearTarget(v)
                        hideTarget()
                        if (near) {
                            // X par chhoda -> button hata do (restart ke baad bhi wapas nahi aayega)
                            main.post {
                                paused = false
                                setHidden(true)
                                removeOverlay()
                            }
                        } else if (!moved && e.action == MotionEvent.ACTION_UP) {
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

    // Drag karte waqt neeche dikhne wala X (hatane ke liye)
    private fun showTarget() {
        val manager = wm ?: return
        val d = resources.displayMetrics.density
        val size = (72 * d).toInt()
        val v = TargetView(this)
        val lp = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        lp.y = (56 * d).toInt()
        manager.addView(v, lp)
        target = v
    }

    private fun hideTarget() {
        try {
            target?.let { wm?.removeView(it) }
        } catch (e: Exception) {
        }
        target = null
    }

    private fun isNearTarget(button: View): Boolean {
        val t = target ?: return false
        if (t.width == 0 || button.width == 0) return false
        val a = IntArray(2)
        val b = IntArray(2)
        button.getLocationOnScreen(a)
        t.getLocationOnScreen(b)
        val dx = (a[0] + button.width / 2f) - (b[0] + t.width / 2f)
        val dy = (a[1] + button.height / 2f) - (b[1] + t.height / 2f)
        return sqrt(dx * dx + dy * dy) < NEAR_DP * resources.displayMetrics.density
    }

    private fun removeOverlay() {
        hideTarget()
        try {
            overlay?.let { wm?.removeView(it) }
        } catch (e: Exception) {
        }
        overlay = null
    }

    private fun cleanup() {
        instance = null
        scanHandler?.removeCallbacks(poller)
        scanThread?.quitSafely()
        scanThread = null
        scanHandler = null
        removeOverlay()
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        cleanup()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        cleanup()
        super.onDestroy()
    }

    override fun onInterrupt() {}
}

// Green circle + pause bars = chal raha hai. Red circle + play triangle = paused.
// Narangi ring = icon detection (screen capture) band hai, sirf text buttons chal rahe hain.
private class ControlView(ctx: Context) : View(ctx) {
    private var paused = false
    private var detecting = false
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFA000")
        style = Paint.Style.STROKE
    }

    fun setPaused(p: Boolean) {
        paused = p
        invalidate()
    }

    fun setDetecting(d: Boolean) {
        if (d != detecting) {
            detecting = d
            invalidate()
        }
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        bg.color = if (paused) Color.parseColor("#D32F2F") else Color.parseColor("#2E7D32")
        bg.alpha = 220
        c.drawCircle(w / 2, h / 2, w / 2, bg)

        if (!detecting) {
            ring.strokeWidth = w * 0.08f
            c.drawCircle(w / 2, h / 2, w / 2 - ring.strokeWidth / 2, ring)
        }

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

// Neeche dikhne wala X: button isi par chhodo to wo hat jayega
private class TargetView(ctx: Context) : View(ctx) {
    private var active = false
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    fun setActive(a: Boolean) {
        if (a != active) {
            active = a
            invalidate()
        }
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val r = if (active) w / 2 else w * 0.42f
        bg.color = if (active) Color.parseColor("#D32F2F") else Color.parseColor("#424242")
        bg.alpha = 230
        c.drawCircle(w / 2, h / 2, r, bg)
        fg.strokeWidth = w * 0.07f
        val d = w * 0.17f
        c.drawLine(w / 2 - d, h / 2 - d, w / 2 + d, h / 2 + d, fg)
        c.drawLine(w / 2 + d, h / 2 - d, w / 2 - d, h / 2 + d, fg)
    }
}
