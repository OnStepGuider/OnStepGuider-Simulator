package io.github.tifisht.observatory

import java.awt.image.BufferedImage
import java.io.File
import java.io.FileNotFoundException
import java.io.PrintStream
import javax.imageio.ImageIO
import kotlin.system.exitProcess

internal fun desktopSurvey() = SkySurvey.load { path ->
    SkySurvey::class.java.getResourceAsStream("/$path") ?: throw FileNotFoundException(path)
}

internal fun Exposure.previewImage() =
    BufferedImage(frame.width, frame.height, BufferedImage.TYPE_INT_RGB).also {
        it.setRGB(0, 0, frame.width, frame.height, preview(), 0, frame.width)
    }

private const val USAGE = """OnStepGuider Simulator (Java 17)
  --gui                    interactive observatory
  --preset M45|M31|M42|M13 set target and UTC
  --config FILE            read scenario.properties
  --set KEY=VALUE          override one setting (repeatable, left to right)
  --seed N                 same as --set seed=N
  --frames N               number of primary exposures (default 1)
  --out DIR                new or empty directory (default sim-<timestamp>)
  --images last|all|none   preview PNG and raw FITS (default last)
  --list                   print all default settings
  --help
"""

internal fun savePhoto(folder: File, stem: String, photo: Exposure, scope: Telescope) {
    ImageIO.write(photo.previewImage(), "png", folder.resolve("$stem.png"))
    folder.resolve("$stem.fits").outputStream().use { ObservationFiles.fits(photo, scope, it) }
}

internal fun runBatch(config: Scenario, frames: Int, folder: File, images: String, log: PrintStream) {
    require(frames > 0) { "--frames must be positive" }
    require(images in setOf("last", "all", "none")) { "Invalid --images" }
    require(folder.mkdirs() || folder.list()?.isEmpty() == true) { "Output must be a new or empty directory: $folder" }
    val survey = desktopSurvey()
    log.println("HYG bright stars=${survey.mapStarCount}, total=${survey.stars.size}, extended=${survey.extended.size}")
    val sim = Observatory(config, survey)
    folder.resolve("scenario.properties").writeText(ObservationFiles.settings(config))
    folder.resolve("main.csv").bufferedWriter().use { main ->
        folder.resolve("guide.csv").bufferedWriter().use { guide ->
            main.appendLine(ObservationFiles.MAIN_HEADER)
            guide.appendLine(ObservationFiles.GUIDE_HEADER)
            repeat(frames) { i ->
                val result = sim.next {
                    guide.appendLine(ObservationFiles.guideRow(it))
                    if (images == "all" && it.exposure != null)
                        savePhoto(folder, "guide-${it.index}", it.exposure, config.guide)
                }
                main.appendLine(ObservationFiles.mainRow(result))
                if (images == "all") savePhoto(folder, "main-${i+1}", result.main, config.main)
                if (i == frames-1) {
                    if (images == "last") {
                        savePhoto(folder, "main", result.main, config.main)
                        result.guide.exposure?.let { savePhoto(folder, "guide", it, config.guide) }
                    }
                    log.println(ObservationFiles.MAIN_HEADER)
                    log.println(ObservationFiles.mainRow(result))
                    log.println("Guide: ${result.guide.state}. Output: ${folder.absolutePath}")
                }
            }
        }
    }
}

fun main(args: Array<String>) {
    var gui = false
    val values = mutableMapOf<String,String>()
    var frames = 1
    var folder = File("sim-${System.currentTimeMillis()}")
    var images = "last"
    try {
        val rest = args.iterator()
        while (rest.hasNext()) {
            val key = rest.next()
            fun value(): String {
                require(rest.hasNext()) { "Missing value for $key" }
                return rest.next()
            }
            when (key) {
                "--help", "-h" -> return println(USAGE)
                "--list" -> return print(ObservationFiles.settings(Scenario()))
                "--gui" -> gui = true
                "--frames" -> frames = value().toInt()
                "--out" -> folder = File(value())
                "--images" -> images = value()
                "--config" -> values.putAll(ObservationFiles.readConfig(File(value()).inputStream()))
                "--seed" -> values["seed"] = value()
                "--preset" -> values.putAll(Scenario.target(value()))
                "--set" -> {
                    val pair = value().split('=', limit = 2)
                    require(pair.size == 2) { "Expected --set key=value" }
                    values[pair[0]] = pair[1]
                }
                else -> error("Unknown argument $key. See --help")
            }
        }
        val config = Scenario(values)
        if (gui) launchDesktop(config) else runBatch(config, frames, folder, images, System.out)
    } catch (e: Exception) {
        System.err.println("Simulator: ${e.message}")
        exitProcess(2)
    }
}
