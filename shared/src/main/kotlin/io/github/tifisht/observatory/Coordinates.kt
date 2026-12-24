package io.github.tifisht.observatory

import kotlin.math.*

data class RaDec(val raDeg: Double, val decDeg: Double)

internal data class Direction(val x: Double, val y: Double, val z: Double) {
    operator fun plus(v: Direction) = Direction(x+v.x,y+v.y,z+v.z)
    operator fun minus(v: Direction) = Direction(x-v.x,y-v.y,z-v.z)
    operator fun times(a: Double) = Direction(x*a,y*a,z*a)
    infix fun dot(v: Direction) = x*v.x + y*v.y + z*v.z
    infix fun cross(v: Direction) = Direction(y*v.z-z*v.y,z*v.x-x*v.z,x*v.y-y*v.x)
    fun unit() = this * (1/sqrt(this dot this))
    fun toTopo() = Coordinates.Topo(Math.toDegrees(atan2(z,hypot(x,y))),
        Coordinates.normDeg(Math.toDegrees(atan2(-y,x))))
    fun toEquatorial() = RaDec(Coordinates.normDeg(Math.toDegrees(atan2(y,x))),
        Math.toDegrees(atan2(z,hypot(x,y))))

    companion object {
        fun fromTopo(t: Coordinates.Topo) = sphere(-t.azimuthDeg,t.altitudeDeg)
        fun sphere(lon: Double, lat: Double): Direction {
            val phi = Math.toRadians(lon)
            val theta = Math.toRadians(lat)
            return Direction(cos(phi)*cos(theta),sin(phi)*cos(theta),sin(theta))
        }
        fun rotate(v: Direction, axis: Direction, degrees: Double): Direction {
            val angle = Math.toRadians(degrees)
            val parallel = axis * (axis dot v)
            return parallel + (v-parallel)*cos(angle) + (axis cross v)*sin(angle)
        }
    }
}

/** Small-field gnomonic plate. Tangent coordinates are dimensionless. */
internal object Projection {
    data class Point(val x: Double, val y: Double)
    private class Basis(center: RaDec) {
        val normal = Direction.sphere(center.raDeg, center.decDeg)
        val east = Direction.sphere(center.raDeg+90,0.0)
        val north = normal cross east
    }

    fun project(center: RaDec, ra: Double, dec: Double): Point {
        val v = Direction.sphere(ra,dec)
        val basis = Basis(center)
        val depth = v dot basis.normal
        if (depth <= 0) return Point(Double.NaN, Double.NaN)
        return Point((v dot basis.east)/depth,(v dot basis.north)/depth)
    }

    fun unproject(center: RaDec, x: Double, y: Double): RaDec {
        val b = Basis(center)
        return (b.normal + b.east*x + b.north*y).toEquatorial()
    }

    fun separationDeg(ra: Double, dec: Double, ra2: Double, dec2: Double): Double {
        val a = sin(Math.toRadians((dec-dec2)/2))
        val b = sin(Math.toRadians((ra-ra2)/2))
        val h = a*a + cos(Math.toRadians(dec))*cos(Math.toRadians(dec2))*b*b
        return Math.toDegrees(2*asin(sqrt(h.coerceIn(0.0,1.0))))
    }
}

/** Mean equator of date, UTC approximation to UT1. Local vector axes point north, west, up. */
object Coordinates {
    data class Site(val latitudeDeg: Double, val longitudeDeg: Double)
    data class Topo(val altitudeDeg: Double, val azimuthDeg: Double)

    fun normDeg(value: Double) = (value % 360 + 360) % 360
    private fun days(ms: Long) = ms/86400000.0 - 10957.5

    fun sidereal(ms: Long): Double {
        val d = days(ms)
        val t = d/36525
        return normDeg(280.46061837 + 360.98564736629*d + t*t*(0.000387933-t/38710000))
    }

    private class LocalBasis(ms: Long, site: Site) {
        private val meridian = sidereal(ms)+site.longitudeDeg
        val up = Direction.sphere(meridian,site.latitudeDeg)
        val west = Direction.sphere(meridian-90,0.0)
        val north = west cross up
    }

    // Uniform precession angles (IAU 1976) in degrees, applied in reverse order for the inverse.
    private fun precess(vector: Direction, ms: Long, inverse: Boolean): Direction {
        val t = days(ms)/36525
        val zeta = t*(2306.2181 + t*(0.30188 + 0.017998*t))/3600
        val theta = t*(2004.3109 - t*(0.42665 + 0.041833*t))/3600
        val z = t*(2306.2181 + t*(1.09468 + 0.018203*t))/3600
        val north = Direction(0.0,0.0,1.0)
        val y = Direction(0.0,1.0,0.0)
        val a = Direction.rotate(vector,north,if (inverse) -z else zeta)
        val b = Direction.rotate(a,y,if (inverse) theta else -theta)
        return Direction.rotate(b,north,if (inverse) -zeta else z)
    }

    fun j2000ToTopocentric(ra: Double, dec: Double, ms: Long, site: Site): Topo {
        val v = precess(Direction.sphere(ra,dec),ms,false)
        val b = LocalBasis(ms,site)
        return Direction(v dot b.north,v dot b.west,v dot b.up).toTopo()
    }

    fun topocentricToJ2000(alt: Double, az: Double, ms: Long, site: Site): RaDec {
        val v = Direction.sphere(-az,alt)
        val b = LocalBasis(ms,site)
        return precess(b.north*v.x + b.west*v.y + b.up*v.z,ms,true).toEquatorial()
    }
}
