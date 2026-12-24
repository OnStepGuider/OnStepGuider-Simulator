package io.github.tifisht.observatory

import kotlin.math.*

/** Displacement of the optical axis in the target tangent plane, in arcseconds. */
data class Offset(val east: Double = 0.0, val north: Double = 0.0) {
    val length get() = hypot(east, north)
    operator fun plus(b: Offset) = Offset(east + b.east, north + b.north)
    operator fun minus(b: Offset) = Offset(east - b.east, north - b.north)
    operator fun times(k: Double) = Offset(east * k, north * k)
}
internal data class Sample(val pointing: Offset, val weight: Double)
data class Pulse(val raMs: Double = 0.0, val decMs: Double = 0.0)

/**
 * Earth-fixed axes are North, West, Zenith. Rotate the instrument about its actual
 * polar axis, then undo the sky's motion about the true pole. Pulse durations are
 * integrated over the following exposure, including Dec gear take-up.
 */
class EquatorialMount(private val c: Scenario) {
    private val pole = Direction.fromTopo(Coordinates.Topo(c.site.latitudeDeg, 0.0))
    private val hemisphere = if (c.site.latitudeDeg >= 0) 1 else -1
    private val axis = Direction.fromTopo(Coordinates.Topo(c.site.latitudeDeg + hemisphere*c.num("altError")/60,
        c.num("azError")/60))
    private val start = Direction.fromTopo(Coordinates.j2000ToTopocentric(c.center.raDeg, c.center.decDeg,
        c.epochMs, c.site))
    private val cosDec = cos(Math.toRadians(c.center.decDeg)).coerceAtLeast(0.0)
    private val east = (Direction.rotate(start, pole, 90.0) - pole * (pole dot start)).unit()
    private val north = Direction.rotate(east, start, 90.0)
    private val speed = 360.0 / 86164.0905
    private val rate = speed * 3600 * c.num("guideRate")
    private val pe = c.num("pe")
    private val period = c.num("period")
    private val drift = c.num("drift")
    private val tracking = c.enabled("tracking")
    private var accumulated = Offset()
    private var command = Pulse()
    private var started = 0.0
    private var decSlack = 0.0
    private var decDirection = 0.0

    /** A settled RA sweep for three-point tests, independent of the small-field drift approximation. */
    fun fieldAfterTurn(degrees: Double, seconds: Double): RaDec {
        val angle = degrees - if (tracking) speed*seconds else 0.0
        val topo = Direction.rotate(start, axis, angle).toTopo()
        return Coordinates.topocentricToJ2000(topo.altitudeDeg,topo.azimuthDeg,
            c.epochMs + (seconds*1000).roundToLong(),c.site)
    }

    private fun correction(seconds: Double): Offset {
        val t = (seconds - started).coerceAtLeast(0.0)
        val ra = (command.raMs / 1000).coerceIn(-t, t) * rate * cosDec
        val dec = (min(abs(command.decMs) / 1000, t) * rate - decSlack).coerceAtLeast(0.0)
        return accumulated + Offset(ra, dec * sign(command.decMs))
    }

    fun pointing(seconds: Double): Offset {
        val angle = speed * seconds
        val tracked = if (tracking) Direction.rotate(start, axis, -angle) else start
        val line = Direction.rotate(tracked, pole, angle)
        val denom = (line dot start).coerceAtLeast(1e-6)
        val worm = if (tracking) pe * sin(2*PI*seconds/period) + drift*seconds/60 else 0.0
        return Offset((line dot east)*ARCSEC/denom + worm*cosDec, (line dot north)*ARCSEC/denom) +
            correction(seconds)
    }

    /** Requested *pointing* change. A new pulse replaces remaining motor time. */
    fun pulse(seconds: Double, wanted: Offset, limitMs: Double): Pulse {
        require(seconds >= started && limitMs >= 0)
        accumulated = correction(seconds)
        decSlack = (decSlack - min(seconds-started, abs(command.decMs)/1000)*rate).coerceAtLeast(0.0)
        val raMs = if (cosDec < 0.01) 0.0 else wanted.east * 1000 / (rate * cosDec)
        val dir = sign(wanted.north)
        if (dir != 0.0) {
            if (decDirection != 0.0 && dir != decDirection) decSlack = c.num("backlash") - decSlack
            decDirection = dir
        }
        started = seconds
        command = Pulse(raMs.coerceIn(-limitMs, limitMs), (wanted.north*1000/rate).coerceIn(-limitMs, limitMs))
        return command
    }
}
