package io.github.tifisht.observatory

import kotlin.math.*
import kotlin.random.Random

internal data class Source(
    val offset: Offset, val flux: Double, val shape: SkySurvey.Extended? = null,
)

/** Sky-fixed sources in a shared tangent plane. Refresh the cache when the mount drifts. */
internal class StarField(
    private val survey: SkySurvey, private val c: Scenario,
    private val radius: Double,
) {
    private var cached: Offset? = null
    private var field: List<Source> = emptyList()

    fun around(p: Offset): List<Source> {
        val prev = cached
        if (prev != null && (prev-p).length < 900) return field
        val center = Projection.unproject(c.center, p.east / ARCSEC, p.north / ARCSEC)
        val r = radius + 0.3
        val sources = mutableListOf<Source>()
        fun add(ra: Double, dec: Double, mag: Double, shape: SkySurvey.Extended? = null) {
            val xy = Projection.project(c.center, ra, dec)
            if (xy.x.isFinite()) sources.add(Source(Offset(xy.x*ARCSEC, xy.y*ARCSEC), 10.0.pow(-0.4*mag), shape))
        }
        survey.stars.query(center.raDeg, center.decDeg, r, maxStars = 6000).forEach {
            add(it.raDeg, it.decDeg, it.mag)
        }
        for (obj in survey.extended) {
            if (abs(obj.dec - center.decDeg) > r + obj.majorDeg) continue
            if (Projection.separationDeg(center.raDeg, center.decDeg, obj.ra, obj.dec) <= r + obj.majorDeg)
                add(obj.ra, obj.dec, obj.mag, obj)
        }
        if (c.enabled("faint")) fillFaint(center, r) { ra, dec, mag -> add(ra, dec, mag) }
        cached = p
        field = sources
        return sources
    }

    // Supplement the magnitude-limited survey with statistically distributed faint stars.
    // Seed depends on celestial cell, never on sensor, frame index or exposure duration.
    private inline fun fillFaint(center: RaDec, radius: Double,
                                 add: (Double, Double, Double) -> Unit) {
        val low = floor(center.decDeg-radius).toInt().coerceAtLeast(-90)
        val high = floor(center.decDeg+radius).toInt().coerceAtMost(89)
        for (band in low..high) {
            val lat = band + 0.5
            val n = (360*cos(Math.toRadians(lat))).roundToInt().coerceAtLeast(1)
            val width = 360.0/n
            for (i in 0 until n) {
                val lon = (i+0.5)*width
                if (Projection.separationDeg(center.raDeg, center.decDeg, lon, lat) > radius+1.2) continue
                val galLat = 90 - Projection.separationDeg(192.85948, 27.12825, lon, lat)
                val density = 58 + (175 * exp(-abs(galLat)/12)).toInt()
                val rng = Random(c.seed xor ((band+91)*1009L+i))
                repeat(density) {
                    val ra = (i+rng.nextDouble())*width
                    val dec = band+rng.nextDouble()
                    val mag = 9.2 + 2.5*log10(1 + 75*rng.nextDouble())
                    if (Projection.separationDeg(center.raDeg, center.decDeg, ra, dec) < radius)
                        add(ra, dec, mag)
                }
            }
        }
    }
}
