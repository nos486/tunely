package app.tunely.mac

import app.tunely.data.Used
import app.tunely.service.speedText
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BaseMultiResolutionImage
import java.awt.image.BufferedImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** What [SpeedBar] needs of macOS: how much goes over a network card, and how that looks in the menu bar. */
object CardSpeed {
    private const val HEIGHT = 22
    private const val WIDTH = 62
    /** Wider than high, which only works without fitting it into a square. */
    const val SQUARE = false

    /** Tells [onNew] the bytes of [card] every [sec] seconds, until that says false. */
    suspend fun read(card: String, sec: Int, onNew: (Used) -> Boolean): Unit = coroutineScope {
        val p = ProcessBuilder("/usr/sbin/netstat", "-w", "$sec", "-I", card).redirectErrorStream(true).start()
        // Its end is what ends the reading below.
        val ender = launch(Dispatchers.Default) {
            try {
                awaitCancellation()
            } finally {
                p.destroy()
            }
        }
        try {
            var first = true
            for (line in p.inputStream.bufferedReader().lineSequence()) {
                val new = bytesOf(line) ?: continue
                // The first may be of all the time since the Mac started.
                if (!first && !onNew(new)) break
                first = false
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
    fun picture(speed: Used) = BaseMultiResolutionImage(draw(speed, 1), draw(speed, 2))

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
