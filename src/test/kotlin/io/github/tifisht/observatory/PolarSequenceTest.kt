package io.github.tifisht.observatory

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

/** Three settled exposures. The estimator only sees measured peaks and a nominal ideal-axis slew. */
class PolarSequenceTest {
    @Test fun recoverTiltFromPhotographs() {
        val survey = desktopSurvey()
        val config = Scenario(mapOf(
            "ra" to "55", "dec" to "40", "main.focal" to "105", "main.aperture" to "35",
            "main.seconds" to "2", "guide.seconds" to "1", "guiding" to "false",
            "pe" to "0", "drift" to "0", "faint" to "false",
        ))
        val actual = EquatorialMount(config)
        val ideal = EquatorialMount(Scenario(config.values + mapOf("altError" to "0", "azError" to "0")))
        val rays = (0..2).map { i ->
            val sec = 35.0*i
            val ms = config.epochMs + sec.toLong()*1000
            val physical = actual.fieldAfterTurn(15.0*i,sec)
            val pointing = ideal.fieldAfterTurn(15.0*i,sec)
            val exposure = Scenario(config.values + mapOf("ra" to physical.raDeg.toString(),
                "dec" to physical.decDeg.toString(), "utc" to Scenario.formatUtc(ms)))
            val stars = Observatory(exposure,survey).next().detected
            val plate = estimateCenter(survey,config.main,pointing,stars)
            assertTrue(Projection.separationDeg(plate.raDeg,plate.decDeg,physical.raDeg,physical.decDeg) < 0.005)
            Direction.fromTopo(Coordinates.j2000ToTopocentric(plate.raDeg,plate.decDeg,ms+1000,config.site))
        }
        val axis = ((rays[1]-rays[0]) cross (rays[2]-rays[0])).unit()
        val topo = (if (axis.x < 0) axis * -1.0 else axis).toTopo()
        val azimuth = (topo.azimuthDeg + 180)%360 - 180
        assertEquals(config.num("altError"),(topo.altitudeDeg-config.site.latitudeDeg)*60,1.5)
        assertEquals(config.num("azError"),azimuth*60,1.5)
    }

    // Small-offset registration for a known plate scale and zero camera rotation.
    // Independent stars should all vote for the same image translation.
    private fun estimateCenter(sky: SkySurvey, lens: Telescope, center: RaDec, stars: List<Star>): RaDec {
        val catalog = sky.stars.query(center.raDeg,center.decDeg,lens.radius+0.25,100)
        val shifts = catalog.flatMap { s ->
            val pos = Projection.project(center,s.raDeg,s.decDeg)
            stars.map { star ->
                Offset(pos.x*ARCSEC/lens.scale - (star.x-(lens.width-1)/2.0),
                       pos.y*ARCSEC/lens.scale + (star.y-(lens.height-1)/2.0))
            }.filter { it.length < 80 }
        }
        val best = shifts.maxByOrNull { a -> shifts.count { b -> (a-b).length < 2 } }
        requireNotNull(best) { "No plausible centroid matches" }
        val matches = shifts.filter { (it-best).length < 2 }
        assertTrue("Only ${matches.size} inliers",matches.size >= 4)
        val correction = matches.reduce(Offset::plus) * (lens.scale/ARCSEC/matches.size)
        return Projection.unproject(center,correction.east,correction.north)
    }

    @Test fun skyCoordinateRoundTripsAcrossRaZeroAndBothHemispheres() {
        val epoch = Scenario().epochMs
        for (lat in listOf(-43.0,0.0,70.0)) {
            val site = Coordinates.Site(lat,-77.0)
            val view = Coordinates.j2000ToTopocentric(359.99,86.0,epoch,site)
            val p = Coordinates.topocentricToJ2000(view.altitudeDeg,view.azimuthDeg,epoch,site)
            assertEquals(359.99,p.raDeg,1e-8)
            assertEquals(86.0,p.decDeg,1e-8)
        }
    }
}
