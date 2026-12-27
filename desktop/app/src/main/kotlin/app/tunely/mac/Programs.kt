package app.tunely.mac

import java.io.File
import java.nio.file.Files

/** The programs that run on this PC: which app each belongs to, and what it uses. */
object Programs {
    private val windowsFolder = (System.getenv("SystemRoot") ?: "C:\\Windows").replace('\\', '/')

    /** The system's own programs in the background. */
    val SYSTEM: String = if (Os.windows) windowsFolder else "/usr/lib/systemd"
    val SYSTEM_FOLDERS: List<String> = if (Os.windows) listOf("$windowsFolder/") else listOf("/usr/lib/systemd/", "/lib/systemd/", "/usr/libexec/", "/usr/sbin/")

    /** What the user would call the program at [path], by a name that stays when it is updated. [own] are Tunely's folders. */
    fun appOf(path: String, own: List<String>): String = when {
        own.any { path.startsWith(it.replace('\\', '/').trimEnd('/') + "/", ignoreCase = Os.windows) } -> AppMeter.OWN
        // Windows' kernel, which carries what others share over the network.
        path == "System" -> SYSTEM
        SYSTEM_FOLDERS.any { path.startsWith(it, ignoreCase = Os.windows) } -> SYSTEM
        else -> lasting(path)
    }

    private val store = Regex("""(.*/WindowsApps/[^_/]+)_[^/]*_([^_/]*)/(.*)""", RegexOption.IGNORE_CASE)
    private val version = Regex("""(.+?)/(?:app-)?\d+(?:\.\d+)+/.*""")
    private val snap = Regex("""(/snap/[^/]+)/[^/]+/.*""")
    private val image = Regex("""/tmp/\.mount_[^/]+/(?:.*/)?([^/]+)""")

    /** Where a mounted AppImage would be if that didn't change each time. */
    const val APP_IMAGE = "/tmp/.mount/"

    /** Many apps are in a folder with their version in its name. Then the folder around it is the app. */
    internal fun lasting(path: String, windows: Boolean = Os.windows): String {
        if (windows) {
            store.matchEntire(path)?.let { (_, app, maker, file) -> return "${app}_$maker/$file" }
            return version.matchEntire(path)?.groupValues?.get(1) ?: path
        }
        snap.matchEntire(path)?.let { return it.groupValues[1] }
        image.matchEntire(path)?.let { return APP_IMAGE + it.groupValues[1] }
        return path
    }

    private operator fun MatchResult.component1() = value
    private operator fun MatchResult.component2() = groupValues[1]
    private operator fun MatchResult.component3() = groupValues[2]
    private operator fun MatchResult.component4() = groupValues[3]

    /**
     * The path of the program whose end of a connection on 127.0.0.1 is at the local [port], or null if the
     * system doesn't tell, as for another user's, or if it is Tunely itself.
     */
    fun behind(port: Int): String? = runCatching {
        val self = ProcessHandle.current().pid()
        val path = if (Os.windows) Windows.processAt(port)?.takeIf { it != self }?.let { ProcessHandle.of(it).orElse(null)?.info()?.command()?.orElse(null) }
        else listOf("tcp", "tcp6").firstNotNullOfOrNull { t -> File("/proc/net/$t").takeIf { it.exists() }?.useLines { socketAt(port, it) } }?.let { socket ->
            File("/proc").listFiles { f -> f.name[0].isDigit() && f.name != "$self" }.orEmpty()
                .firstOrNull { p -> File(p, "fd").listFiles().orEmpty().any { target(it) == "socket:[$socket]" } }
                ?.let { target(File(it, "exe")) }?.removeSuffix(" (deleted)")
        }
        path?.replace('\\', '/')
    }.getOrNull()

    private fun target(link: File) = runCatching { Files.readSymbolicLink(link.toPath()).toString() }.getOrNull()

    /** The number of the socket at 127.0.0.1:[port] that is connected, from the lines of /proc/net/tcp or tcp6. */
    internal fun socketAt(port: Int, lines: Sequence<String>): Long? = lines.map { it.trim().split(Regex("\\s+")) }.firstOrNull { w ->
        // The address is in groups of four bytes, each from the last to the first: 0100007F, also at the end of ::ffff:127.0.0.1.
        w.size > 9 && w[3] == "01" && w[1].substringBefore(':').endsWith("7F") && w[1].substringAfter(':').toIntOrNull(16) == port
    }?.get(9)?.toLongOrNull()?.takeIf { it > 0 }

    /** A program of Tunely's says it (desktop/native), in the words of macOS's nettop. It takes an administrator, so [Helper] runs it. */
    fun count(seconds: Int): Process = Vpn.startCounting(seconds)

    /** Its names are whole paths already. */
    fun paths(names: Map<Int, String>): Map<Int, String> = names.filterValues { it != MacApps.OTHERS }.mapValues { (_, n) -> decode(n) }

    /** A comma or a percent sign is written as its code. */
    internal fun decode(name: String) = Regex("%([0-9A-F]{2})").replace(name) { it.groupValues[1].toInt(16).toChar().toString() }
}
