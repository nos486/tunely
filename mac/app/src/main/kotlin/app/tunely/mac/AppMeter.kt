package app.tunely.mac

import app.tunely.data.LogBus
import app.tunely.data.Usage
import app.tunely.data.Used
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.concurrent.thread

/**
 * Tells [Usage] what each app uses while this computer's traffic goes through a connection.
 *
 * macOS counts by itself, and its own nettop reads the counters: one nettop for as long as the
 * connection holds, which says something every second while somebody looks, and rarely otherwise.
 * On other systems a program of Tunely's says the same (desktop/native). Nothing here is in the way
 * of the traffic.
 */
class AppMeter(
    /** Tunely's own programs carry what the others use, which would count twice. */
    private val own: List<String>,
    private val nettop: (seconds: Int) -> Process = Programs::count,
    /** Where the programs with these numbers and names are. */
    private val paths: (Map<Int, String>) -> Map<Int, String> = Programs::paths,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    @Volatile private var process: Process? = null
    private var reader: Thread? = null

    @Synchronized
    fun start() {
        if (job != null) return
        Usage.started(null)
        job = scope.launch {
            Usage.watchers.map { it > 0 }.distinctUntilChanged().collect { watched -> read(if (watched) WATCHED_SEC else ALONE_SEC) }
        }
    }

    @Synchronized
    fun stop() {
        val j = job ?: return
        job = null
        j.cancel()
        end()
        Usage.stopped()
    }

    @Synchronized
    private fun read(seconds: Int) {
        if (job == null) return
        end()
        val p = try {
            nettop(seconds)
        } catch (e: Exception) {
            LogBus.w(null, "What each app uses can't be counted: ${e.message}")
            return
        }
        process = p
        // The counts of another nettop are others. Its first ones are what the next are compared to.
        last = null
        reader = thread(isDaemon = true, name = "app-meter") {
            val samples = Samples(::counted)
            runCatching { p.inputStream.bufferedReader().forEachLine(samples::line) }
            samples.end()
            if (process === p) LogBus.w(null, "What each app uses is no longer counted: what counts it has ended")
        }
    }

    /** Ends nettop, and waits until the last it said is counted. */
    private fun end() {
        val p = process
        // First, or the reader takes it for one that ended by itself.
        process = null
        p?.destroy()
        reader?.join(2_000)
        reader = null
    }

    // From here on, all is for the one thread that reads.

    /** What each app has used since Tunely started. */
    private val sums = HashMap<String, Used>()

    /** The last counts, by process. */
    @Volatile private var last: Map<Int, Count>? = null

    /** The app of each process seen, with the name that nettop gives it: numbers are used again. */
    private val apps = HashMap<Int, Pair<String, String>>()

    /** Apps by the names of their processes, for a process that has ended before anybody could look where it is. */
    private val byName = HashMap<String, String>()

    private fun appFor(name: String, path: String?): String = path?.let { p -> Programs.appOf(p, own).also { byName[name] = it } } ?: byName[name] ?: name

    private fun counted(now: Map<Int, Count>) {
        val before = last
        last = now
        if (before != null) {
            val new = now.mapNotNull { (pid, c) ->
                val old = before[pid]?.takeIf { it.name == c.name }?.used ?: Used()
                val u = Used((c.used.up - old.up).coerceAtLeast(0), (c.used.down - old.down).coerceAtLeast(0))
                if (u.total > 0) pid to u else null
            }
            val strangers = new.map { it.first }.filter { apps[it]?.first != now.getValue(it).name }
            if (strangers.isNotEmpty()) {
                val found = runCatching { paths(strangers.associateWith { now.getValue(it).name }) }.getOrDefault(emptyMap())
                strangers.forEach { apps[it] = now.getValue(it).name to appFor(now.getValue(it).name, found[it]) }
            }
            for ((pid, u) in new) {
                val app = apps.getValue(pid).second
                if (app != OWN) sums[app] = (sums[app] ?: Used()) + u
            }
            apps.keys.retainAll(now.keys)
        }
        Usage.report(HashMap(sums))
    }

    class Count(val name: String, val used: Used)

    /** Puts nettop's lines together: a header with the names of the columns, then a line for each process. */
    class Samples(private val onSample: (Map<Int, Count>) -> Unit) {
        private var columns: List<String> = emptyList()
        private var sample = HashMap<Int, Count>()

        fun line(text: String) {
            val parts = text.split(',')
            if ("bytes_in" in parts) {
                // The next sample starts, so this one is whole.
                end()
                columns = parts
                return
            }
            val m = parts.firstNotNullOfOrNull { process.matchEntire(it.trim()) } ?: return
            fun of(column: String) = parts.getOrNull(columns.indexOf(column))?.trim()?.toLongOrNull() ?: 0
            // A line that can't be read must not end the counting.
            sample[m.groupValues[2].toIntOrNull() ?: return] = Count(m.groupValues[1], Used(up = of("bytes_out"), down = of("bytes_in")))
        }

        fun end() {
            if (sample.isNotEmpty()) onSample(sample)
            sample = HashMap()
        }

        private companion object {
            val process = Regex("""(.*\D.*)\.(\d+)""")
        }
    }

    companion object {
        /** The system's own programs in the background. */
        val SYSTEM: String get() = Programs.SYSTEM

        /** What [Programs.appOf] says for Tunely's own. */
        const val OWN = ""
        private const val WATCHED_SEC = 1
        private const val ALONE_SEC = 10

        /** The name of an app in [Usage]. */
        fun name(app: String): String = if (app == SYSTEM) Os.NAME else if (app == MacApps.OTHERS) "Other programs" else MacApps.name(app)
    }
}
