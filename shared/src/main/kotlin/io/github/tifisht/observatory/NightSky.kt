package io.github.tifisht.observatory

import kotlin.math.*

private fun sinD(deg: Double) = sin(Math.toRadians(deg))
private fun cosD(deg: Double) = cos(Math.toRadians(deg))
private fun acosD(x: Double) = Math.toDegrees(acos(x.coerceIn(-1.0, 1.0)))
private fun airMass(alt: Double) = 1 / sqrt(1 - 0.96 * cosD(alt).pow(2))

/** Low precision geocentric Sun/Moon and first order lunar parallax. See simulator/README.md. */
private class Ephemeris(site: Coordinates.Site, ms: Long) {
    private val d = ms / 86400000.0 - 10956.0
    private val lst = Coordinates.sidereal(ms) + site.longitudeDeg
    private val eps = 23.4393 - 3.563e-7 * d
    private val solarAnomaly = 356.047 + 0.9856002585 * d
    private val sunMean = 282.9404 + 4.70935e-5 * d + solarAnomaly
    private val sun = sunMean + 1.915 * sinD(solarAnomaly) + 0.020 * sinD(2 * solarAnomaly)
    private val node = 125.1228 - 0.0529538083 * d
    private val m = 115.3654 + 13.0649929509 * d
    private val mean = node + 318.0634 + 0.1643573223 * d + m
    private val delta = mean - sunMean
    private val f = mean - node
    private val lon = mean + 6.289*sinD(m) + 1.274*sinD(2*delta-m) + 0.658*sinD(2*delta) +
        0.214*sinD(2*m) - 0.186*sinD(solarAnomaly) - 0.114*sinD(2*f)
    private val lat = 5.128*sinD(f) + 0.280*sinD(m+f) + 0.277*sinD(m-f) + 0.173*sinD(2*delta-f)
    val illuminated = (1 - cosD(lat) * cosD(lon - sun)) / 2
    val moon = topo(lon, lat, site.latitudeDeg, 1.0 / (60.27 - 3.28*cosD(m)))
    val sunAlt = topo(sun, 0.0, site.latitudeDeg, 0.0).altitudeDeg

    private fun topo(l: Double, b: Double, phi: Double, parallax: Double): Coordinates.Topo {
        val x = cosD(l) * cosD(b)
        val y = sinD(l) * cosD(b) * cosD(eps) - sinD(b) * sinD(eps)
        val z = sinD(l) * cosD(b) * sinD(eps) + sinD(b) * cosD(eps)
        val along = x * cosD(lst) + y * sinD(lst)
        val north = z * cosD(phi) - along * sinD(phi)
        val east = y * cosD(lst) - x * sinD(lst)
        val up = along * cosD(phi) + z * sinD(phi) - parallax
        return Coordinates.Topo(Math.toDegrees(atan2(up, hypot(north, east))),
            Coordinates.normDeg(Math.toDegrees(atan2(east, north))))
    }
}

/** Radiance is summed in nanoLamberts, never by adding magnitudes. */
class NightSky(private val c: Scenario, ms: Long) {
    private val eph = Ephemeris(c.site, ms)
    private val auto = c["moon"] == "auto"
    val moonEnabled = c["moon"] != "off"
    private val k = c.num("extinction")
    val moonAlt = if (auto) eph.moon.altitudeDeg else c.num("moonAlt")
    val fraction = when (c["moon"]) {
        "off" -> 0.0
        "manual" -> c.num("illumination") / 100
        else -> eph.illuminated
    }
    val sunAlt = eph.sunAlt
    private val phase = acosD(2 * fraction - 1)
    private val moonFlux = if (moonAlt <= 0 || fraction <= 0) 0.0 else
        10.0.pow(-0.4 * (3.84 + 0.026 * phase + 4e-9 * phase.pow(4) + k * airMass(moonAlt)))
    private val zenith = 34.08 * exp(20.7233 - 0.92104 * c.num("sky"))
    // Smooth test background for twilight/daytime. Quantitative sky model applies at night.
    private val twilight = if (sunAlt <= -18) 0.0 else 4.0 * (10.0.pow((sunAlt + 18).coerceAtMost(22.0) * 0.36) - 1)
    private val target = Coordinates.j2000ToTopocentric(c.center.raDeg, c.center.decDeg, ms, c.site)
    val altitude = target.altitudeDeg
    val azimuth = target.azimuthDeg
    private val moonEq = Coordinates.topocentricToJ2000(moonAlt, eph.moon.azimuthDeg, ms, c.site)
    private val zenithEq = Coordinates.topocentricToJ2000(90.0, 0.0, ms, c.site)

    // Dot products in the target's gnomonic basis. Manual Moon lies to the east.
    private fun direction(eq: RaDec): DoubleArray {
        val da = eq.raDeg - c.center.raDeg
        val dec = c.center.decDeg
        return doubleArrayOf(cosD(eq.decDeg)*sinD(da),
            sinD(eq.decDeg)*cosD(dec) - cosD(eq.decDeg)*sinD(dec)*cosD(da),
            sinD(eq.decDeg)*sinD(dec) + cosD(eq.decDeg)*cosD(dec)*cosD(da))
    }
    private val pole = direction(zenithEq)
    private val luna = if (auto) direction(moonEq) else
        doubleArrayOf(sinD(c.num("moonDistance")), 0.0, cosD(c.num("moonDistance")))
    val distance = acosD(luna[2])
    val skyMag = magnitude(altitude, distance)
    val transmission = if (altitude <= 0) 0.0 else 10.0.pow(-0.4*k*airMass(altitude))

    private fun magnitude(alt: Double, distance: Double): Double {
        val x = airMass(alt)
        val r = distance.coerceAtLeast(1.0)
        val scatter = 10.0.pow(5.36) * (1.06 + cosD(r).pow(2)) +
            if (r >= 10.0) 10.0.pow(6.15 - r/40) else 6.2e7 / (r*r)
        val moon = scatter * moonFlux * (1 - 10.0.pow(-0.4 * k * x))
        val total = zenith * x * 10.0.pow(-0.4*k*(x-1)) + moon + twilight
        return (20.7233 - ln(total / 34.08)) / 0.92104
    }

    /** Surface flux relative to a zero-magnitude source, per square arcsecond. */
    fun surface(east: Double, north: Double): Double {
        val u = east / ARCSEC
        val v = north / ARCSEC
        val norm = sqrt(1 + u*u + v*v)
        fun separation(axis: DoubleArray) = acosD((axis[0]*u + axis[1]*v + axis[2]) / norm)
        val alt = 90 - separation(pole)
        if (alt <= 0) return 0.0
        return 10.0.pow(-0.4 * magnitude(alt, separation(luna)))
    }
}
internal const val ARCSEC = 206264.806247
