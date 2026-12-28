package app.tunely.mac

import java.awt.Desktop
import java.awt.Window
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import javax.swing.JFrame
import javax.swing.JOptionPane

/**
 * What the pages and the parts that all of Tunely's desktop apps share need to know of the system.
 * This folder, src/macos, is all that is only for the Mac; desktop/app has the same for Windows and Linux.
 */
object Os {
    const val NAME = "macOS"
    /** What the user sits at. */
    const val DEVICE = "Mac"
    /** As in "Tunely for the Mac". */
    const val THE_DEVICE = "the Mac"
    /** As in "the Mac version". */
    const val FOR = "Mac"
    /** Where Tunely's icon is while its window is closed. */
    const val TRAY = "menu bar"
    const val FILES = "Finder"
    /** What happens the first time that something takes an administrator. */
    const val ASKS = "macOS asks for your password"
    const val ASKS_ADMIN = "macOS asks for an administrator's password"
    const val NEEDS = "needs this Mac's password, and got none"
    const val NO_ASKING = "It needs no password"
    const val PROXY_APPS = "Safari and Chrome"
    /** The window has no title bar, and its buttons are over the page ([prepare]). */
    const val BUTTONS_INSIDE = true
    const val NETSTACK = "libtunely-netstack.dylib"
    const val XRAY = "xray"
    /** What to know about an app with another gateway than its network's own, if anything. */
    val GATEWAY_NOTE: String? = null
    /** What to know about telling the apps apart, if anything. */
    val APPS_NOTE: String? = null

    /** Where the tunnel's own Xray is: a copy in /var/run (vpn.sh). */
    val ownFolders = listOf("/var/run/tunely.", "/private/var/run/tunely.")

    fun dataFolder() = File(System.getProperty("user.home"), "Library/Application Support/Tunely")

    fun key(files: File): () -> ByteArray = KeychainKey(File(files, "vault.bin")).let { k -> { k.bytes } }

    fun systemProxy(files: File, xray: File) = SystemProxy(File(files, "proxy-before.json"))

    /** Is [app] the path of one, and not only a name? */
    fun isApp(app: String) = app.startsWith("/")

    /** Makes the empty file [file], which only this user may read. */
    fun createPrivate(file: File) {
        Files.deleteIfExists(file.toPath())
        Files.createFile(file.toPath(), PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
    }

    fun showFile(file: File) = Desktop.getDesktop().browseFileDirectory(file)

    /** Says something beside the window, if the icon in the menu bar can't. Returns whether it did. */
    fun notify(title: String, text: String): Boolean = false

    /** Another Tunely runs already. */
    fun alreadyOpen(files: File) {
        JOptionPane.showMessageDialog(null, "Quit the other one from its icon in the menu bar, then open this one again.", "Tunely is already open", JOptionPane.INFORMATION_MESSAGE)
    }

    /** Calls [open] when the user opens Tunely although it runs. */
    fun onOpenAgain(files: File, open: () -> Unit) {
        // A click on the Dock icon.
        Desktop.getDesktop().addAppEventListener(object : java.awt.desktop.AppReopenedListener {
            override fun appReopened(e: java.awt.desktop.AppReopenedEvent) = open()
        })
    }

    fun prepare(window: Window) {
        val pane = (window as JFrame).rootPane
        // The page reaches the top edge, under the window's buttons, as in macOS's own programs.
        pane.putClientProperty("apple.awt.fullWindowContent", true)
        pane.putClientProperty("apple.awt.transparentTitleBar", true)
        pane.putClientProperty("apple.awt.windowTitleVisible", false)
    }
}
