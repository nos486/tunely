package app.tunely.mac

import app.tunely.Host
import app.tunely.data.LogBus
import app.tunely.data.Used
import app.tunely.service.speedText
import java.awt.AWTException
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.SwingUtilities
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/**
 * The speed of the internet in the menu bar or the tray, as Android's notification has it: with a VPN or without.
 * The system counts by itself, and [CardSpeed] says what is new every two seconds, and how that looks.
 */
object SpeedBar {
    private const val SETTING = "speedMeter"
    private const val EVERY_SEC = 2
    /** How many samples until it looks whether the computer is on another network. */
    private const val LOOK_AGAIN = 15

    /** Without a tray there is nowhere to show it. */
    val possible: Boolean get() = SystemTray.isSupported()

    private val _on by lazy { MutableStateFlow(Host.current.setting(SETTING, 1) == 1) }
    /** The user's choice. */
    val on: StateFlow<Boolean> get() = _on

    fun turn(on: Boolean) {
        Host.current.setSetting(SETTING, if (on) 1 else 0)
        _on.value = on
    }

    /** Keeps it there until cancelled. A click calls [open]. To be called on the thread that draws. */
    suspend fun show(open: () -> Unit) {
        if (!possible) return
        var said = ""
        val icon = TrayIcon(CardSpeed.picture(Used()), "Internet speed").apply {
            isImageAutoSize = CardSpeed.SQUARE
            addMouseListener(object : MouseAdapter() {
                override fun mousePressed(e: MouseEvent) = open()
            })
        }
        try {
            SystemTray.getSystemTray().add(icon)
        } catch (e: AWTException) {
            LogBus.w(null, "The internet speed can't be shown in the ${Os.TRAY}: ${e.message}")
            return
        }
        try {
            speeds { speed ->
                val text = "↑ ${speedText(speed.up)}  ↓ ${speedText(speed.down)}"
                if (text != said) SwingUtilities.invokeLater {
                    icon.image = CardSpeed.picture(speed)
                    icon.toolTip = text
                }
                said = text
            }
        } finally {
            SwingUtilities.invokeLater { SystemTray.getSystemTray().remove(icon) }
        }
    }

    /** Tells [onSpeed] the bytes a second of the network card that the computer uses, until cancelled. */
    suspend fun speeds(onSpeed: (Used) -> Unit): Unit = withContext(Dispatchers.IO) {
        while (true) {
            val card = runCatching { MacNetwork.read()?.card }.getOrNull()
            if (card == null) onSpeed(Used()) else {
                var samples = 0
                runCatching {
                    CardSpeed.read(card, EVERY_SEC) { new ->
                        onSpeed(Used(new.up / EVERY_SEC, new.down / EVERY_SEC))
                        ++samples % LOOK_AGAIN != 0 || MacNetwork.read()?.card == card
                    }
                }.onFailure { if (it !is CancellationException) LogBus.w(null, "The internet speed can't be read: ${it.message}") }
            }
            // At once after another network, but not without a rest if the reading ends by itself.
            delay(EVERY_SEC * 1_000L)
        }
    }
}
