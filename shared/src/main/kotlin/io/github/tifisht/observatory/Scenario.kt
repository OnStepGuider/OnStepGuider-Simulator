package io.github.tifisht.observatory

import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlin.math.*

/** Single schema for the two editors, CLI validation and portable scenario files. */
data class Parameter(
    val group: String, val key: String, val label: String, val initial: String,
    val range: ClosedFloatingPointRange<Double>? = null, val integer: Boolean = false,
    val options: Map<String, String> = emptyMap(),
)

data class Telescope(
    val width: Int, val height: Int, val focalMm: Double, val apertureMm: Double,
    val pixelUm: Double, val seconds: Double, val angleDeg: Double, val readNoise: Double,
    val fullWell: Double, val focusPx: Double,
) {
    val scale = 206.264806 * pixelUm / focalMm
    val fieldWidth = width * scale / 3600
    val fieldHeight = height * scale / 3600
    val radius = hypot(fieldWidth, fieldHeight) / 2
    val cosA = cos(Math.toRadians(angleDeg))
    val sinA = sin(Math.toRadians(angleDeg))
}

class Scenario(overrides: Map<String, String> = emptyMap()) {
    companion object {
        val targets = linkedMapOf(
            "M45" to RaDec(56.75, 24.1167), "M42" to RaDec(83.8221, -5.3911),
            "M31" to RaDec(10.6847, 41.2688), "M13" to RaDec(250.423, 36.461),
        )
        val skies = linkedMapOf("暗夜" to "21.5","郊区" to "20.0","城区" to "18.0","市中心" to "16.5")
        val manualMoon = setOf("illumination","moonAlt","moonDistance")
        fun target(name: String): Map<String, String> {
            val center = requireNotNull(targets[name]) { "未知目标 $name" }
            return mapOf("ra" to center.raDeg.toString(), "dec" to center.decDeg.toString(),
                "utc" to if (name == "M13") "2025-06-25T14:00:00Z" else "2025-12-20T13:00:00Z")
        }

        val parameters = buildList {
            var group = "天空"
            fun number(key: String, label: String, value: Number, min: Number, max: Number) {
                add(Parameter(group, key, label, value.toString(), min.toDouble()..max.toDouble(), value is Int))
            }
            fun choice(key: String, label: String, vararg values: Pair<String, String>) {
                add(Parameter(group, key, label, values.first().first, options = linkedMapOf(*values)))
            }
            number("sky", "光污染 · 天顶 mag/arcsec²", 21.5, 14, 22.5)
            choice("moon", "月光模式", "auto" to "自动", "off" to "关闭", "manual" to "手动")
            number("illumination", "月面照亮 %", 85.0, 0, 100)
            number("moonAlt", "月亮高度 °", 55.0, -90, 90)
            number("moonDistance", "距目标 °", 30.0, 0, 180)
            number("seeing", "视宁度 ″", 2.5, 0.3, 20)
            number("extinction", "大气消光 mag", 0.20, 0.01, 1)
            choice("faint", "统计补充暗星", "true" to "开", "false" to "关")
            group = "指向"
            number("ra", "赤经 °", 56.75, 0, 360)
            number("dec", "赤纬 °", 24.1167, -90, 90)
            add(Parameter(group, "utc", "起始时间 UTC", "2025-12-20T13:00:00Z"))
            number("latitude", "纬度 °", 30.0, -90, 90)
            number("longitude", "经度 °（东正）", 115.0, -180, 180)
            number("seed", "随机种子", 20251220, 0, Int.MAX_VALUE)
            group = "赤道仪"
            choice("tracking", "恒星时跟踪", "true" to "开", "false" to "关")
            choice("guiding", "闭环导星", "true" to "开", "false" to "关")
            number("pe", "周期误差 ±″", 12.0, 0, 180)
            number("period", "蜗杆周期 s", 240.0, 10, 1800)
            number("altError", "极轴高度误差 ′", 8.0, -300, 300)
            number("azError", "极轴方位误差 ′", 12.0, -300, 300)
            number("drift", "赤经漂移 ″/min", 1.0, -120, 120)
            number("backlash", "赤纬回差 ″", 2.0, 0, 120)
            number("guideRate", "导星速率 ×", 0.5, 0.1, 1)
            number("dropEvery", "每 N 帧丢一导星帧 · 0 关闭", 0, 0, 10000)
            for (main in listOf(true, false)) {
                group = if (main) "主镜" else "导星镜"
                val k = if (main) "main." else "guide."
                number(k+"seconds", "曝光 s", if (main) 6.0 else 1.5, 0.1, if (main) 600 else 60)
                number(k+"focal", "焦距 mm", if (main) 360.0 else 100.0, 25, 4000)
                number(k+"aperture", "口径 mm", if (main) 65.0 else 35.0, 5, 500)
                number(k+"pixel", "像元 μm", if (main) 5.0 else 4.0, 1, 15)
                number(k+"width", "宽 px", if (main) 864 else 640, 96, 2048)
                number(k+"height", "高 px", if (main) 576 else 480, 96, 1536)
                number(k+"angle", "相机旋转 °", if (main) 0.0 else 12.0, -360, 360)
                number(k+"noise", "读噪 e⁻", if (main) 3.0 else 5.0, 0, 100)
                number(k+"well", "饱和电荷 e⁻", if (main) 24000.0 else 6000.0, 100, 100000)
                number(k+"focus", "离焦 σ px", 0.0, 0, 8)
            }
            number("offsetE", "向东偏心 ′", 4.0, -120, 120)
            number("offsetN", "向北偏心 ′", -3.0, -120, 120)
        }
        val defaults = parameters.associate { it.key to it.initial }
        private fun utcFormat() = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT).apply {
            timeZone = TimeZone.getTimeZone("UTC")
            isLenient = false
        }
        fun formatUtc(ms: Long): String = utcFormat().format(java.util.Date(ms))
    }

    val values = defaults + overrides.mapValues { it.value.trim() }
    operator fun get(key: String) = values.getValue(key)
    fun num(key: String) = get(key).toDouble()
    fun enabled(key: String) = get(key) == "true"
    val epochMs: Long
    init {
        require(values.size == defaults.size) { "未知参数 ${overrides.keys - defaults.keys}" }
        for (p in parameters) {
            val v = get(p.key)
            if (p.options.isNotEmpty()) require(v in p.options) { "${p.key} 可选 ${p.options.keys}" }
            if (p.range != null) {
                val n = v.toDoubleOrNull()
                require(n != null && n in p.range && (!p.integer || v.toIntOrNull() != null)) {
                    "${p.label} 应为${if (p.integer) "整数 " else ""}${p.range}"
                }
            }
        }
        val fmt = utcFormat()
        val instant = runCatching { fmt.parse(get("utc")) }.getOrNull()
        require(instant != null && fmt.format(instant) == get("utc")) { "UTC 格式示例 2025-12-20T13:00:00Z" }
        epochMs = instant.time
    }
    val site = Coordinates.Site(num("latitude"), num("longitude"))
    val center = RaDec(num("ra"), num("dec"))
    val seed = get("seed").toLong()
    private fun scope(k: String) = Telescope(get(k+"width").toInt(), get(k+"height").toInt(),
        num(k+"focal"), num(k+"aperture"), num(k+"pixel"), num(k+"seconds"), num(k+"angle"),
        num(k+"noise"), num(k+"well"), num(k+"focus"))
    val main = scope("main.")
    val guide = scope("guide.")
    init {
        require(main.radius <= 12 && guide.radius <= 12) { "每台相机的对角视场须小于等于 24°" }
        require(main.seconds / guide.seconds <= 300) { "每次主镜曝光最多 300 次导星曝光" }
    }
}
