package io.github.tifisht.observatory

import java.io.DataInputStream
import java.io.InputStream
import kotlin.math.abs

/** Public inputs and binary record layout are documented in tools/catalogs.py. */
class SkySurvey private constructor(
    val stars: StarCatalog,
    val extended: List<Extended>,
    val mapStarCount: Int,
) {
    data class Extended(
        val type: String, val ra: Double, val dec: Double, val mag: Double,
        val majorDeg: Double, val minorDeg: Double, val pa: Double,
    )

    companion object {
        fun load(open: (String) -> InputStream): SkySurvey {
            fun <T> read(name: String, row: DataInputStream.() -> T): List<T> {
                return open("catalog/$name.bin").use { bytes ->
                    DataInputStream(bytes.buffered()).use { stream ->
                        val count = stream.readInt()
                        require(count in 1..500000)
                        List(count) { stream.row() }.also {
                            require(stream.read() == -1) { "Unexpected $name record size" }
                        }
                    }
                }
            }
            val stars = read("hyg") { CatalogStar(readFloat().toDouble(),readFloat().toDouble(),readFloat().toDouble()) }
            val other = read("openngc") {
                val code = ByteArray(4)
                readFully(code)
                Extended(String(code, Charsets.US_ASCII).trimEnd('\u0000'),readFloat().toDouble(),
                    readFloat().toDouble(),readFloat().toDouble(),readFloat().toDouble(),
                    readFloat().toDouble(),readFloat().toDouble())
            }
            return SkySurvey(StarCatalog(stars),other,stars.count { it.mag <= 7 })
        }
    }
}

data class CatalogStar(val raDeg: Double, val decDeg: Double, val mag: Double)

class StarCatalog(records: List<CatalogStar>) {
    val size = records.size
    private val zones = records.groupBy { zone(it.decDeg) }
    private fun zone(d: Double) = (d + 90).toInt().coerceIn(0,179)

    fun query(ra: Double, dec: Double, radiusDeg: Double, maxStars: Int = 24,
              magBelow: Double = Double.POSITIVE_INFINITY): List<CatalogStar> {
        val matches = mutableListOf<CatalogStar>()
        for (index in zone(dec-radiusDeg)..zone(dec+radiusDeg)) {
            for (star in zones[index].orEmpty()) {
                if (star.mag <= magBelow && abs(star.decDeg-dec) <= radiusDeg &&
                    Projection.separationDeg(ra,dec,star.raDeg,star.decDeg) <= radiusDeg) matches.add(star)
            }
        }
        return matches.sortedBy { it.mag }.take(maxStars)
    }
}
