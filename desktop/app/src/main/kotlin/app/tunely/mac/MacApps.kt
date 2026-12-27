package app.tunely.mac

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset
import java.util.concurrent.ConcurrentHashMap
import javax.swing.filechooser.FileSystemView

/**
 * The apps on this PC, for rules about them. An app is known by its path as [Programs.appOf] has it, such as
 * C:/Program Files/Mozilla Firefox/firefox.exe. Those in the start menu are found, and all others once
 * they have used the internet.
 */
object MacApps {
    /** Stands for the programs that nobody knows yet, and those that had ended before anybody could look. */
    const val OTHERS = "?"

    /** What the start menu says of an app. */
    private class Entry(val name: String, val icon: String)

    private val known = ConcurrentHashMap<String, Entry>()

    /** What each file of the start menu says, and when that was written. */
    private val looked = ConcurrentHashMap<File, Pair<Long, Pair<String, Entry>?>>()

    fun name(app: String): String = known[app]?.name ?: app.trimEnd('/').split('/').let { p ->
        // A folder that says nothing, such as Microsoft/EdgeWebView/Application.
        (if (p.last().lowercase() in DULL && p.size > 2) p[p.size - 2] else p.last()).let { if (Os.windows) it.removeSuffix(".exe").removeSuffix(".EXE") else it }
    }

    /** How many Windows was asked about. */
    @Volatile internal var asked = 0

    private val DULL = setOf("application", "bin", "current", "app")

    /** The name or the file of its icon, from the start menu of Linux. */
    internal fun icon(app: String): String? = known[app]?.icon

    /** The programs that belong to [app], in the words of [Helper]: a folder with a / at the end, a path, or a program's name. */
    fun programs(app: String): List<String> {
        val path = app.replace('\\', '/').trimEnd('/')
        val file = path.substringAfterLast('/')
        // Where these are changes with each version, or each start.
        if ("/WindowsApps/" in path) return listOf(file.removeSuffix(".exe"))
        if (path.startsWith(Programs.APP_IMAGE)) return listOf(file)
        val real = runCatching { File(path).canonicalPath.replace('\\', '/') }.getOrDefault(path)
        return listOf(path, real).distinct().map { if (File(it).isDirectory) "$it/" else it }
    }

    /** When one of these changes, something may have been installed. */
    fun folders(): List<File> = if (Os.windows) listOfNotNull(System.getenv("ProgramData"), System.getenv("APPDATA")).map { File(it, "Microsoft/Windows/Start Menu/Programs") }
    else (listOf(System.getenv("XDG_DATA_HOME") ?: "${System.getProperty("user.home")}/.local/share") +
        (System.getenv("XDG_DATA_DIRS")?.ifEmpty { null } ?: "/usr/local/share:/usr/share").split(':') + "/var/lib/snapd/desktop").map { File(it, "applications") }.distinct()

    /** What is in the start menu, by name. Reads folders, so not for the thread that draws. */
    fun installed(folders: List<File> = folders()): List<String> {
        val found = LinkedHashMap<String, Entry>()
        for (f in folders) for (file in f.walkTopDown().maxDepth(4)) {
            if (!file.isFile) continue
            // Few of them ever change, and this is asked for often.
            val stamp = file.lastModified()
            val read = looked[file]?.takeIf { it.first == stamp }
                ?: (stamp to runCatching { if (Os.windows) shortcut(file) else desktopEntry(file) }.getOrNull()).also { looked[file] = it }
            val (app, entry) = read.second ?: continue
            found.putIfAbsent(app, entry)
        }
        known.putAll(found)
        return found.keys.filter { found.getValue(it).name != "Tunely" }.sortedBy { name(it).lowercase() }
    }

    private fun shortcut(file: File): Pair<String, Entry>? {
        if (!file.name.endsWith(".lnk", ignoreCase = true)) return null
        // Windows itself takes a tenth of a second for each, so it is only asked about those that don't say it plainly.
        val target = runCatching { targetOf(file.readBytes()) }.getOrNull()?.let(::File) ?: run { asked++; FileSystemView.getFileSystemView().getLinkLocation(file) } ?: return null
        val path = target.canonicalPath.replace('\\', '/')
        val name = file.name.dropLast(4)
        if (!path.endsWith(".exe", ignoreCase = true) || !target.isFile || "uninst" in path.lowercase() || "uninst" in name.lowercase()) return null
        // Many apps are opened by their updater, which is next to the folder of the app itself.
        val app = if (target.name.equals("Update.exe", ignoreCase = true)) path.substringBeforeLast('/') else Programs.appOf(path, emptyList())
        return if (app == Programs.SYSTEM) null else app to Entry(name, "")
    }

    /** The path in a .lnk file, as Microsoft's MS-SHLLINK has it, or null if it has none on this PC. */
    internal fun targetOf(link: ByteArray): String? {
        val b = ByteBuffer.wrap(link).order(ByteOrder.LITTLE_ENDIAN)
        val flags = b.getInt(20)
        if (b.getInt(0) != 76 || flags and 2 == 0) return null
        // After the header, and the list of ids if there is one, comes what tells the place.
        val info = 76 + if (flags and 1 != 0) 2 + (b.getShort(76).toInt() and 0xFFFF) else 0
        if (b.getInt(info + 8) and 1 == 0) return null
        fun text(at: Int, wide: Boolean): String {
            var end = info + at
            while (if (wide) b.getShort(end).toInt() != 0 else b.get(end).toInt() != 0) end += if (wide) 2 else 1
            return String(link, info + at, end - info - at, if (wide) Charsets.UTF_16LE else Charset.forName(System.getProperty("sun.jnu.encoding") ?: "windows-1252"))
        }
        return if (b.getInt(info + 4) >= 0x24) text(b.getInt(info + 28), true) + text(b.getInt(info + 32), true)
        else text(b.getInt(info + 16), false) + text(b.getInt(info + 24), false)
    }

    private fun desktopEntry(file: File): Pair<String, Entry>? {
        if (!file.name.endsWith(".desktop")) return null
        val all = HashMap<String, String>()
        // Only the first part is about the app. The others are for its menu.
        file.useLines { lines ->
            lines.dropWhile { it.trim() != "[Desktop Entry]" }.drop(1).takeWhile { !it.startsWith("[") }.forEach { l ->
                if ('=' in l) all.putIfAbsent(l.substringBefore('=').trim(), l.substringAfter('=').trim())
            }
        }
        if (all["Type"] != "Application" || all["NoDisplay"] == "true" || all["Hidden"] == "true" || all["Terminal"] == "true") return null
        val program = programOf(all["Exec"] ?: return null) ?: return null
        return Programs.appOf(program, emptyList()).takeIf { it != Programs.SYSTEM }?.let { it to Entry(all["Name"] ?: name(it), all["Icon"].orEmpty()) }
    }

    /** What a command such as `env A=b /usr/bin/firefox %u` runs in the end. */
    internal fun programOf(command: String): String? {
        val words = Regex(""""((?:[^"\\]|\\.)*)"|(\S+)""").findAll(command).map { it.groupValues[1].ifEmpty { it.groupValues[2] } }.toList()
        val first = words.dropWhile { it == "env" || '=' in it }.firstOrNull() ?: return null
        val file = if (first.startsWith("/")) File(first) else (System.getenv("PATH") ?: "/usr/local/bin:/usr/bin:/bin").split(':').map { File(it, first) }.firstOrNull { it.canExecute() } ?: return null
        if (!file.isFile) return null
        // Snaps are all the same program under other names.
        if (file.path.startsWith("/snap/bin/")) return "/snap/${file.name.substringBefore('.')}/current/"
        val real = file.canonicalFile
        // All that is in a Flatpak or runs in Python looks the same from outside.
        if (real.name == "flatpak" || real.name.startsWith("python")) return null
        return if (isProgram(real)) real.path else behind(real)
    }

    private fun isProgram(file: File) = file.isFile && file.inputStream().use { it.readNBytes(4) }.contentEquals(byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte()))

    /** Browsers and others are started by a script, which names the program or is next to it. */
    private fun behind(script: File): String? {
        if (script.length() > 64 * 1024) return null
        val here = script.parentFile
        val named = Regex("""/[\w./+-]+""").findAll(script.readText()).map { File(it.value) }.filter { it.path.count { c -> c == '/' } > 1 && it.parentFile.path !in listOf("/bin", "/usr/bin", "/dev") }
        val near = listOf(script.name, script.name.substringBefore('-'), script.name.removeSuffix("-stable").substringAfterLast('-')).map { File(here, it) }.takeIf { here.path !in listOf("/bin", "/usr/bin") }.orEmpty()
        return (near.asSequence() + named).firstOrNull { it != script && isProgram(it) }?.canonicalPath
    }
}
