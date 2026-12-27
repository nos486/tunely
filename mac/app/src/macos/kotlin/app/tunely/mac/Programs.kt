package app.tunely.mac

/** The programs that run on this Mac: which app each belongs to, and what it uses. */
object Programs {
    /** macOS's own programs in the background. */
    const val SYSTEM = "/System"
    val SYSTEM_FOLDERS = listOf("/System/", "/usr/libexec/", "/usr/sbin/", "/sbin/", "/Library/Apple/")
    private const val SAFARI = "/Applications/Safari.app"

    /** What the user would call the program at [path]: its outermost app, or else the program. [own] are Tunely's folders. */
    fun appOf(path: String, own: List<String>): String = when {
        own.any { path.startsWith(it) } -> AppMeter.OWN
        // It loads Safari's pages, and those that other apps show.
        "com.apple.WebKit.Networking" in path -> SAFARI
        ".app/" in path -> path.substringBefore(".app/") + ".app"
        SYSTEM_FOLDERS.any { path.startsWith(it) } -> SYSTEM
        else -> path
    }

    /**
     * nettop looks for keys on its input even here, and never rests when that has ended: with
     * /dev/null it takes a whole core. So its input is a pipe, which stays open and silent.
     * Without the variable, macOS holds back what it says until there are 4 KB of it.
     */
    fun count(seconds: Int): Process =
        ProcessBuilder("/usr/bin/nettop", "-P", "-L", "0", "-s", "$seconds", "-x", "-n", "-t", "external", "-t", "undefined", "-J", "bytes_in,bytes_out")
            .redirectErrorStream(true).apply { environment()["NSUnbufferedIO"] = "YES" }.start()

    /** nettop cuts names short, so ps says where they are. */
    fun paths(names: Map<Int, String>): Map<Int, String> =
        run("/bin/ps", "-p", names.keys.joinToString(","), "-o", "pid=,comm=").output.lineSequence().mapNotNull { l ->
            val (pid, path) = l.trim().split(' ', limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
            pid.toIntOrNull()?.let { it to path.trim() }
        }.toMap()

    /** The path of the program whose end of a connection is at the local [port], or null if macOS doesn't tell, as for another user's. */
    fun behind(port: Int): String? = runCatching {
        // Both ends are on this Mac, and the other one is Tunely's.
        pids(run("/usr/sbin/lsof", "-nP", "-a", "-iTCP:$port", "-sTCP:ESTABLISHED", "-Fp").output)
            .firstOrNull { it != ProcessHandle.current().pid() }
            ?.let { ProcessHandle.of(it).orElse(null)?.info()?.command()?.orElse(null) }
    }.getOrNull()

    /** From what lsof prints with -Fp: a line for each process, "p501", and others. */
    internal fun pids(output: String): List<Long> = output.lineSequence().filter { it.startsWith("p") }.mapNotNull { it.drop(1).toLongOrNull() }.toList()
}
