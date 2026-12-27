package app.tunely.mac

import java.io.File
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList

/** What the tests that the Mac app has too (mac/app/src/sharedTest) need of Windows and Linux. */
object Here {
    private val apps = if (Os.windows) "C:/Program Files" else "/opt"
    private val end = if (Os.windows) ".exe" else ""
    val CHROME = "$apps/Google/Google Chrome$end"
    val TELEGRAM = "$apps/Telegram/Telegram$end"
    val SLACK = "$apps/Slack/Slack$end"
    val STEAM = "$apps/Steam/Steam$end"
    val WEATHER = "$apps/Weather/Weather$end"
    val MAIL = "$apps/Mail Box/Mail$end"
    val GIT = if (Os.windows) "$apps/Git/git.exe" else "/usr/bin/git"

    /** An installed Tunely. */
    fun tunely(dir: File) = File(dir, "Tunely")
}

/** The system's proxy settings, without touching them. [port] is told each change, and gets 0 for none. */
fun fakeProxy(dir: File, port: (Int) -> Unit = {}) = SystemProxy(File(dir, "proxy-before.json"), File(dir, "xray"), object : SystemProxy.Settings {
    private var now: String? = null
    override val needsHttp = false
    override fun read() = mapOf("port" to now)
    override fun write(values: Map<String, String?>) {
        now = values["port"]
        port(now?.toInt() ?: 0)
    }
    override fun ours(port: Int) = mapOf("port" to "$port")
    override fun isOurs(values: Map<String, String?>) = values["port"] != null
})

/** Answers like [Helper], but makes no tunnel. */
class FakeHelper(dir: File) {
    /** What it was told, such as "up servers INTERNET". */
    val said = CopyOnWriteArrayList<String>()
    @Volatile var asked = 0
    /** The user says no. */
    @Volatile var cancel = false

    init {
        // As Tunely does when it opens (Main.kt).
        MacApps.installed()
    }

    val vpn = Vpn(dir, File(dir, "program")) { command ->
        asked++
        val (port, word) = command.dropWhile { it != Helper.ARGUMENT }.drop(1)
        if (!cancel) Thread { run(Socket("127.0.0.1", port.toInt()), word) }.apply { isDaemon = true }.start()
        val ended = if (cancel) Finished(Vpn.REFUSED, "") else null
        ({ ended })
    }

    private fun run(socket: Socket, word: String) = socket.use { s ->
        val out = s.getOutputStream()
        out.write("$word\n".toByteArray())
        s.getInputStream().bufferedReader().lineSequence().map { it.split(' ') }.takeWhile { it[0] != "quit" }.forEach { words ->
            if (words[0] !in listOf("up", "down")) return@forEach
            said += (words.take(1) + words.drop(2)).joinToString(" ")
            out.write("status ${words[1]} ${words[0]}\n".toByteArray())
        }
    }
}
