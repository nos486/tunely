package app.tunely.mac

import app.tunely.data.Used
import app.tunely.service.speedParts
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BaseMultiResolutionImage
import java.awt.image.BufferedImage
import java.io.File
import java.io.IOException
import kotlinx.coroutines.delay

/** What [SpeedBar] needs of Windows and Linux: how much goes over a network card, and how that looks in the tray. */
object CardSpeed {
    const val SQUARE = true

    /** Tells [onNew] the bytes of [card] every [sec] seconds, until that says false. */
    suspend fun read(card: String, sec: Int, onNew: (Used) -> Boolean) {
        val total = counter(card)
        var last = total()
        do {
            delay(sec * 1_000L)
            val now = total()
            // They start again when the card does.
            val new = Used(up = (now.up - last.up).coerceAtLeast(0), down = (now.down - last.down).coerceAtLeast(0))
            last = now
        } while (onNew(new))
    }

    /** Gives all that went over [card] so far. */
    private fun counter(card: String): () -> Used {
        if (Os.windows) {
            val index = Windows.adapters().firstOrNull { it.name == card }?.index ?: throw IOException("$card is gone")
            return { Windows.bytes(index) }
        }
        val folder = File("/sys/class/net/$card/statistics")
        fun bytes(name: String) = File(folder, name).readText().trim().toLong()
        return { Used(up = bytes("tx_bytes"), down = bytes("rx_bytes")) }
    }

    /** Both ways together, the number over its unit, as in Android's status bar: a tray has only room for a square. What it says beside the pointer has each. */
    fun picture(speed: Used) = BaseMultiResolutionImage(*listOf(16, 20, 24, 32, 48).map { draw(speed.total, it) }.toTypedArray())

    internal fun draw(bytes: Long, size: Int) = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB).apply {
        val g = createGraphics()
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        // The tray is light or dark: this can be read on both.
        g.color = Color(0x8A, 0x8D, 0x93)
        val (number, unit) = speedParts(bytes)
        fun line(text: String, height: Float, baseline: Float) {
            g.font = Font(Font.SANS_SERIF, Font.BOLD, 1).deriveFont(size * height)
            val width = g.fontMetrics.stringWidth(text)
            if (width > size) g.font = g.font.deriveFont(g.font.size2D * size / width)
            g.drawString(text, (size - g.fontMetrics.stringWidth(text)) / 2f, size * baseline)
        }
        line(number, 0.7f, 0.54f)
        // "KB/s" would be too small to read, and on a small icon "KB" is too.
        line(if (size < 24) unit.take(1) else unit.substringBefore('/'), 0.54f, 1f)
        g.dispose()
    }
}
