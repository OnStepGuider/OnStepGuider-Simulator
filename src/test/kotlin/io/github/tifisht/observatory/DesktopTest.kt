package io.github.tifisht.observatory

import org.junit.Assert.*
import org.junit.Test
import java.awt.Component
import java.awt.Container
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import javax.swing.*

class DesktopTest {
    private fun contents(root: Container): List<Component> = root.components.flatMap {
        listOf(it) + if (it is Container) contents(it) else emptyList()
    }

    @Test fun renderBothCamerasAndChangePresetOnEdt() {
        lateinit var panel: Dashboard
        fun waitForFrame() {
            val deadline = System.nanoTime() + 20_000_000_000L
            while (System.nanoTime() < deadline) {
                var done = false
                SwingUtilities.invokeAndWait {
                    done = contents(panel).filterIsInstance<JButton>().single { it.text == "单帧" }.isEnabled
                }
                if (done) return
                Thread.sleep(25)
            }
            fail("Desktop frame did not complete")
        }
        SwingUtilities.invokeAndWait { panel = Dashboard(Scenario()) }
        try {
            waitForFrame()
            SwingUtilities.invokeAndWait {
                panel.setSize(1280,720)
                panel.doLayout()
                for (part in contents(panel).filterIsInstance<Container>()) part.doLayout()
                val labels = contents(panel).filterIsInstance<JLabel>().map { it.text.orEmpty() }
                assertTrue(labels.any { it.startsWith("已锁星") })
                assertTrue(labels.any { it.contains("月面 0%") })
                assertTrue(labels.any { it.contains("第 1 帧") })
                val preview = BufferedImage(1280,720,BufferedImage.TYPE_INT_RGB)
                val graphics = preview.createGraphics()
                try { panel.printAll(graphics) } finally { graphics.dispose() }
                val file = File("build/reports/desktop.png")
                file.parentFile.mkdirs()
                ImageIO.write(preview,"png",file)
                contents(panel).filterIsInstance<JButton>().single { it.text == "M31" }.doClick()
            }
            waitForFrame()
            SwingUtilities.invokeAndWait {
                assertTrue(contents(panel).filterIsInstance<JTextField>().any { it.text == "10.6847" })
                assertTrue(contents(panel).filterIsInstance<JLabel>().any { it.text?.contains("第 1 帧") == true })
            }
        } finally { SwingUtilities.invokeAndWait { panel.shutdown() } }
    }
}
