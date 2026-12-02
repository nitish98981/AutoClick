package com.autoclick.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import android.widget.Toast
import kotlin.math.abs

/**
 * Screen ko dekhta rehta hai aur close(X) / skip / collect / play / close(text) icons
 * aur gol peela icon milte hi AutoClickService se tap karwata hai.
 */
class ScreenCaptureService : Service() {

    private var projection: MediaProjection? = null
    private var projCallback: MediaProjection.Callback? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var thread: HandlerThread? = null
    private var handler: Handler? = null

    private var width = 0
    private var height = 0
    private var dpi = 0
    private var minMap: ByteArray? = null
    private var yellowMap: ByteArray? = null
    private var mapW = 0
    private var mapH = 0
    private var templates: List<IconTemplate> = emptyList()
    private val blobFinder = BlobFinder()
    private var lastTemplateTap = 0L
    private var lastBlobTap = 0L
    private var stoppedByUser = false

    private val tick = object : Runnable {
        override fun run() {
            try {
                scanOnce()
            } catch (t: Throwable) {
                // ek frame fail hua to koi baat nahi, agla try karenge
            }
            handler?.postDelayed(this, SCAN_INTERVAL_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    @Suppress("DEPRECATION")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stoppedByUser = true
            stopSelf()
            return START_NOT_STICKY
        }
        val code = intent?.getIntExtra(EXTRA_CODE, 0) ?: 0
        val data = intent?.getParcelableExtra<Intent>(EXTRA_DATA)
        if (data == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        startAsForeground()
        startCapture(code, data)
        return START_NOT_STICKY
    }

    private fun startAsForeground() {
        val chId = "autoclick_capture"
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val builder: Notification.Builder
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(chId, "AutoClick", NotificationManager.IMPORTANCE_LOW)
            )
            builder = Notification.Builder(this, chId)
        } else {
            @Suppress("DEPRECATION")
            builder = Notification.Builder(this)
        }
        val n = builder
            .setContentTitle("AutoClick: icon detection ON")
            .setContentText("Icons dhundh raha hai")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(1, n)
        }
    }

    private fun readScreenSize() {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(dm)
        width = dm.widthPixels
        height = dm.heightPixels
        dpi = dm.densityDpi
    }

    private fun startCapture(code: Int, data: Intent) {
        releaseCapture() // pehle ka kuch chal raha ho to saaf karo

        thread = HandlerThread("icon-scan").also { it.start() }
        handler = Handler(thread!!.looper)

        if (templates.isEmpty()) {
            // 3 scale: original, thoda chhota, thoda bada
            val scales = floatArrayOf(1.0f, 0.92f, 1.08f)
            val list = ArrayList<IconTemplate>()
            for (name in listOf(
                "icon_close.png", "icon_skip.png", "icon_collect.png",
                "icon_play.png", "icon_close_text.png"
            )) {
                list.addAll(IconTemplate.load(this, name, scales))
            }
            templates = list
        }

        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val proj = mpm.getMediaProjection(code, data)
        projection = proj
        val cb = object : MediaProjection.Callback() {
            override fun onStop() {
                stopSelf()
            }
        }
        projCallback = cb
        proj.registerCallback(cb, handler)

        readScreenSize()
        val r = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        reader = r
        virtualDisplay = proj.createVirtualDisplay(
            "autoclick-capture", width, height, dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            r.surface, null, handler
        )
        running = true
        handler?.postDelayed(tick, 800)
    }

    // Rotation (portrait <-> landscape) hone par capture size badlo
    private fun syncSizeIfRotated() {
        val oldW = width
        val oldH = height
        readScreenSize()
        if (oldW == width && oldH == height) return
        val old = reader
        val r = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        virtualDisplay?.resize(width, height, dpi)
        virtualDisplay?.surface = r.surface
        reader = r
        old?.close()
        minMap = null
        yellowMap = null
        mapW = 0
        mapH = 0
    }

    private fun scanOnce() {
        syncSizeIfRotated()
        val r = reader ?: return

        // Screen jab tak badle nahi, naya frame nahi aata. Isliye naya frame mile to
        // maps update karo, warna pichle frame se hi dobara dhundo.
        val img = r.acquireLatestImage()
        if (img != null) {
            try {
                val w = img.width
                val h = img.height
                val plane = img.planes[0]
                val buf = plane.buffer
                val rowStride = plane.rowStride
                val pixStride = plane.pixelStride

                var m = minMap
                var ym = yellowMap
                if (m == null || ym == null || m.size != w * h) {
                    m = ByteArray(w * h)
                    ym = ByteArray(w * h)
                    minMap = m
                    yellowMap = ym
                }
                mapW = w
                mapH = h

                // Har pixel ka min(R,G,B) (safed = bada) aur "peela hai ya nahi" nikaalo
                val row = ByteArray(rowStride)
                for (y in 0 until h) {
                    buf.position(y * rowStride)
                    val len = minOf(rowStride, buf.remaining())
                    buf.get(row, 0, len)
                    var i = 0
                    val base = y * w
                    for (x in 0 until w) {
                        val rr = row[i].toInt() and 0xFF
                        val gg = row[i + 1].toInt() and 0xFF
                        val bb = row[i + 2].toInt() and 0xFF
                        m[base + x] = minOf(rr, minOf(gg, bb)).toByte()
                        ym[base + x] = if (abs(rr - YELLOW_R) <= TOL_R &&
                            abs(gg - YELLOW_G) <= TOL_G &&
                            abs(bb - YELLOW_B) <= TOL_B
                        ) 1 else 0
                        i += pixStride
                    }
                }
            } finally {
                img.close()
            }
        }

        val m = minMap ?: return
        val ym = yellowMap ?: return
        if (mapW == 0 || mapH == 0) return
        if (AutoClickService.paused) return

        val now = System.currentTimeMillis()

        // 1) Close X / Skip / Collect / Play / Close(text)
        if (now - lastTemplateTap >= TEMPLATE_COOLDOWN_MS) {
            for (t in templates) {
                val hit = t.find(m, mapW, mapH) ?: continue
                AutoClickService.instance?.tapAt(hit[0].toFloat(), hit[1].toFloat())
                lastTemplateTap = now
                return
            }
        }

        // 2) Gol peela icon: tap, thodi der baad dobara dekho, phir tap
        if (now - lastBlobTap >= BLOB_COOLDOWN_MS) {
            val hit = blobFinder.find(ym, mapW, mapH)
            if (hit != null) {
                AutoClickService.instance?.tapAt(hit[0].toFloat(), hit[1].toFloat())
                lastBlobTap = now
            }
        }
    }

    private fun releaseCapture() {
        running = false
        handler?.removeCallbacksAndMessages(null)
        try { projCallback?.let { projection?.unregisterCallback(it) } } catch (e: Exception) { }
        try { virtualDisplay?.release() } catch (e: Exception) { }
        try { reader?.close() } catch (e: Exception) { }
        try { projection?.stop() } catch (e: Exception) { }
        thread?.quitSafely()
        virtualDisplay = null
        reader = null
        projection = null
        projCallback = null
        thread = null
        handler = null
        minMap = null
        yellowMap = null
        mapW = 0
        mapH = 0
    }

    override fun onDestroy() {
        val unexpected = running && !stoppedByUser
        releaseCapture()
        if (unexpected) {
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(
                    applicationContext,
                    "Icon detection band ho gaya. App me START dobara dabao.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.autoclick.app.STOP_CAPTURE"
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"

        // True = icon detection abhi chal raha hai (floating button ki ring isi se badalti hai)
        @Volatile
        var running = false

        private const val SCAN_INTERVAL_MS = 300L       // har ~0.3 sec screen dekho
        private const val TEMPLATE_COOLDOWN_MS = 1500L  // X/Skip/Collect/Play ke beech gap
        private const val BLOB_COOLDOWN_MS = 250L       // peele gole par tez dobara tap

        // Peele gole ka rang (tumhare sketch se): R246 G207 B94
        private const val YELLOW_R = 246
        private const val YELLOW_G = 207
        private const val YELLOW_B = 94
        private const val TOL_R = 28
        private const val TOL_G = 28
        private const val TOL_B = 45
    }
}
