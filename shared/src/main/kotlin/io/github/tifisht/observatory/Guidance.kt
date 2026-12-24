package io.github.tifisht.observatory

import kotlin.math.*

/** Linear, unsigned 8-bit camera stream. The preview stretch never reaches the controller. */
data class SensorFrame(
    val data: ByteArray, val width: Int, val height: Int, val timestampMs: Long,
    val seq: Long, val electronsPerLevel: Double,
) {
    operator fun get(x: Int, y: Int): Int = data[y*width+x].toInt() and 255
}

data class Star(val x: Double, val y: Double, val snr: Double, val hfd: Double, val saturated: Boolean)

/**
 * Reference sensor for the simulator. Find peaks in the image, estimate sky and noise in a
 * square annulus, then integrate an aperture around the local maximum. No catalog coordinates
 * or true mount offsets are available here.
 */
internal class StarDetector {
    fun detect(frame: SensorFrame, maxStars: Int): List<Star> {
        val peaks = ArrayList<Star>()
        for (y in 8 until frame.height-8) {
            loop@ for (x in 8 until frame.width-8) {
                val p = frame[x,y]
                if (p < 12) continue
                // Pick the first pixel of saturated plateaus.
                for (dy in -1..1) for (dx in -1..1) {
                    val neighbor = frame[x+dx,y+dy]
                    if (neighbor > p || (neighbor == p && (dy < 0 || (dy == 0 && dx < 0)))) continue@loop
                }
                centroid(frame,x,y)?.let { peaks.add(it) }
            }
        }
        val result = mutableListOf<Star>()
        for (s in peaks.sortedByDescending { it.snr }) {
            if (result.size >= maxStars) break
            if (result.none { hypot(it.x-s.x,it.y-s.y)<5 }) result.add(s)
        }
        return result
    }

    fun measureAt(frame: SensorFrame, x: Double, y: Double): Star? {
        val a = x.roundToInt()
        val b = y.roundToInt()
        if (a !in 12 until frame.width-12 || b !in 12 until frame.height-12) return null
        var px = a
        var py = b
        for (j in b-4..b+4) for (i in a-4..a+4) {
            if (frame[i,j] > frame[px,py]) { px = i; py = j }
        }
        return centroid(frame,px,py)
    }

    private fun centroid(f: SensorFrame, x: Int, y: Int): Star? {
        var sum = 0.0
        var square = 0.0
        var n = 0
        for (j in -8..8) for (i in -8..8) {
            if (abs(i)<6 && abs(j)<6) continue
            val v = f[x+i,y+j]
            sum += v
            square += v*v
            n++
        }
        val sky = sum/n
        val sigma = sqrt(max(0.25,square/n-sky*sky))
        if (f[x,y]-sky < max(4.0,5*sigma)) return null
        var flux = 0.0
        var east = 0.0
        var down = 0.0
        val cells = ArrayList<Pair<Int,Double>>()
        for (dy in -4..4) for (dx in -4..4) {
            if (dx*dx+dy*dy>16) continue
            val signal = f[x+dx,y+dy]-sky
            if (signal <= 1.5*sigma) continue
            east += dx*signal
            down += dy*signal
            flux += signal
            cells.add((dy+4)*9+dx+4 to signal)
        }
        if (cells.size < 4) return null
        val cx = east/flux
        val cy = down/flux
        val snr = flux / sqrt(flux/f.electronsPerLevel + 49*sigma*sigma)
        if (snr < 5 || hypot(cx,cy)>3) return null
        val radial = cells.map { (cell,v) -> hypot(cell%9-4-cx,cell/9-4-cy) to v }.sortedBy { it.first }
        var remaining = flux/2
        val radius = radial.first { remaining -= it.second; remaining <= 0 }.first
        return Star(x+cx, y+cy, snr, 2*radius, f[x,y] >= 252)
    }
}

/** Low-pass proportional correction, in guide pixels. */
internal class GuideController(private val minMove: Double) {
    private var filtered = 0.0
    fun reset() { filtered = 0.0 }
    fun result(error: Double): Double {
        filtered += 0.9*(error-filtered)
        return if (abs(error) < minMove) 0.0 else 0.7*filtered
    }
}
