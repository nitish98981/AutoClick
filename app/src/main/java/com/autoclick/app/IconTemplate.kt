package com.autoclick.app

import android.content.Context
import android.graphics.BitmapFactory
import java.util.Random
import kotlin.math.roundToInt

/**
 * Ek icon ka "pattern". Template image me jo pixel safed (white) hain wo ON points,
 * jo pixel kaale/gehre hain wo OFF points. Screen par jahan ON points safed aur
 * OFF points gehre milen, wahan icon mil gaya.
 */
class IconTemplate(
    val name: String,
    private val w: Int,
    private val h: Int,
    private val onX: IntArray,
    private val onY: IntArray,
    private val offX: IntArray,
    private val offY: IntArray
) {
    // Bade templates par har 2 pixel par check karte hain (2x tez), chhote par har pixel
    private val stp = if (w * h > 1500) 2 else 1

    /** Screen ke "min(R,G,B)" map me icon dhundo. Mil jaye to [x, y] (center) lautao. */
    fun find(m: ByteArray, sw: Int, sh: Int): IntArray? {
        if (w > sw || h > sh || onX.isEmpty()) return null
        val maxOnMiss = (onX.size * (1f - ON_MIN)).toInt()
        val maxOffMiss = (offX.size * (1f - OFF_MIN)).toInt()
        val firstOn = onY[0] * sw + onX[0]

        for (y in 0..(sh - h) step stp) {
            for (x in 0..(sw - w) step stp) {
                // quick check: pehla ON point safed hona chahiye
                if ((m[y * sw + x + firstOn].toInt() and 0xFF) < SCREEN_ON) continue
                if (matchAt(m, sw, x, y, maxOnMiss, maxOffMiss)) {
                    return intArrayOf(x + w / 2, y + h / 2)
                }
            }
        }
        return null
    }

    private fun matchAt(m: ByteArray, sw: Int, x: Int, y: Int, maxOnMiss: Int, maxOffMiss: Int): Boolean {
        var miss = 0
        for (i in onX.indices) {
            val v = m[(y + onY[i]) * sw + x + onX[i]].toInt() and 0xFF
            if (v < SCREEN_ON) {
                miss++
                if (miss > maxOnMiss) return false
            }
        }
        var offMiss = 0
        for (i in offX.indices) {
            val v = m[(y + offY[i]) * sw + x + offX[i]].toInt() and 0xFF
            if (v > SCREEN_OFF) {
                offMiss++
                if (offMiss > maxOffMiss) return false
            }
        }
        return true
    }

    companion object {
        // ---- Tuning (zaroorat ho to yahan badlo) ----
        const val ON_MIN = 0.88f      // safed hisse ka kitna % match hona chahiye
        const val OFF_MIN = 0.92f     // gehre hisse ka kitna % match hona chahiye
        const val SCREEN_ON = 160     // screen pixel itna ya zyada = safed
        const val SCREEN_OFF = 130    // screen pixel itna ya kam = gehra

        private const val TPL_ON = 200   // template me itna ya zyada = safed
        private const val TPL_OFF = 90   // template me itna ya kam = gehra
        private const val MAX_ON = 250
        private const val MAX_OFF = 400

        /** assets ki PNG se, diye gaye scales par templates banao */
        fun load(ctx: Context, asset: String, scales: FloatArray): List<IconTemplate> {
            val bmp = ctx.assets.open(asset).use { BitmapFactory.decodeStream(it) }
            val bw = bmp.width
            val bh = bmp.height
            val px = IntArray(bw * bh)
            bmp.getPixels(px, 0, bw, 0, 0, bw, bh)

            val out = ArrayList<IconTemplate>()
            for (s in scales) {
                val tw = (bw * s).roundToInt().coerceAtLeast(4)
                val th = (bh * s).roundToInt().coerceAtLeast(4)
                val ons = ArrayList<Int>()
                val offs = ArrayList<Int>()
                for (ty in 0 until th) {
                    for (tx in 0 until tw) {
                        val sx = (tx / s).toInt().coerceIn(0, bw - 1)
                        val sy = (ty / s).toInt().coerceIn(0, bh - 1)
                        val c = px[sy * bw + sx]
                        val r = (c shr 16) and 0xFF
                        val g = (c shr 8) and 0xFF
                        val b = c and 0xFF
                        val mn = minOf(r, minOf(g, b))
                        val packed = ty * tw + tx
                        if (mn >= TPL_ON) ons.add(packed) else if (mn <= TPL_OFF) offs.add(packed)
                    }
                }
                val rnd = Random(42)
                ons.shuffle(rnd)
                offs.shuffle(rnd)
                val on = ons.take(MAX_ON)
                val off = offs.take(MAX_OFF)
                out.add(
                    IconTemplate(
                        asset, tw, th,
                        IntArray(on.size) { on[it] % tw }, IntArray(on.size) { on[it] / tw },
                        IntArray(off.size) { off[it] % tw }, IntArray(off.size) { off[it] / tw }
                    )
                )
            }
            return out
        }
    }
}
