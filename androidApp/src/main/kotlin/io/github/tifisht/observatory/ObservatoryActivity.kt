package io.github.tifisht.observatory

import android.graphics.Bitmap
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.ComponentActivity
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ObservatoryActivity : ComponentActivity() {
    private val running = mutableStateOf(false)

    override fun onStop() {
        running.value = false
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                ObservatoryScreen(running, ::finish)
            }
        }
    }
}

private fun Double.fixed(n: Int = 1) = String.format(Locale.ROOT, "%.${n}f", this)
private fun Exposure.bitmap(): ImageBitmap =
    Bitmap.createBitmap(preview(),frame.width,frame.height,Bitmap.Config.ARGB_8888).asImageBitmap()

private data class Snapshot(
    val result: Observation, val main: ImageBitmap, val guide: ImageBitmap?,
    val readings: List<GuideReading>, val guideCsv: String,
)

private fun Observatory.snapshot(job: Job): Snapshot {
    val readings = mutableListOf<GuideReading>()
    val csv = StringBuilder().appendLine(ObservationFiles.GUIDE_HEADER)
    val result = next {
        job.ensureActive()
        csv.appendLine(ObservationFiles.guideRow(it))
        readings.add(it.copy(exposure = null))
    }
    return Snapshot(result,result.main.bitmap(),result.guide.exposure?.bitmap(),readings,csv.toString())
}

@Composable
private fun ObservatoryScreen(runState: MutableState<Boolean>, back: () -> Unit) {
    var running by runState
    val context = LocalContext.current
    val colors = Palette
    var config by remember { mutableStateOf(Scenario()) }
    var editor by remember { mutableStateOf(false) }
    var reset by remember { mutableIntStateOf(0) }
    var step by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var snapshot by remember { mutableStateOf<Snapshot?>(null) }
    val survey = remember { lazy { SkySurvey.load { context.assets.open(it) } } }
    var rig by remember(reset) { mutableStateOf<Observatory?>(null) }
    val history = remember(reset) { mutableStateListOf<GuideReading>() }
    val scope = rememberCoroutineScope()
    fun restart(c: Scenario) {
        running = false
        config = c
        snapshot = null
        busy = true
        reset++
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val frozen = snapshot
        if (uri != null && frozen != null) scope.launch {
            val data = frozen.result
            val scenario = config
            val message = try {
                withContext(Dispatchers.IO) {
                    ZipOutputStream(checkNotNull(context.contentResolver.openOutputStream(uri))).use { zip ->
                        fun entry(name: String, write: () -> Unit) {
                            zip.putNextEntry(ZipEntry(name))
                            write()
                            zip.closeEntry()
                        }
                        entry("scenario.properties") { zip.write(ObservationFiles.settings(scenario).toByteArray()) }
                        entry("guide.csv") { zip.write(frozen.guideCsv.toByteArray()) }
                        entry("main.csv") {
                            zip.write((ObservationFiles.MAIN_HEADER + "\n" + ObservationFiles.mainRow(data) + "\n").toByteArray())
                        }
                        entry("main.fits") { ObservationFiles.fits(data.main, scenario.main, zip) }
                        data.guide.exposure?.let { photo ->
                            entry("guide.fits") { ObservationFiles.fits(photo, scenario.guide, zip) }
                        }
                    }
                }
                "快照已保存"
            } catch (e: Exception) { "导出失败 · ${e.message}" }
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }
    LaunchedEffect(reset,step) {
        busy = true
        error = null
        try {
            val current = rig ?: withContext(Dispatchers.Default) {
                Observatory(config,survey.value)
            }.also { rig = it }
            do {
                val data = withContext(Dispatchers.Default) { current.snapshot(coroutineContext.job) }
                snapshot = data
                history.addAll(data.readings)
                while (history.size > 90) history.removeAt(0)
                if (running) delay(40)
            } while (running)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: e.javaClass.simpleName
            running = false
        } finally { busy = false }
    }

    BackHandler(editor) { editor = false }
    if (editor) {
        ScenarioEditor(config, { editor = false }) {
            editor = false
            restart(it)
        }
        return
    }
    val result = snapshot?.result
    val screen = LocalConfiguration.current
    val scale = LocalDensity.current.fontScale
    val compact = screen.screenWidthDp < 620*scale || screen.screenHeightDp < 355*scale
    Column(Modifier.fillMaxSize().background(colors.bgDeep).safeDrawingPadding()
        .padding(horizontal = 12.dp, vertical = 4.dp),verticalArrangement = Arrangement.spacedBy(if (compact) 3.dp else 6.dp)) {
        Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            IconButton(back) { Icon(Icons.AutoMirrored.Rounded.ArrowBack,"返回",tint = colors.textPrimary) }
            Column(Modifier.weight(1f)) {
                Text("观测仿真",fontWeight = FontWeight.Bold,fontSize = if (compact) 15.sp else 18.sp,
                    color = colors.textPrimary,maxLines = 1)
                if (!compact) Text("离线  ·  T + ${result?.seconds?.fixed() ?: "0"} s",fontSize = 11.sp,color = colors.accent,
                    maxLines = 1)
            }
            IconButton(enabled = result != null && !busy, onClick = {
                export.launch("observatory-${result?.main?.frame?.seq}.zip")
            }) { Icon(Icons.Rounded.FileDownload,"导出快照",tint = if (busy) colors.textMuted else colors.textSecondary) }
            IconButton(enabled = !busy, onClick = { restart(config) }) {
                Icon(Icons.Rounded.Refresh,"重置仿真",tint = if (busy) colors.textMuted else colors.textSecondary)
            }
            Action(if (compact) "设置" else "环境与设备", enabled = !busy) { editor = true }
            Action("单帧", enabled = !busy) { step++ }
            Action(if (running) "暂停" else if (compact) "运行" else "连续运行",selected = true,enabled = running || !busy) {
                running = !running
                if (running) step++
            }
        }
        val sky = result?.main?.sky
        val warning = when {
            sky == null -> ""
            sky.altitude <= 0 -> "目标在地平线下"
            sky.sunAlt > -18 -> "晨昏或白天"
            else -> ""
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
            val target = Scenario.targets.entries.firstOrNull { it.value == config.center }?.key ?: "自定指向"
            Text(target, color = colors.accent,fontSize = 14.sp,lineHeight = 16.sp,fontWeight = FontWeight.Bold)
            if (sky != null) {
                if (compact) Stat("T +","${result.seconds.fixed()} s")
                if (warning.isNotEmpty()) Text(warning,color = colors.warn,fontSize = 13.sp)
                Stat("高度", "${sky.altitude.fixed()}°")
                Stat("方位", "${sky.azimuth.fixed()}°")
                Stat("天光", "${sky.skyMag.fixed(2)} mag/arcsec²")
                if (!sky.moonEnabled) Stat("月光","关闭") else {
                    Stat("月面", "${(sky.fraction*100).fixed(0)}%")
                    Stat("月高", "${sky.moonAlt.fixed()}°")
                    Stat("角距", "${sky.distance.fixed()}°")
                }
            }
        }
        if (result == null) {
            Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment = Alignment.Center) {
                Text(error ?: "正在读取离线星图并生成首帧…",color = colors.textSecondary)
            }
        } else {
            val g = result.guide
            val locked = g.star != null || g.state == LockState.EXPOSING
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LensPanel("主镜",config.main,result.main.frame.seq,snapshot?.main,null,
                    "检出 ${result.detected.size} 星     轨迹 RMS ${result.main.trailRms.fixed(2)}″",
                    Modifier.weight(1f),compact)
                LensPanel("导星镜",config.guide,g.index,snapshot?.guide,g.star,
                    g.state.title + (g.star?.let { "     SNR ${it.snr.fixed()}     HFD ${it.hfd.fixed(2)} px" } ?: ""),
                    Modifier.weight(1f),compact, warn = !locked)
            }
            Row(Modifier.fillMaxWidth().background(colors.surface, RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp,vertical = if (compact) 4.dp else 7.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (compact) Stat("RMS",result.rms?.let { "${it.fixed(2)}″" } ?: "—") else Column {
                    Text("导星 RMS",color = colors.textSecondary,fontSize = 11.sp)
                    Text(result.rms?.let { "${it.fixed(2)}″" } ?: "—",color = colors.textPrimary,
                        fontSize = 19.sp,fontWeight = FontWeight.Bold)
                }
                Trace(history, Modifier.weight(1f).height(if (compact) 30.dp else 40.dp))
                Column {
                    Stat("RA", "${g.pulse.raMs.fixed(0)} ms", colors.raColor)
                    Stat("DEC", "${g.pulse.decMs.fixed(0)} ms", colors.decColor)
                }
                Stat("丢失", "${result.lost}")
            }
            if (error != null) Text(error.orEmpty(), color = colors.danger, fontSize = 12.sp)
        }
    }
}

@Composable
private fun Stat(title: String, value: String, color: Color = Palette.textSecondary) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp),verticalAlignment = Alignment.CenterVertically) {
        Text(title,color = color,fontSize = 12.sp,lineHeight = 16.sp,maxLines = 1)
        Text(value,color = Palette.textPrimary,fontSize = 13.sp,lineHeight = 16.sp,maxLines = 1)
    }
}

@Composable
private fun Action(title: String, selected: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val c = Palette
    Surface(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(10.dp),
        color = if (selected) c.accentFill else c.surfaceElevated,
        modifier = Modifier.heightIn(min = 40.dp)) {
        Box(Modifier.padding(horizontal = 13.dp,vertical = 8.dp),contentAlignment = Alignment.Center) {
            Text(title, color = when { !enabled -> c.textMuted; selected -> c.onAccent; else -> c.textPrimary },
                fontSize = 13.sp,lineHeight = 17.sp,fontWeight = FontWeight.Medium,maxLines = 1)
        }
    }
}

@Composable
private fun LensPanel(name: String, lens: Telescope, index: Long, image: ImageBitmap?, star: Star?,
                      details: String, modifier: Modifier, compact: Boolean, warn: Boolean = false) {
    val c = Palette
    Column(modifier.fillMaxHeight().background(c.surface, RoundedCornerShape(12.dp)).padding(if (compact) 5.dp else 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.SpaceBetween) {
            Text("$name  ·  #$index",Modifier.weight(1f),color = c.textPrimary,fontWeight = FontWeight.Bold,
                fontSize = 13.sp,lineHeight = 16.sp,maxLines = 1)
            Text(if (compact) "${lens.seconds} s" else "${lens.focalMm.fixed(0)} mm  /  ${lens.seconds} s  /  ${lens.scale.fixed(2)}″/px",
                color = c.textSecondary,fontSize = 12.sp,lineHeight = 16.sp,maxLines = 1)
        }
        Box(Modifier.fillMaxWidth().weight(1f).background(Color.Black),contentAlignment = Alignment.Center) {
            if (image == null) Text(if (warn) "未收到画面" else "曝光中…",
                color = if (warn) c.warn else c.textSecondary,fontSize = 14.sp) else {
                Image(image,name,Modifier.fillMaxSize())
                if (star != null) Canvas(Modifier.fillMaxSize()) {
                    val z = minOf(size.width/lens.width,size.height/lens.height)
                    val pos = androidx.compose.ui.geometry.Offset(
                        size.width/2 + (star.x-lens.width/2).toFloat()*z,
                        size.height/2 + (star.y-lens.height/2).toFloat()*z)
                    drawCircle(c.accent,9.dp.toPx(),pos,style = Stroke(1.dp.toPx()))
                }
            }
        }
        Text(details,Modifier.horizontalScroll(rememberScrollState()),color = if (warn) c.warn else c.textSecondary,
            fontSize = 12.sp,lineHeight = 16.sp,maxLines = 1,
            overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Trace(history: List<GuideReading>, modifier: Modifier) {
    val c = Palette
    Canvas(modifier) {
        val scale = size.height / (2.2 * (history.maxOfOrNull { it.measured?.length ?: 0.0 } ?: 0.0)
            .coerceAtLeast(2.0)).toFloat()
        fun point(i: Int, v: Double) = androidx.compose.ui.geometry.Offset(
            size.width*(i+90-history.size)/89, size.height/2 - v.toFloat()*scale)
        drawLine(c.border, androidx.compose.ui.geometry.Offset(0f,size.height/2),
            androidx.compose.ui.geometry.Offset(size.width,size.height/2),1.dp.toPx())
        for (i in 1 until history.size) {
            val a = history[i-1].measured ?: continue
            val b = history[i].measured ?: continue
            drawLine(c.raColor,point(i-1,a.east),point(i,b.east),1.5.dp.toPx())
            drawLine(c.decColor,point(i-1,a.north),point(i,b.north),1.5.dp.toPx())
        }
    }
}

@Composable
private fun ScenarioEditor(config: Scenario, close: () -> Unit, apply: (Scenario) -> Unit) {
    val c = Palette
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf(config.values) }
    var group by remember { mutableStateOf("天空") }
    var error by remember { mutableStateOf<String?>(null) }
    val load = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                draft = withContext(Dispatchers.IO) {
                    Scenario(ObservationFiles.readConfig(checkNotNull(ctx.contentResolver.openInputStream(uri)))).values
                }
                error = null
            } catch (e: Exception) { error = "导入失败 · ${e.message}" }
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) scope.launch {
            try {
                val text = ObservationFiles.settings(Scenario(draft))
                withContext(Dispatchers.IO) {
                    checkNotNull(ctx.contentResolver.openOutputStream(uri)).use { it.write(text.toByteArray()) }
                }
                error = null
            } catch (e: Exception) { error = "保存失败 · ${e.message}" }
        }
    }
    Column(Modifier.fillMaxSize().background(c.bgDeep).safeDrawingPadding().imePadding()
        .padding(horizontal = 14.dp,vertical = 6.dp),verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconButton(close) { Icon(Icons.AutoMirrored.Rounded.ArrowBack,"取消",tint = c.textPrimary) }
            Text("环境与设备",Modifier.weight(1f),fontWeight = FontWeight.Bold,color = c.textPrimary,fontSize = 17.sp)
            Action("导入") { load.launch(arrayOf("*/*")) }
            Action("保存") { save.launch("scenario.properties") }
            Action("应用并重置",selected = true) {
                try { apply(Scenario(draft)) } catch (e: IllegalArgumentException) { error = e.message }
            }
        }
        if (error != null) Text(error.orEmpty(),color = c.danger,fontSize = 13.sp)
        Row(Modifier.weight(1f).fillMaxWidth(),horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (section in Scenario.parameters.map { it.group }.distinct()) {
                    Action(section, selected = group == section) { group = section }
                }
            }
            key(group) {
                Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (group == "指向" || group == "天空") {
                        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for ((id,pos) in Scenario.targets) {
                                val chosen = draft["ra"]?.toDoubleOrNull() == pos.raDeg && draft["dec"]?.toDoubleOrNull() == pos.decDeg
                                Action(id,selected = chosen) { draft = draft + Scenario.target(id) }
                            }
                        }
                        Text("选择目标会同步设置坐标和 UTC。",fontSize = 12.sp,color = c.textMuted)
                    }
                    if (group == "天空") {
                        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for ((label,mag) in Scenario.skies) {
                                Action(label,selected = draft["sky"] == mag) { draft = draft + ("sky" to mag) }
                            }
                        }
                    }
                    for (p in Scenario.parameters.filter { it.group == group }) {
                        if (draft["moon"] != "manual" && p.key in Scenario.manualMoon) continue
                        key(p.key) {
                            Row(Modifier.fillMaxWidth().background(c.surface,RoundedCornerShape(10.dp)).padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(p.label,Modifier.weight(1f),color = c.textPrimary,fontSize = 14.sp)
                                if (p.options.isNotEmpty()) {
                                    for ((value,name) in p.options) {
                                        Action(name,selected = draft[p.key] == value) { draft = draft + (p.key to value) }
                                    }
                                } else {
                                    androidx.compose.foundation.text.BasicTextField(
                                        draft.getValue(p.key), { draft = draft + (p.key to it) }, singleLine = true,
                                        textStyle = androidx.compose.ui.text.TextStyle(color = c.textPrimary,fontSize = 15.sp),
                                        cursorBrush = androidx.compose.ui.graphics.SolidColor(c.accent),
                                        modifier = Modifier.width(if (p.key == "utc") 214.dp else 124.dp)
                                            .background(c.surfaceInput,RoundedCornerShape(8.dp)).padding(12.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
