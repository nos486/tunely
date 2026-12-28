package app.tunely.mac

import java.awt.Desktop
import java.awt.Window
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom
import javax.swing.JOptionPane
import kotlin.concurrent.thread

/** What the pages and the parts that all of Tunely's desktop apps share need to know of Windows or Linux. mac/app has the same for macOS. */
object Os {
    val windows = System.getProperty("os.name").startsWith("Windows")

    val NAME = if (windows) "Windows" else "Linux"
    const val DEVICE = "PC"
    const val THE_DEVICE = "the PC"
    val FOR = NAME
    const val TRAY = "tray"
    const val FILES = "its folder"
    val ASKS = if (windows) "Windows asks for your permission" else "Linux asks for an administrator's password"
    val ASKS_ADMIN = ASKS
    val NEEDS = if (windows) "needs your permission, and didn't get it" else "needs an administrator's password, and got none"
    val NO_ASKING = if (windows) "It needs no permission" else "It needs no password"
    val PROXY_APPS = if (windows) "Edge and Chrome" else "Firefox and Chrome"
    const val BUTTONS_INSIDE = false
    val NETSTACK = if (windows) "tunely-netstack.dll" else "libtunely-netstack.so"
    val XRAY = if (windows) "xray.exe" else "xray"
    /** What to know about an app with another gateway than its network's own, if anything. See [Hops]. */
    val GATEWAY_NOTE = if (windows) "Windows has one route to each server for all programs. So while this app is connected to a server, others that use the same one go by this gateway too." else null
    /** What to know about telling the apps apart, if anything. */
    val APPS_NOTE = if (windows) null else "On Linux, Tunely can't tell apps from Flatpak apart, nor those that run in Python. Limits for one of them may not hold, or hold for others too."
    val METER = if (windows) "tunely-meter.exe" else "tunely-meter"

    /** The programs that come with Tunely are all in its own folder. */
    val ownFolders = emptyList<String>()

    /** Where those programs are. The tests, which run without a packaged app, say so themselves. */
    val parts: File get() = File(System.getProperty("tunely.parts") ?: System.getProperty("compose.application.resources.dir").orEmpty())

    fun dataFolder(): File {
        val home = System.getProperty("user.home")
        return if (windows) File(System.getenv("LOCALAPPDATA") ?: "$home\\AppData\\Local", "Tunely")
        else File(System.getenv("XDG_DATA_HOME")?.takeIf { it.startsWith("/") } ?: "$home/.local/share", "tunely").apply {
            mkdirs()
            // The requests of apps and what they use are nobody else's business.
            runCatching { Files.setPosixFilePermissions(toPath(), PosixFilePermissions.fromString("rwx------")) }
        }
    }

    fun key(files: File): () -> ByteArray = SavedKey(files).let { k -> { k.bytes } }

    fun systemProxy(files: File, xray: File) = SystemProxy(File(files, "proxy-before.json"), xray)

    /** Is [app] the path of one, and not only a name? On Windows, paths have / here too, as Xray writes them. */
    fun isApp(app: String) = app.startsWith("/") || app.length > 3 && app[1] == ':' && app[2] == '/'

    /** Makes the empty file [file], which only this user may read. On Windows, that is up to its folder. */
    fun createPrivate(file: File) {
        Files.deleteIfExists(file.toPath())
        if (windows) Files.createFile(file.toPath())
        else Files.createFile(file.toPath(), PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
    }

    fun showFile(file: File) {
        if (windows) ProcessBuilder("explorer.exe", "/select,", file.path).start() else Desktop.getDesktop().open(file.parentFile)
    }

    /** On Linux the icon in the tray often can't say anything, or isn't there at all. */
    fun notify(title: String, text: String): Boolean =
        !windows && runCatching { run("notify-send", "-a", "Tunely", title, text).code == 0 }.getOrDefault(false)

    /** Has the port and the word by which the Tunely that runs can be told to open its window. */
    private fun door(files: File) = File(files, "open")

    /** Another Tunely runs already: it opens its window. */
    fun alreadyOpen(files: File) {
        val opened = runCatching {
            val (port, word) = door(files).readText().split(' ')
            Socket(InetAddress.getLoopbackAddress(), port.toInt()).use { s ->
                s.soTimeout = 5_000
                s.getOutputStream().write("$word\n".toByteArray())
                s.getInputStream().read() == 1
            }
        }.getOrDefault(false)
        if (!opened) JOptionPane.showMessageDialog(null, "Quit the other one, then open this one again.", "Tunely is already open", JOptionPane.INFORMATION_MESSAGE)
    }

    /** Calls [open] when the user opens Tunely although it runs. */
    fun onOpenAgain(files: File, open: () -> Unit) {
        val server = ServerSocket(0, 5, InetAddress.getLoopbackAddress())
        val word = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        createPrivate(door(files))
        door(files).writeText("${server.localPort} $word")
        thread(isDaemon = true, name = "open-again") {
            while (true) runCatching {
                server.accept().use { s ->
                    s.soTimeout = 5_000
                    val said = s.getInputStream().readNBytes(word.length + 1).decodeToString().trim()
                    if (said == word) {
                        open()
                        s.getOutputStream().write(1)
                    }
                }
            }
        }
    }

    fun prepare(window: Window) = Unit
}
