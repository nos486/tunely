package app.tunely.mac

import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import java.io.File

/** Opens the Tunely in the folder [app] when the user logs in, without its window. */
class LoginItem(private val app: File?, private val autostart: File = File(System.getenv("XDG_CONFIG_HOME") ?: "${System.getProperty("user.home")}/.config", "autostart")) {
    private val file = File(autostart, "tunely.desktop")

    /** Only the installed app can be opened again, not a build run by hand. */
    val supported: Boolean get() = app != null

    var on: Boolean
        get() = if (Os.windows) Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, RUN, NAME) else file.isFile
        set(value) = if (Os.windows) windows(value) else linux(value)

    private fun windows(on: Boolean) {
        if (on) Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, RUN, NAME, "\"${Installer.program(app!!).path}\" $HIDDEN")
        else if (this.on) Advapi32Util.registryDeleteValue(WinReg.HKEY_CURRENT_USER, RUN, NAME)
    }

    private fun linux(on: Boolean) {
        if (!on) {
            file.delete()
            return
        }
        autostart.mkdirs()
        // A percent sign and a few others mean something there.
        val program = Installer.program(app!!).path.replace(Regex("""[\\"`$]""")) { "\\\\" + it.value }.replace("%", "%%")
        file.writeText("[Desktop Entry]\nType=Application\nName=Tunely\nExec=\"$program\" $HIDDEN\nX-GNOME-Autostart-enabled=true\n")
    }

    companion object {
        /** Tells Tunely to stay in the tray when it opens. */
        const val HIDDEN = "--hidden"
        private const val RUN = "Software\\Microsoft\\Windows\\CurrentVersion\\Run"
        private const val NAME = "Tunely"
    }
}
