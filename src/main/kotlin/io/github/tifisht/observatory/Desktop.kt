package io.github.tifisht.observatory

import java.awt.*
import java.awt.image.BufferedImage
import java.util.Locale
import java.util.concurrent.Executors
import javax.swing.*
import javax.swing.border.EmptyBorder
import kotlin.math.roundToInt

private val ink = Color(0xE1EDF9)
private val bg = Color(0x0C1220)
private val panel = Color(0x172237)
private val mint = Color(0x68E2C6)
private val control = Color(0x23344E)
private val fontName = Font("Microsoft YaHei UI", Font.PLAIN, 14).family

private fun label(value: String, size: Int = 14, color: Color = ink) = JLabel(value).apply {
    foreground = color
    font = Font(fontName, Font.PLAIN, size)
}
private fun box(layout: LayoutManager, color: Color = bg, padding: Int = 0) = JPanel(layout).apply {
    background = color
    border = EmptyBorder(padding,padding,padding,padding)
}
private fun button(value: String, action: () -> Unit) = JButton(value).apply {
    setUI(javax.swing.plaf.basic.BasicButtonUI())
    font = Font(fontName, Font.PLAIN, 14)
    background = control
    foreground = ink
    border = EmptyBorder(8,8,8,8)
    cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
    addActionListener { action() }
    isRolloverEnabled = true
    model.addChangeListener { background = when {
        model.isSelected -> mint
        model.isRollover -> Color(0x344C6B)
        else -> control
    } }
}
private fun JButton.highlight(on: Boolean) {
    isSelected = on
    foreground = if (on) bg else ink
    background = if (on) mint else control
}

private class Viewer(private val nameText: String) : JPanel(BorderLayout()) {
    private var image: BufferedImage? = null
    private var lock: Star? = null
    private val caption = label(nameText, 15, mint)
    private val info = label("等待曝光")
    private val canvas = object : JPanel() {
        override fun paintComponent(g: Graphics) {
            super.paintComponent(g)
            val photo = image ?: return
            val zoom = minOf(width.toDouble()/photo.width, height.toDouble()/photo.height)
            val w = (photo.width*zoom).roundToInt()
            val h = (photo.height*zoom).roundToInt()
            (g as Graphics2D).setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            g.drawImage(photo, (width-w)/2, (height-h)/2, w, h, null)
            lock?.let {
                g.color = mint
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON)
                g.drawOval((width-w)/2 + (it.x*zoom).roundToInt()-9,
                    (height-h)/2 + (it.y*zoom).roundToInt()-9,18,18)
            }
        }
    }
    init {
        background = panel
        border = EmptyBorder(12,12,12,12)
        caption.border = EmptyBorder(0,0,10,0)
        info.border = EmptyBorder(10,0,0,0)
        canvas.background = Color.BLACK
        add(caption, BorderLayout.NORTH)
        add(canvas, BorderLayout.CENTER)
        add(info, BorderLayout.SOUTH)
    }
    fun showFrame(photo: BufferedImage?, lens: Telescope, details: String, star: Star? = null) {
        caption.text = "$nameText    ${lens.focalMm} mm   ·   ${lens.seconds} s   ·   %.2f″/px".fmt(lens.scale)
        info.text = details
        image = photo
        lock = star
        canvas.repaint()
    }
}

private fun String.fmt(vararg a: Any?) = String.format(Locale.ROOT, this, *a)

/** The worker owns the rig. The EDT owns the editable draft. */
internal class Dashboard(initial: Scenario) : JPanel(BorderLayout(14,14)) {
    private val worker = Executors.newSingleThreadExecutor { task ->
        Thread(task,"simulator").apply { isDaemon = true }
    }
    private val survey by lazy { desktopSurvey() }
    private var rig: Observatory? = null
    private val draft = initial.values.toMutableMap()
    private val editors = mutableMapOf<String,(String) -> Unit>()
    private val moonControls = mutableListOf<JComponent>()
    private val targets = mutableMapOf<String,JButton>()
    private val skies = mutableMapOf<String,JButton>()
    private val primary = Viewer("主镜")
    private val guider = Viewer("导星镜")
    private val status = label("正在加载离线星图…",15,mint)
    private val sky = label(" ")
    private val metrics = label(" ")
    private val run = button("连续运行") {
        if (running) stop() else {
            running = true
            step()
        }
    }
    private val once = button("单帧") { stop(); step() }
    private val resetControl = button("重置") { stop(); step(reset = true) }
    private var busy = false
    private var running = false

    init {
        background = bg
        run.highlight(true)
        border = EmptyBorder(16,16,16,16)
        add(box(BorderLayout()).apply {
            add(label("观测仿真    /    OnStepGuider",20),BorderLayout.WEST)
            add(box(FlowLayout(FlowLayout.RIGHT,6,0)).apply {
                add(run); add(once); add(resetControl)
                add(button("导入参数") { choose(false) })
                add(button("保存参数") { choose(true) })
            },BorderLayout.EAST)
        },BorderLayout.NORTH)
        val pages = CardLayout()
        val tabs = box(pages)
        val nav = box(GridLayout(1,0,4,0))
        val sections = mutableMapOf<String,JButton>()
        for ((section,fields) in Scenario.parameters.groupBy { it.group }) {
            val tab = button(section) {
                pages.show(tabs, section)
                sections.forEach { (name,b) -> b.highlight(name == section) }
            }
            tab.highlight(sections.isEmpty())
            sections[section] = tab
            nav.add(tab)
            val rows = box(GridLayout(0, 1, 0, 8),panel,10)
            if (section == "天空") rows.add(box(GridLayout(1,0,4,0),panel).apply {
                Scenario.skies.forEach { (text,v) ->
                    val preset = button(text) { fill(mapOf("sky" to v)); step() }
                    skies[v] = preset
                    add(preset)
                }
            })
            for (p in fields) {
                val editor: JComponent
                if (p.options.isEmpty()) {
                    val input = JTextField(draft.getValue(p.key), if (p.key == "utc") 16 else 9)
                    input.border = EmptyBorder(3,8,3,8)
                    input.caretColor = mint
                    input.disabledTextColor = Color(0x627590)
                    input.horizontalAlignment = SwingConstants.RIGHT
                    editors[p.key] = { input.text = it }
                    input.document.addDocumentListener(object : javax.swing.event.DocumentListener {
                        override fun changedUpdate(e: javax.swing.event.DocumentEvent?) = edit(p.key,input.text)
                        override fun insertUpdate(e: javax.swing.event.DocumentEvent?) = changedUpdate(e)
                        override fun removeUpdate(e: javax.swing.event.DocumentEvent?) = changedUpdate(e)
                    })
                    editor = input
                } else {
                    val choices = JPopupMenu()
                    lateinit var select: JButton
                    select = button("${p.options[draft[p.key]]}  ▼") { choices.show(select,0,select.height) }
                    for ((key,name) in p.options) {
                        choices.add(JMenuItem(name).apply {
                            preferredSize = Dimension(108,32)
                            font = Font(fontName,Font.PLAIN,14)
                            addActionListener { editors.getValue(p.key)(key) }
                        })
                    }
                    editors[p.key] = {
                        select.text = "${p.options[it]}  ▼"
                        edit(p.key,it)
                    }
                    editor = select
                }
                editor.font = Font(fontName,Font.PLAIN,14)
                editor.background = control
                editor.foreground = ink
                editor.preferredSize = Dimension(if (p.key == "utc") 200 else 108,34)
                if (p.key in Scenario.manualMoon) moonControls.add(editor)
                editor.toolTipText = p.key + (p.range?.let { "  $it" } ?: "")
                rows.add(box(BorderLayout(8,0),panel).apply {
                    add(label(p.label), BorderLayout.CENTER)
                    add(editor,BorderLayout.EAST)
                })
            }
            tabs.add(JScrollPane(box(BorderLayout(),panel).apply {
                add(rows,BorderLayout.NORTH)
            }).apply { border = null; verticalScrollBar.unitIncrement = 22 },section)
        }
        add(box(BorderLayout(0,10)).apply {
            preferredSize = Dimension(364,500)
            add(box(GridLayout(2,1,0,10)).apply {
                add(box(GridLayout(1,4,5,0)).apply {
                    for (name in Scenario.targets.keys) {
                        val preset = button(name) { fill(Scenario.target(name)); step() }
                        targets[name] = preset
                        add(preset)
                    }
                })
                add(nav)
            },BorderLayout.NORTH)
            add(tabs,BorderLayout.CENTER)
            add(label("修改参数后按单帧或连续运行，从首帧重算。",13),BorderLayout.SOUTH)
        },BorderLayout.WEST)
        add(box(BorderLayout(0,14)).apply {
            add(box(GridLayout(1,2,14,0)).apply { add(primary); add(guider) },BorderLayout.CENTER)
            add(box(GridLayout(3,1,0,8),panel,14).apply {
                add(status); add(sky); add(metrics)
            },BorderLayout.SOUTH)
        },BorderLayout.CENTER)
        refreshOptions()
        step()
    }

    override fun paint(g: Graphics) {
        (g as Graphics2D).setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        super.paint(g)
    }
    private fun refreshOptions() {
        moonControls.forEach { it.isEnabled = draft["moon"] == "manual" }
        targets.forEach { (name,b) ->
            val p = Scenario.targets.getValue(name)
            b.highlight(draft["ra"]?.toDoubleOrNull() == p.raDeg && draft["dec"]?.toDoubleOrNull() == p.decDeg)
        }
        skies.forEach { (v,b) -> b.highlight(v == draft["sky"]) }
    }
    private fun edit(key: String, v: String) {
        stop()
        draft[key] = v.trim()
        refreshOptions()
        status.text = "参数已更改，等待重新曝光"
    }
    private fun fill(values: Map<String,String>) = values.forEach { (key,v) -> editors.getValue(key)(v) }
    private fun stop() {
        running = false
        run.text = "连续运行"
    }
    private fun choose(save: Boolean) {
        stop()
        val chooser = JFileChooser()
        val result = if (save) chooser.showSaveDialog(this) else chooser.showOpenDialog(this)
        if (result != JFileChooser.APPROVE_OPTION) return
        try {
            val file = chooser.selectedFile
            if (save) {
                if (file.exists() && JOptionPane.showConfirmDialog(this,"覆盖已有文件？","保存参数",
                        JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) return
                file.writeText(ObservationFiles.settings(Scenario(draft)))
            } else fill(Scenario(ObservationFiles.readConfig(file.inputStream())).values)
        } catch (e: Exception) {
            JOptionPane.showMessageDialog(this,e.message)
        }
    }
    private fun step(reset: Boolean = false) {
        if (busy) {
            retry = true
            return
        }
        val c = try { Scenario(draft) } catch (e: Exception) {
            stop(); status.text = e.message; return
        }
        busy = true
        once.isEnabled = false
        resetControl.isEnabled = false
        if (running) run.text = "暂停"
        worker.execute {
            try {
                val current = rig?.takeIf { !reset && it.config.values == c.values } ?: Observatory(c,survey).also { rig = it }
                val o = current.next()
                val a = o.main.previewImage()
                val b = o.guide.exposure?.previewImage()
                SwingUtilities.invokeLater {
                    try {
                        if (c.values == draft) showResult(c,o,a,b)
                    } catch (e: Exception) {
                        stop()
                        status.text = e.message
                    } finally {
                        complete()
                    }
                }
            } catch (e: Exception) {
                SwingUtilities.invokeLater { stop(); status.text = e.message; complete() }
            }
        }
    }
    private var retry = false
    private fun complete() {
        busy = false
        once.isEnabled = true
        resetControl.isEnabled = true
        if (running || retry) {
            retry = false
            step()
        }
    }
    fun shutdown() { stop(); retry = false; worker.shutdown() }
    private fun showResult(c: Scenario,o: Observation,a: BufferedImage,b: BufferedImage?) {
        val g = o.guide
        val s = o.main.sky
        primary.showFrame(a,c.main, "检出 ${o.detected.size} 星    ·    轨迹 RMS %.2f″".fmt(o.main.trailRms))
        guider.showFrame(b,c.guide, "${g.state.title}    ·    SNR %.1f    ·    丢失 ${o.lost}".fmt(g.star?.snr ?: 0.0),g.star)
        status.text = "第 ${o.main.frame.seq} 帧    /    T + %.2f s    ·    导星 ${g.index} 帧    ·    RMS ".fmt(o.seconds) +
            (o.rms?.let { "%.2f″".fmt(it) } ?: "—")
        val moon = if (s.moonEnabled) "月面 %.0f%%    月高 %.1f°".fmt(s.fraction*100,s.moonAlt) else "月光已关闭"
        sky.text = "高度 %.1f°    方位 %.1f°    天光 %.2f mag/arcsec²    %s".fmt(
            s.altitude,s.azimuth,s.skyMag,moon)
        metrics.text = "RA %+.0f ms    DEC %+.0f ms    背景 %.1f e-/px    %s".fmt(
            g.pulse.raMs,g.pulse.decMs,o.main.backgroundElectrons,
            when { s.altitude <= 0 -> "目标在地平线下"; s.sunAlt > -18 -> "晨昏或白天"; else -> "天文夜" })
    }
}

internal fun launchDesktop(c: Scenario) {
    check(!GraphicsEnvironment.isHeadless()) { "No display. Run without --gui." }
    SwingUtilities.invokeLater {
        JFrame("OnStepGuider · 观测仿真").apply {
            defaultCloseOperation = WindowConstants.EXIT_ON_CLOSE
            contentPane = Dashboard(c)
            minimumSize = Dimension(960,540)
            setSize(1280,720)
            setLocationRelativeTo(null)
            isVisible = true
        }
    }
}
