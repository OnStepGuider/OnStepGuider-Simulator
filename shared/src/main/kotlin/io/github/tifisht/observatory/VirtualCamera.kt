package io.github.tifisht.observatory

import kotlin.math.*
import kotlin.random.Random

data class Exposure(
    val frame: SensorFrame, val raw16: ShortArray, val sky: NightSky,
    val pointing: Offset, val backgroundElectrons: Double, val trailRms: Double,
) {
    /** Fixed display curve. Neither detector nor raw export sees this stretch. */
    fun preview(): IntArray = IntArray(raw16.size) { palette[raw16[it].toInt() and 65535] }
    companion object {
        private val palette = IntArray(65536) {
            val y = (255 * asinh((it - BIAS).coerceAtLeast(0) / 105.0) / asinh(65535/105.0))
                .roundToInt().coerceIn(0, 255)
            (255 shl 24) or (y * 0x010101)
        }
        const val BIAS = 512
    }
}

internal class VirtualCamera(
    private val c: Scenario, private val lens: Telescope, survey: SkySurvey, guide: Boolean,
) {
    private val w = lens.width
    private val h = lens.height
    private val offset = if (guide) Offset(c.num("offsetE")*60, c.num("offsetN")*60) else Offset()
    private val field = StarField(survey, c, lens.radius)
    private val seed = c.seed xor (if (guide) 0x12345L else 0x65321L)
    private val image = FloatArray(w*h)
    private val sensitivity = 9e9 * PI * (lens.apertureMm/2000).pow(2) * 0.38 * lens.seconds
    private val noise = lens.readNoise
    private val well = lens.fullWell
    private val psf = sqrt((c.num("seeing") / (2.355*lens.scale)).pow(2) +
        (116.0/lens.apertureMm / (2.355*lens.scale)).pow(2) + lens.focusPx.pow(2) + 0.68.pow(2))
    private val xFactor = lens.cosA / lens.scale
    private val yFactor = lens.sinA / lens.scale

    fun expose(index: Long, time: Double, path: List<Sample>): Exposure {
        val timestamp = c.epochMs + (time*1000).roundToLong()
        val sky = NightSky(c, timestamp - (lens.seconds*500).roundToLong())
        val center = path.fold(offset) { sum, s -> sum + s.pointing * (s.weight / lens.seconds) }
        val rms = sqrt(path.sumOf { (it.pointing + offset - center).length.pow(2)*it.weight } / lens.seconds)
        image.fill(0f)
        if (sky.transmission > 0) {
            val trail = compress(path)
            val radius = (lens.radius*3600 + 5*psf*lens.scale + 6*rms)
            for (src in field.around(center)) {
                val pos = src.offset - center
                if (src.shape == null && pos.length > radius) continue
                val flux = src.flux * sensitivity * sky.transmission
                if (flux < 0.05) continue
                val x = (w-1)*0.5 + pos.east*xFactor + pos.north*yFactor
                val y = (h-1)*0.5 + pos.east*yFactor - pos.north*xFactor
                if (src.shape != null) {
                    extended(x, y, flux, src.shape)
                } else {
                    for (s in trail) {
                        val delta = s.pointing + offset - center
                        val u = x - delta.east*xFactor - delta.north*yFactor
                        val v = y - delta.east*yFactor + delta.north*xFactor
                        val energy = flux*s.weight/lens.seconds
                        spot(u, v, energy*0.94, psf)
                        if (energy > 300) spot(u, v, energy*0.06, psf*2.7)
                    }
                }
            }
        }
        val background = drawBackground(sky, center)
        val raw = ShortArray(w*h)
        val data = ByteArray(w*h)
        val rng = SensorNoise(Random(seed + index*1000003L))
        val adu = (65535.0 - Exposure.BIAS) / well
        val dark = 0.12 * lens.seconds
        for (i in image.indices) {
            val electrons = rng.shot(image[i] + dark) + noise*rng.normal()
            val level = (Exposure.BIAS + electrons*adu).roundToInt().coerceIn(0, 65535)
            raw[i] = level.toShort()
            // Linear detector stream with additional gain, like an 8-bit guide camera.
            data[i] = ((level + 32) / 64).coerceIn(0, 255).toByte()
        }
        val frame = SensorFrame(data,w,h,timestamp,index,electronsPerLevel = 64.0/adu)
        return Exposure(frame,raw,sky,center,background,rms)
    }

    private fun compress(path: List<Sample>): List<Sample> {
        val bins = linkedMapOf<Pair<Int, Int>, Sample>()
        for ((p, dt) in path) {
            val key = (p.east*4/lens.scale).roundToInt() to (p.north*4/lens.scale).roundToInt()
            val prev = bins[key]
            bins[key] = if (prev == null) Sample(p, dt) else Sample(
                (prev.pointing*prev.weight + p*dt)*(1/(prev.weight+dt)), prev.weight+dt)
        }
        return bins.values.toList()
    }

    /** Separable Gaussian PSF. Cache the horizontal kernel across scanlines. */
    private val kernel = DoubleArray(w)
    private fun spot(x: Double, y: Double, flux: Double, sigma: Double) {
        val r = 3.8*sigma
        if (x < -r || x >= w+r || y < -r || y >= h+r) return
        val lo = max(0, (x-r).toInt())
        val hi = min(w-1, (x+r).toInt())
        val k = -0.5/(sigma*sigma)
        val amp = -flux*k/PI
        for (i in lo..hi) kernel[i] = exp(k*(i-x)*(i-x))
        for (j in max(0, (y-r).toInt())..min(h-1, (y+r).toInt())) {
            val row = amp * exp(k*(j-y)*(j-y))
            for (i in lo..hi) image[j*w+i] += (kernel[i]*row).toFloat()
        }
    }

    private fun extended(x: Double, y: Double, flux: Double, obj: SkySurvey.Extended) {
        val major = hypot(obj.majorDeg*720/lens.scale, psf)
        val minor = hypot(obj.minorDeg*720/lens.scale, psf)
        val theta = obj.pa + Math.toRadians(lens.angleDeg)
        val s = sin(theta)
        val co = cos(theta)
        val galaxy = obj.type == "G" || obj.type == "GCl"
        val a = flux / (2*PI*major*minor)
        val r = 4*major
        for (j in max(0, (y-r).toInt())..min(h-1, (y+r).toInt())) {
            for (i in max(0, (x-r).toInt())..min(w-1, (x+r).toInt())) {
                val t = ((i-x)*s-(j-y)*co)/major
                val u = ((i-x)*co+(j-y)*s)/minor
                val q = -0.5*(t*t+u*u)
                if (q < -10) continue
                val profile = if (galaxy) 0.75*exp(q) + 9*exp(36*q) else exp(q)
                image[j*w+i] += (a*profile).toFloat()
            }
        }
    }

    /** Interpolate a sky grid in flux space, including angular distance to the Moon. */
    private fun drawBackground(sky: NightSky, center: Offset): Double {
        val factor = sensitivity*lens.scale*lens.scale
        val step = 24
        val stride = (w-1)/step+2
        val grid = DoubleArray(stride*((h-1)/step+2)) {
            val x = (it%stride*step-(w-1)*0.5)*lens.scale
            val y = (it/stride*step-(h-1)*0.5)*lens.scale
            factor*sky.surface(center.east+x*lens.cosA+y*lens.sinA, center.north+x*lens.sinA-y*lens.cosA)
        }
        for (j in 0 until h) {
            val v = j%step / step.toDouble()
            val y2 = ((2.0*j-h+1)/h).pow(2)
            for (i in 0 until w) {
                val a = (j/step)*stride + i/step
                val u = i%step / step.toDouble()
                val bg = (grid[a]*(1-u) + grid[a+1]*u)*(1-v) +
                    (grid[a+stride]*(1-u) + grid[a+stride+1]*u)*v
                val vignette = 1 - 0.11*(y2+((2.0*i-w+1)/w).pow(2))
                val idx = j*w+i
                image[idx] = ((image[idx] + bg)*vignette).toFloat()
            }
        }
        return factor*sky.surface(center.east, center.north)
    }

    private class SensorNoise(private val rng: Random) {
        private var spare = Double.NaN
        fun normal(): Double {
            if (!spare.isNaN()) return spare.also { spare = Double.NaN }
            var x: Double
            var y: Double
            var r: Double
            do {
                x = 2*rng.nextDouble()-1
                y = 2*rng.nextDouble()-1
                r = x*x+y*y
            } while (r >= 1 || r == 0.0)
            val factor = sqrt(-2*ln(r)/r)
            spare = y*factor
            return x*factor
        }
        fun shot(mean: Double): Double {
            if (mean >= 25) return mean + normal()*sqrt(mean)
            val limit = exp(-mean)
            var p = rng.nextDouble()
            var n = 0
            while (p > limit) { n++; p *= rng.nextDouble() }
            return n.toDouble()
        }
    }
}
