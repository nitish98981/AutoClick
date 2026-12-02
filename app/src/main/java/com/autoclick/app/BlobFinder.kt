package com.autoclick.app

/**
 * mask me 1 = "peela" pixel. Gol peela dhabba (blob) dhundta hai
 * aur uska center [x, y] lautata hai.
 */
class BlobFinder {
    private var stack = IntArray(0)

    fun find(mask: ByteArray, w: Int, h: Int): IntArray? {
        val n = w * h
        if (mask.size < n) return null
        if (stack.size < n) stack = IntArray(n)
        val st = stack

        var result: IntArray? = null
        var i = 0
        while (i < n && result == null) {
            if (mask[i].toInt() == 1) {
                var sp = 0
                st[sp++] = i
                mask[i] = 2
                var area = 0
                var minX = w
                var maxX = -1
                var minY = h
                var maxY = -1
                while (sp > 0) {
                    val p = st[--sp]
                    area++
                    val y = p / w
                    val x = p - y * w
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                    if (x > 0 && mask[p - 1].toInt() == 1) { mask[p - 1] = 2; st[sp++] = p - 1 }
                    if (x < w - 1 && mask[p + 1].toInt() == 1) { mask[p + 1] = 2; st[sp++] = p + 1 }
                    if (y > 0 && mask[p - w].toInt() == 1) { mask[p - w] = 2; st[sp++] = p - w }
                    if (y < h - 1 && mask[p + w].toInt() == 1) { mask[p + w] = 2; st[sp++] = p + w }
                }
                if (isRound(area, maxX - minX + 1, maxY - minY + 1)) {
                    result = intArrayOf((minX + maxX) / 2, (minY + maxY) / 2)
                }
            }
            i++
        }

        // Dekhe hue pixels (2) wapas 1 kar do, taaki agli baar bhi ye mask use ho sake
        for (j in 0 until n) {
            if (mask[j].toInt() == 2) mask[j] = 1
        }
        return result
    }

    private fun isRound(area: Int, bw: Int, bh: Int): Boolean {
        if (bw < MIN_D || bw > MAX_D || bh < MIN_D || bh > MAX_D) return false
        val ratio = bw.toFloat() / bh
        if (ratio < 0.75f || ratio > 1.33f) return false
        val fill = area.toFloat() / (bw * bh)
        return fill in 0.60f..0.92f
    }

    companion object {
        const val MIN_D = 22 // sketch me gola ~40 px ka tha
        const val MAX_D = 70
    }
}
