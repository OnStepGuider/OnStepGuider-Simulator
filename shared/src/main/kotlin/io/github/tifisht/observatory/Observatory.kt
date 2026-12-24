package io.github.tifisht.observatory

import kotlin.math.*

enum class LockState(val title: String) {
    LOCKED("已锁星"), LOST("未锁星"), DROPPED("丢帧"), MONITOR("只测量"), EXPOSING("曝光中"),
}
data class GuideReading(
    val index: Long, val seconds: Double, val exposure: Exposure?, val state: LockState,
    val star: Star? = null, val measured: Offset? = null, val pulse: Pulse = Pulse(),
)
data class Observation(
    val main: Exposure, val detected: List<Star>, val guide: GuideReading, val seconds: Double,
    val rms: Double?, val lost: Long,
)

/** One deterministic virtual clock, two independent shutters. Single-thread confined.
 * Nothing here publishes to an external camera or sends commands to hardware.
 */
class Observatory(val config: Scenario, survey: SkySurvey) {
    private val mount = EquatorialMount(config)
    private val main = VirtualCamera(config, config.main, survey, false)
    private val guide = VirtualCamera(config, config.guide, survey, true)
    private val mainDetector = StarDetector()
    private val detector = StarDetector()
    private val ra = GuideController(minMove = 0.05)
    private val dec = GuideController(minMove = 0.05)
    private val guidePath = mutableListOf<Sample>()
    private var lock: Star? = null
    private var previous: Star? = null
    private var mainIndex = 0L
    private var guideIndex = 0L
    private var now = 0.0
    private var misses = 0L
    private var squared = 0.0
    private var count = 0L

    /** Advance exactly one primary exposure. Intermediate guide frames can be streamed to disk. */
    fun next(onGuide: (GuideReading) -> Unit = {}): Observation {
        val path = mutableListOf<Sample>()
        var last: GuideReading? = null
        val end = (++mainIndex)*config.main.seconds
        while (now < end - 1e-8) {
            val guideEnd = (guideIndex+1)*config.guide.seconds
            val boundary = min(end, guideEnd)
            val duration = boundary-now
            val cadence = if (config.enabled("tracking")) 0.35 else (config.main.scale/18).coerceAtMost(0.35)
            val n = ceil(duration/cadence).toInt().coerceIn(1, 256)
            val dt = duration/n
            repeat(n) {
                val s = Sample(mount.pointing(now+(it+0.5)*dt), dt)
                path.add(s)
                guidePath.add(s)
            }
            now = boundary
            if (guideEnd <= boundary+1e-8) {
                val reading = guideStep(++guideIndex)
                last = reading
                guidePath.clear()
                onGuide(reading)
            }
        }
        val photo = main.expose(mainIndex,end,path)
        return Observation(photo, mainDetector.detect(photo.frame, maxStars = 100),
            last ?: GuideReading(guideIndex, end, null, LockState.EXPOSING),
            end, if (count == 0L) null else sqrt(squared/count), misses)
    }

    private fun guideStep(index: Long): GuideReading {
        val every = config["dropEvery"].toInt()
        if (every > 0 && index % every == 0L) {
            misses++
            return GuideReading(index, now, null, LockState.DROPPED)
        }
        val exposure = guide.expose(index, now, guidePath)
        val frame = exposure.frame
        val lastStar = previous
        val star = if (lastStar == null) {
            val stars = detector.detect(frame, maxStars = 50).filter {
                it.x in 14.0..frame.width-14.0 && it.y in 14.0..frame.height-14.0 && it.snr >= 5
            }
            val usable = stars.filterNot { it.saturated }.ifEmpty { stars }
            usable.maxByOrNull { it.snr / it.hfd.coerceAtLeast(1.0) }
        } else {
            detector.measureAt(frame, lastStar.x, lastStar.y)?.takeIf {
                it.snr >= 4 && hypot(it.x-lastStar.x,it.y-lastStar.y) < 6
            }
        }
        if (star == null) {
            misses++
            ra.reset()
            dec.reset()
            return GuideReading(index, now, exposure, LockState.LOST)
        }
        previous = star
        val anchor = lock ?: star.also { lock = it }
        val dx = star.x-anchor.x
        val dy = star.y-anchor.y
        val lens = config.guide
        // Infer corrections from measured centroids only. The simulated pointing is for scoring.
        val measured = Offset(dx*lens.cosA + dy*lens.sinA, dx*lens.sinA - dy*lens.cosA)*lens.scale
        squared += measured.length.pow(2)
        count++
        val enabled = config.enabled("guiding")
        val pulse = if (enabled) {
            val request = Offset(ra.result(measured.east/lens.scale), dec.result(measured.north/lens.scale))
            mount.pulse(now, request*lens.scale, min(2000.0, lens.seconds*1000))
        } else Pulse()
        return GuideReading(index, now, exposure, if (enabled) LockState.LOCKED else LockState.MONITOR,
            star, measured, pulse)
    }
}
