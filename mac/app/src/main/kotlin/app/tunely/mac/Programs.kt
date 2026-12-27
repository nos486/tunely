package app.tunely.mac

/** Finds the programs that talk to Tunely over 127.0.0.1. */
object Programs {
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
