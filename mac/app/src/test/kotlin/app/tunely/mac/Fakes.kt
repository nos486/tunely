package app.tunely.mac

import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.CopyOnWriteArrayList

/** What the tests that all of Tunely's desktop apps share (src/sharedTest) need of a Mac. desktop/app has its own. */
object Here {
    const val CHROME = "/Applications/Google Chrome.app"
    const val TELEGRAM = "/Applications/Telegram.app"
    const val SLACK = "/Applications/Slack.app"
    const val STEAM = "/Applications/Steam.app"
    const val WEATHER = "/Applications/Weather.app"
    const val MAIL = "/Applications/Mail.app"
    const val GIT = "/opt/homebrew/bin/git"

    /** The VPN itself, for the tests that try it for real: sudo asks nothing there. */
    fun realVpn(dir: File, program: File) = Vpn(dir, program, admin = { command -> run("/usr/bin/sudo", "-n", "/bin/sh", "-c", command) })
    val CURL = File("/usr/bin/curl")

    fun hardwareAddress(ip: String, @Suppress("unused") card: String): String =
        Regex("at ([0-9a-f:]+) ").find(run("/usr/sbin/arp", "-n", ip).output)!!.groupValues[1].split(':').joinToString(":") { it.padStart(2, '0') }

    /** Tells the system that [ip] is at [address], without asking there. */
    fun setNeighbour(ip: String, address: String?, @Suppress("unused") card: String) {
        run("/usr/bin/sudo", "-n", "/usr/sbin/arp", "-d", ip)
        if (address != null) println(run("/usr/bin/sudo", "-n", "/usr/sbin/arp", "-s", ip, address).output)
    }

    /** What the system says of traffic that leaves by the gateway [ip] of an app, or nothing. */
    fun sentBy(ip: String): String {
        val said = run("/usr/bin/sudo", "-n", "/sbin/pfctl", "-a", "com.apple/tunely", "-vsr").output
        return if (ip in said && Regex("Packets: [1-9]").containsMatchIn(said)) said else ""
    }

    /** Nothing answers at an address that nobody has. The networks of GitHub's Windows and Linux machines don't care. */
    const val STRICT = true

    /** An installed Tunely. */
    fun tunely(dir: File) = File(dir, "Tunely.app")
}

/** The Mac's proxy settings, without a Mac. [port] is told each change, and gets 0 for none. */
fun fakeProxy(dir: File, port: (Int) -> Unit = {}): SystemProxy {
    var now = 0
    fun set(to: Int) = Finished(0, "").also { now = to; port(to) }
    return SystemProxy(File(dir, "proxy-before.json")) { args ->
        when (args[0]) {
            "-listallnetworkservices" -> Finished(0, "note\nWi-Fi")
            "-getsocksfirewallproxy" -> Finished(0, "Enabled: ${if (now > 0) "Yes" else "No"}\nServer: ${if (now > 0) "127.0.0.1" else ""}\nPort: $now")
            "-setsocksfirewallproxy" -> set(args[3].toInt())
            else -> if (args[2] == "off") set(0) else Finished(0, "")
        }
    }
}

/** Answers like vpn.sh, but makes no tunnel. */
class FakeHelper(dir: File) {
    private val folder = File(dir, "helper")
    /** What it was told, such as "up servers 1". */
    val said = CopyOnWriteArrayList<String>()
    @Volatile var asked = 0
    /** The user gives no password. */
    @Volatile var cancel = false

    val vpn = Vpn(dir, File(dir, "program").apply { writeText("") }, folder) {
        asked++
        if (cancel) Finished(1, "execution error: User canceled. (-128)") else start(File(dir, "vpn-${ProcessHandle.current().pid()}"))
    }

    private fun start(pipe: File): Finished {
        val from = RandomAccessFile(pipe, "rw")
        say("0 down")
        Thread {
            from.use {
                while (true) {
                    val words = from.readLine().split(' ')
                    if (words[0] == "quit") break
                    if (words[0] !in listOf("up", "down")) continue
                    said += (words.take(1) + words.drop(2)).joinToString(" ")
                    say("${words[1]} ${words[0]}")
                }
            }
            folder.deleteRecursively()
        }.apply { isDaemon = true }.start()
        return Finished(0, "")
    }

    private fun say(text: String) {
        folder.mkdirs()
        val new = File(folder, "new").apply { writeText(text) }
        new.renameTo(File(folder, "status"))
    }
}
