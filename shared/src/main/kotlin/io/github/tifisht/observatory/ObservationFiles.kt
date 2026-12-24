package io.github.tifisht.observatory

import java.io.BufferedOutputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import java.util.Properties
import kotlin.math.roundToLong

/** File formats shared by Android's document picker and the desktop runner. */
object ObservationFiles {
    fun readConfig(stream: InputStream): Map<String, String> {
        val props = Properties()
        stream.bufferedReader().use { props.load(it) }
        return props.stringPropertyNames().associateWith { props.getProperty(it) }
    }

    fun settings(config: Scenario) =
        config.values.entries.joinToString("\n", postfix = "\n") { "${it.key}=${it.value}" }

    const val MAIN_HEADER = "frame,end_s,utc_end_ms,alt_deg,az_deg,sun_alt_deg,moon_fraction,moon_alt_deg," +
        "moon_distance_deg,sky_mag_arcsec2,sky_e_px,stars,axis_e_arcsec,axis_n_arcsec,trail_rms_arcsec," +
        "guide_frames,guide_rms_arcsec,misses"
    const val GUIDE_HEADER = "frame,end_s,state,x_px,y_px,snr,hfd_px,measured_e_arcsec,measured_n_arcsec," +
        "ra_ms,dec_ms,axis_e_arcsec,axis_n_arcsec"

    private fun row(vararg fields: Any?) = fields.joinToString(",") {
        when (it) {
            null -> ""
            is Double -> String.format(Locale.ROOT, "%.6f", it)
            else -> it.toString()
        }
    }
    fun mainRow(o: Observation): String = with(o.main) {
        row(frame.seq, o.seconds, frame.timestampMs, sky.altitude, sky.azimuth, sky.sunAlt, sky.fraction,
            sky.moonAlt.takeIf { sky.moonEnabled }, sky.distance.takeIf { sky.moonEnabled },
            sky.skyMag, backgroundElectrons, o.detected.size, pointing.east,
            pointing.north, trailRms, o.guide.index, o.rms, o.lost)
    }
    fun guideRow(g: GuideReading) = with(g) {
        row(index, seconds, state, star?.x, star?.y, star?.snr, star?.hfd, measured?.east, measured?.north,
            pulse.raMs, pulse.decMs, exposure?.pointing?.east, exposure?.pointing?.north)
    }

    /** FITS unsigned 16-bit convention, primary HDU only. Caller owns the stream. */
    fun fits(photo: Exposure, scope: Telescope, stream: OutputStream) {
        val out = DataOutputStream(BufferedOutputStream(stream))
        val header = StringBuilder()
        fun card(key: String, value: Any) {
            val field = if (value is String) "'$value'" else value.toString().padStart(20)
            header.append((key.padEnd(8) + "= " + field).padEnd(80))
        }
        card("SIMPLE", 'T')
        card("BITPIX", 16)
        card("NAXIS", 2)
        card("NAXIS1", scope.width)
        card("NAXIS2", scope.height)
        card("BZERO", 32768)
        card("BSCALE", 1)
        card("INSTRUME", "OnStepGuider simulator")
        card("EXPTIME", scope.seconds)
        card("FOCALLEN", scope.focalMm)
        card("XPIXSZ", scope.pixelUm)
        card("YPIXSZ", scope.pixelUm)
        val start = photo.frame.timestampMs - (scope.seconds*1000).roundToLong()
        val date = Scenario.formatUtc(start).dropLast(1) + "." + ((start%1000+1000)%1000).toString().padStart(3,'0')
        card("DATE-OBS", date)
        header.append("END")
        out.write(header.toString().padEnd(2880).toByteArray(Charsets.US_ASCII))
        for (pixel in photo.raw16) out.writeShort(pixel.toInt() xor 0x8000)
        out.write(ByteArray((2880-photo.raw16.size*2%2880)%2880))
        out.flush()
    }
}
