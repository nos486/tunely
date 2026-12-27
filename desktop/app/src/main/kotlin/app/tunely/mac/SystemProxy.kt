package app.tunely.mac

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import com.sun.jna.win32.StdCallLibrary
import app.tunely.data.LogBus
import app.tunely.xray.freePort
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

/**
 * The proxy in the system's settings, which most browsers follow. What was set before is kept in
 * [saved] and put back, also after a crash.
 *
 * Windows' own programs know no SOCKS5, so there it is an HTTP proxy: an [xray] that does nothing else.
 */
class SystemProxy(private val saved: File, private val xray: File, private val settings: Settings = Settings.here()) {
    /** Where a system keeps them: names and values. */
    interface Settings {
        /** What there is now, of all that [ours] has. Null for what is not set. */
        fun read(): Map<String, String?>
        fun write(values: Map<String, String?>)
        fun ours(port: Int): Map<String, String?>
        /** Do these point at Tunely? */
        fun isOurs(values: Map<String, String?>): Boolean
        val needsHttp: Boolean

        companion object {
            fun here(): Settings = if (Os.windows) WindowsSettings else if ("KDE" in System.getenv("XDG_CURRENT_DESKTOP").orEmpty()) KdeSettings() else GnomeSettings()
        }
    }

    private var http: XrayProcess? = null

    /** Sends the traffic of programs that follow it to the SOCKS5 proxy on 127.0.0.1:[port]. */
    @Synchronized
    fun set(port: Int) {
        val now = settings.read()
        if (!saved.exists()) {
            saved.parentFile.mkdirs()
            saved.writeText(Json.encodeToString(FORMAT, now.filterValues { it != null }.mapValues { it.value!! }))
        }
        try {
            settings.write(settings.ours(if (settings.needsHttp) bridge(port) else port))
        } catch (e: Exception) {
            runCatching { restore() }
            throw IOException("${Os.NAME} did not change its proxy settings: ${e.message}")
        }
    }

    private fun bridge(to: Int): Int {
        http?.stop()
        val port = freePort()
        val config = """{"log":{"loglevel":"warning"},"inbounds":[{"listen":"127.0.0.1","port":$port,"protocol":"http"}],
            "outbounds":[{"protocol":"socks","settings":{"servers":[{"address":"127.0.0.1","port":$to}]}}]}"""
        http = XrayProcess(xray) { LogBus.i(null, "Xray: $it") }.apply { start(config) }
        return port
    }

    /** Puts back what was there before [set]. Does nothing if it was not called. */
    @Synchronized
    fun restore() {
        if (saved.exists()) {
            val before = runCatching { Json.decodeFromString(FORMAT, saved.readText()) }.getOrDefault(emptyMap())
            val now = settings.read()
            // Changed by someone else meanwhile: that is what the user wants now.
            if (settings.isOurs(now)) settings.write(now.mapValues { before[it.key] })
            saved.delete()
        }
        http?.stop()
        http = null
    }

    private companion object {
        val FORMAT = MapSerializer(String.serializer(), String.serializer())
    }
}

/** In the registry, as Windows' own settings page writes them. */
private object WindowsSettings : SystemProxy.Settings {
    private const val KEY = "Software\\Microsoft\\Windows\\CurrentVersion\\Internet Settings"
    private const val ON = "ProxyEnable"
    private const val SERVER = "ProxyServer"
    private const val BESIDE = "ProxyOverride"
    /** The address of a script that picks the proxy, which would come first. */
    private const val SCRIPT = "AutoConfigURL"

    override val needsHttp = true

    override fun read(): Map<String, String?> = listOf(ON, SERVER, BESIDE, SCRIPT).associateWith { name ->
        if (!Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, KEY, name)) null
        else Advapi32Util.registryGetValue(WinReg.HKEY_CURRENT_USER, KEY, name)?.toString()
    }

    override fun write(values: Map<String, String?>) {
        // On comes last.
        for ((name, value) in values.entries.sortedBy { it.key == ON }) when {
            name == ON -> Advapi32Util.registrySetIntValue(WinReg.HKEY_CURRENT_USER, KEY, name, value?.toIntOrNull() ?: 0)
            value != null -> Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, KEY, name, value)
            Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, KEY, name) -> Advapi32Util.registryDeleteValue(WinReg.HKEY_CURRENT_USER, KEY, name)
        }
        // Programs that run look again only when they are told.
        for (what in listOf(SETTINGS_CHANGED, REFRESH)) wininet.InternetSetOptionW(null, what, null, 0)
    }

    override fun ours(port: Int) = mapOf(ON to "1", SERVER to "127.0.0.1:$port", BESIDE to "localhost;127.*;10.*;192.168.*;<local>", SCRIPT to null)

    override fun isOurs(values: Map<String, String?>) = values[ON] == "1" && values[SERVER].orEmpty().startsWith("127.0.0.1:")

    private interface WinInet : StdCallLibrary {
        fun InternetSetOptionW(internet: Pointer?, option: Int, buffer: Pointer?, length: Int): Boolean
    }

    private val wininet by lazy { Native.load("wininet", WinInet::class.java) }
    private const val SETTINGS_CHANGED = 39
    private const val REFRESH = 37
}

/** GNOME's, which Cinnamon, Budgie and others share, and Chrome and Firefox read. Values are as gsettings writes them. */
internal class GnomeSettings(private val gsettings: (List<String>) -> Finished = { run("gsettings", *it.toTypedArray()) }) : SystemProxy.Settings {
    override val needsHttp = false

    override fun read(): Map<String, String?> = listOf(MODE, HOST, PORT).associateWith { ask("get", it) }

    override fun write(values: Map<String, String?>) {
        for ((name, value) in values.entries.sortedBy { it.key == MODE }) if (value != null) ask("set", name, value)
    }

    override fun ours(port: Int) = mapOf(MODE to "'manual'", HOST to "'127.0.0.1'", PORT to "$port")
    override fun isOurs(values: Map<String, String?>) = values[MODE] == "'manual'" && values[HOST] == "'127.0.0.1'"

    private fun ask(what: String, name: String, vararg more: String): String {
        val r = gsettings(listOf(what) + name.split(' ') + more)
        if (r.code != 0) throw IOException(r.output.take(200))
        return r.output
    }

    private companion object {
        const val MODE = "org.gnome.system.proxy mode"
        const val HOST = "org.gnome.system.proxy.socks host"
        const val PORT = "org.gnome.system.proxy.socks port"
    }
}

/** KDE Plasma's. */
internal class KdeSettings : SystemProxy.Settings {
    override val needsHttp = false
    private val version = if (runCatching { run("kreadconfig6", "--version").code == 0 }.getOrDefault(false)) "6" else "5"

    override fun read(): Map<String, String?> = listOf(TYPE, SOCKS).associateWith { name ->
        run("kreadconfig$version", "--file", "kioslaverc", "--group", "Proxy Settings", "--key", name).output.ifEmpty { null }
    }

    override fun write(values: Map<String, String?>) {
        for ((name, value) in values) {
            val r = run("kwriteconfig$version", "--file", "kioslaverc", "--group", "Proxy Settings", "--key", name, *(if (value == null) arrayOf("--delete", "") else arrayOf(value)))
            if (r.code != 0) throw IOException(r.output.take(200))
        }
        // Programs that run look again only when they are told.
        runCatching { run("dbus-send", "--type=signal", "/KIO/Scheduler", "org.kde.KIO.Scheduler.reparseSlaveConfiguration", "string:") }
    }

    override fun ours(port: Int) = mapOf(TYPE to "1", SOCKS to "socks://127.0.0.1 $port")
    override fun isOurs(values: Map<String, String?>) = values[TYPE] == "1" && values[SOCKS].orEmpty().startsWith("socks://127.0.0.1")

    private companion object {
        const val TYPE = "ProxyType"
        const val SOCKS = "socksProxy"
    }
}
