package io.github.tifisht.observatory

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import kotlin.math.abs

class ObservatoryTest {
    companion object {
        private val survey by lazy { desktopSurvey() }
    }
    private fun rig(vararg entries: Pair<String,String>) = Observatory(Scenario(mapOf(*entries)),survey)
    private fun sky(vararg entries: Pair<String,String>): NightSky {
        val c = Scenario(mapOf(*entries))
        return NightSky(c,c.epochMs)
    }

    @Test fun catalogContainsPleiadesAndAndromeda() {
        assertTrue(survey.mapStarCount > 15000)
        assertTrue(survey.stars.size > 110000)
        val list = survey.stars.query(56.75,24.1167,0.6,magBelow = 5.0)
        assertTrue(list.size >= 5)
        val m31 = survey.extended.first { abs(it.ra-10.6847)<0.01 && abs(it.dec-41.2688)<0.01 }
        assertEquals("G",m31.type)
        assertEquals(2.96,m31.majorDeg,0.05)
        assertEquals(3.44,m31.mag,0.1)
    }

    @Test fun sceneRoundTripAndBadSettings() {
        val c = Scenario(Scenario.target("M13") + ("seed" to "41"))
        val encoded = ObservationFiles.settings(c)
        assertEquals(c.values,Scenario(ObservationFiles.readConfig(encoded.byteInputStream())).values)
        for (entry in listOf("ra" to "NaN", "utc" to "2026-02-31T00:00:00Z", "focal" to "10",
            "guide.seconds" to "0", "guide.width" to "-1", "main.seconds" to "0", "moon" to "sun")) {
            assertThrows(IllegalArgumentException::class.java) { Scenario(mapOf(entry)) }
        }
    }

    @Test fun autoMoonRespondsToUtcAndSite() {
        val newMoon = sky()
        assertTrue(newMoon.fraction < 0.02 && newMoon.moonAlt < 0 && newMoon.sunAlt < -18)
        val time = "utc" to "2025-12-05T15:00:00Z"
        val full = sky(time)
        assertTrue(full.fraction > 0.97 && full.moonAlt > 30)
        assertTrue(full.skyMag < sky(time,"moon" to "off").skyMag)
        assertTrue(sky(time,"longitude" to "-65").sunAlt > 0)
    }

    @Test fun moonAndPollutionChangePhysicalSkyAndRawPixels() {
        val auto = sky()
        val manual = "moon" to "manual"
        val near = "moonDistance" to "12"
        val bright = "illumination" to "100"
        val full = sky(manual,bright,near)
        assertTrue(full.skyMag < sky(manual,bright,"moonDistance" to "90").skyMag)
        assertTrue(full.skyMag < sky(manual,near,"illumination" to "50").skyMag)
        assertEquals(auto.skyMag,sky(manual,bright,near,"moonAlt" to "-2").skyMag,1e-8)
        assertEquals(auto.skyMag,sky(manual,near,"illumination" to "0").skyMag,1e-8)
        assertTrue(full.surface(2000.0,0.0) > full.surface(-2000.0,0.0))
        val dark = rig("moon" to "off").next()
        val fields = ObservationFiles.MAIN_HEADER.split(',').zip(ObservationFiles.mainRow(dark).split(',')).toMap()
        assertEquals("",fields["moon_alt_deg"])
        assertEquals("",fields["moon_distance_deg"])
        val city = rig("sky" to "16.5").next()
        val moon = rig(manual,bright,near).next()
        fun mean(o: Observation) = o.main.raw16.sumOf { (it.toInt() and 65535).toDouble() } / o.main.raw16.size
        assertEquals(100.0,city.main.backgroundElectrons/dark.main.backgroundElectrons,0.1)
        assertTrue(mean(moon) > mean(dark)+80)
        assertTrue(mean(city) > mean(moon))
        assertTrue(city.guide.exposure!!.backgroundElectrons > dark.guide.exposure!!.backgroundElectrons)
    }

    @Test fun sameSeedSamePhotonsAndClock() {
        val a = rig().next()
        val b = rig().next()
        assertArrayEquals(a.main.raw16,b.main.raw16)
        assertArrayEquals(a.guide.exposure!!.frame.data,b.guide.exposure!!.frame.data)
        assertEquals(a.main.frame.timestampMs,a.guide.exposure!!.frame.timestampMs)
        assertEquals(4L,a.guide.index)
        assertEquals(LockState.LOCKED,a.guide.state)
        assertTrue(a.detected.size >= 6)
        assertFalse(a.main.raw16.contentEquals(rig("seed" to "321").next().main.raw16))
    }

    @Test fun independentShuttersSpanBoundariesAndDropsDoNotReuseFrames() {
        val obs = rig("main.seconds" to "2.5","guide.seconds" to "1.0","dropEvery" to "2")
        val times = mutableListOf<Double>()
        val a = obs.next { times.add(it.seconds) }
        val b = obs.next { times.add(it.seconds) }
        assertEquals(listOf(1.0,2.0,3.0,4.0,5.0),times)
        assertEquals(LockState.DROPPED,a.guide.state)
        assertNull(a.guide.exposure)
        assertEquals(Pulse(),a.guide.pulse)
        assertEquals(LockState.LOCKED,b.guide.state)
        assertEquals(2L,b.lost)
    }

    @Test fun twoSensorsObserveTheSameMountThroughDifferentOptics() {
        val result = rig("guide.seconds" to "6","guiding" to "false").next()
        val guide = result.guide.exposure!!
        val delta = guide.pointing - result.main.pointing
        assertEquals(240.0,delta.east,1e-8)
        assertEquals(-180.0,delta.north,1e-8)
        assertEquals(result.main.trailRms,guide.trailRms,1e-8)
        assertNotEquals(guide.frame.width,result.main.frame.width)
    }

    @Test fun slowGuideShutterDoesNotForceExposuresOrReuseAFrame() {
        val rig = rig("main.seconds" to "0.5","guide.seconds" to "1.5")
        assertEquals(LockState.EXPOSING,rig.next().guide.state)
        assertNull(rig.next().guide.exposure)
        val completed = rig.next()
        assertEquals(1L,completed.guide.index)
        assertEquals(completed.main.frame.timestampMs,completed.guide.exposure!!.frame.timestampMs)
        assertEquals(LockState.EXPOSING,rig.next().guide.state)
    }

    @Test fun feedbackReducesMeasuredAndTrueMotionWithRotatedGuider() {
        fun run(guided: Boolean): Pair<Double,Double> {
            val rig = rig("guiding" to guided.toString(), "guide.angle" to "97", "pe" to "18", "period" to "100")
            val frames = List(6) { rig.next() }
            val last = frames.last()
            assertEquals(0L,last.lost)
            if (!guided) assertTrue(frames.all { it.guide.pulse == Pulse() })
            return last.rms!! to frames.sumOf { it.main.trailRms }
        }
        val (on,trail) = run(true)
        val (off,untracked) = run(false)
        assertTrue("RMS on=$on off=$off",on < off/2)
        assertTrue("trail on=$trail off=$untracked",trail < untracked)
    }

    @Test fun trackingOffTrailsAndBelowHorizonCannotLock() {
        val trailing = rig("tracking" to "false","guiding" to "false").next()
        assertTrue(trailing.main.trailRms > 20)
        val below = rig("dec" to "-85").next()
        assertTrue(below.main.sky.altitude < 0 && below.main.backgroundElectrons == 0.0)
        assertTrue(below.detected.isEmpty())
        assertEquals(LockState.LOST,below.guide.state)
        assertNull(below.rms)
    }

    @Test fun decBacklashConsumesReverseMotionAndPerfectTrackingStaysStill() {
        val mount = EquatorialMount(Scenario(mapOf("pe" to "0","drift" to "0","azError" to "0",
            "altError" to "0","backlash" to "3")))
        assertTrue(mount.pointing(300.0).length < 1e-6)
        mount.pulse(0.0, Offset(north=4.0),1000.0)
        assertEquals(4.0,mount.pointing(1.0).north,1e-6)
        mount.pulse(1.0, Offset(north=-2.0),1000.0)
        assertEquals(4.0,mount.pointing(2.0).north,1e-6)
        mount.pulse(2.0, Offset(north=-2.0),1000.0)
        assertEquals(3.0,mount.pointing(3.0).north,1e-6)
        val p = mount.fieldAfterTurn(15.0,30.0)
        assertTrue(Projection.separationDeg(56.75,24.1167,p.raDeg,p.decDeg)>12)
    }

    @Test fun headlessExportIncludesEveryShutterAndUnsignedFits() {
        val dir = java.nio.file.Files.createTempDirectory("observatory-test").toFile()
        try {
            val c = Scenario(mapOf("dropEvery" to "2"))
            runBatch(c,1,dir,"all",PrintStream(ByteArrayOutputStream()))
            assertEquals(2,dir.resolve("main.csv").readLines().size)
            assertEquals(5,dir.resolve("guide.csv").readLines().size)
            assertTrue(dir.resolve("guide-3.png").isFile)
            assertFalse(dir.resolve("guide-4.fits").exists())
            val bytes = dir.resolve("main-1.fits").readBytes()
            assertEquals(0,bytes.size%2880)
            val header = String(bytes,0,2880,Charsets.US_ASCII)
            assertTrue(header.startsWith("SIMPLE  =                    T"))
            assertTrue(header.contains("BZERO   =                32768"))
            val raw = Observatory(c,survey).next().main.raw16
            for (i in raw.indices step 501) {
                val hi = bytes[2880+i*2].toInt() and 255
                val lo = bytes[2881+i*2].toInt() and 255
                assertEquals(raw[i].toInt() and 65535, ((hi shl 8) or lo) xor 32768)
            }
            assertThrows(IllegalArgumentException::class.java) { runBatch(c,1,dir,"none",System.out) }
        } finally { dir.deleteRecursively() }
    }
}
