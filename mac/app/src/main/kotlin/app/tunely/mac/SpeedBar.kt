package app.tunely.mac

import app.tunely.Host
import app.tunely.data.LogBus
import app.tunely.data.Used
import app.tunely.service.speedText
import java.awt.AWTException
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.image.BaseMultiResolutionImage
import java.awt.image.BufferedImage
import javax.swing.SwingUtilities
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The speed of the internet in the menu bar, as Android's notification has it: with a VPN or without.
 * macOS counts by itself, and one netstat that sleeps in between says what is new every two seconds.
 */
object SpeedBar {
    private const val SETTING = "speedMeter"
    private const val EVERY_SEC = 2
    /** How many samples until it looks whether the Mac is on another network. */
    private const val LOOK_AGAIN = 15
    private const val HEIGHT = 22
    private const val WIDTH = 62

    private val _on by lazy { MutableStateFlow(Host.current.setting(SETTING, 1) == 1) }
    /** The user's choice. */
    val on: StateFlow<Boolean> get() = _on

    fun turn(on: Boolean) {
        Host.current.setSetting(SETTING, if (on) 1 else 0)
        _on.value = on
    }

    /** Keeps it in the menu bar until cancelled. A click calls [open]. To be called on the thread that draws. */
    suspend fun show(open: () -> Unit) {
        if (!SystemTray.isSupported()) return
        var said = ""
        // Wider than high, which only works without fitting it into a square.
        val icon = TrayIcon(picture(Used()), "Internet speed").apply {
            addMouseListener(object : MouseAdapter() {
                override fun mousePressed(e: MouseEvent) = open()
            })
        }
        try {
            SystemTray.getSystemTray().add(icon)
        } catch (e: AWTException) {
            LogBus.w(null, "The internet speed can't be shown in the menu bar: ${e.message}")
            return
        }
        try {
            speeds { speed ->
                val text = "${speedText(speed.up)} ${speedText(speed.down)}"
                if (text != said) SwingUtilities.invokeLater { icon.image = picture(speed) }
                said = text
            }
        } finally {
            SwingUtilities.invokeLater { SystemTray.getSystemTray().remove(icon) }
        }
    }

    /** Tells [onSpeed] the bytes a second of the network card that the Mac uses, until cancelled. */
    suspend fun speeds(onSpeed: (Used) -> Unit): Unit = withContext(Dispatchers.IO) {
        while (true) {
            val card = runCatching { MacNetwork.read()?.card }.getOrNull()
            if (card == null) onSpeed(Used()) else runCatching { read(card, onSpeed) }.onFailure { if (it !is CancellationException) LogBus.w(null, "The internet speed can't be read: ${it.message}") }
            // At once after another network, but not without a rest if netstat ends by itself.
            delay(EVERY_SEC * 1_000L)
        }
    }

    /** Reads until the Mac uses another card than [card]. */
    private suspend fun read(card: String, onSpeed: (Used) -> Unit) = coroutineScope {
        val p = ProcessBuilder("/usr/sbin/netstat", "-w", "$EVERY_SEC", "-I", card).redirectErrorStream(true).start()
        // Its end is what ends the reading below.
        val ender = launch(Dispatchers.Default) {
            try {
                awaitCancellation()
            } finally {
                p.destroy()
            }
        }
        try {
            var samples = 0
            for (line in p.inputStream.bufferedReader().lineSequence()) {
                val new = bytesOf(line) ?: continue
                // The first may be of all the time since the Mac started.
                if (samples++ > 0) onSpeed(Used(new.up / EVERY_SEC, new.down / EVERY_SEC))
                if (samples % LOOK_AGAIN == 0 && MacNetwork.read()?.card != card) break
            }
        } finally {
            ender.cancel()
        }
    }

    /** The bytes in a line of netstat: packets, errors and bytes in, then the same out, and collisions. Null for its headers. */
    internal fun bytesOf(line: String): Used? {
        val n = line.trim().split(Regex("\\s+")).map { it.toLongOrNull() ?: return null }
        return if (n.size < 7) null else Used(up = n[5], down = n[2])
    }

    /** Up over down. Sharp on every display. */
    internal fun picture(speed: Used) = BaseMultiResolutionImage(draw(speed, 1), draw(speed, 2))

    private fun draw(speed: Used, scale: Int) = BufferedImage(WIDTH * scale, HEIGHT * scale, BufferedImage.TYPE_INT_ARGB).apply {
        val g = createGraphics()
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.scale(scale.toDouble(), scale.toDouble())
        // The bar is light or dark after the wallpaper, which no program is told: this can be read on both.
        g.color = Color(0x8A, 0x8D, 0x93)
        g.font = Font(Font.SANS_SERIF, Font.BOLD, 9)
        for ((y, line) in listOf(9 to "↑ ${speedText(speed.up)}", 19 to "↓ ${speedText(speed.down)}")) g.drawString(line, WIDTH - 1 - g.fontMetrics.stringWidth(line), y)
        g.dispose()
    }
}
