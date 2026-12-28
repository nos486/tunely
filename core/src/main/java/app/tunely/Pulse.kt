package app.tunely

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.LongAdder

/**
 * Counts what happens, so that a button on the home page can show it: each time an ad is blocked, or a rule
 * decides about a site. Whoever wants to see it looks at the numbers now and then. To count costs next to nothing.
 */
object Pulse {
    private val counts = ConcurrentHashMap<String, LongAdder>()

    fun hit(key: String) = (counts[key] ?: counts.computeIfAbsent(key) { LongAdder() }).increment()

    /** How often so far, since Tunely started. */
    fun of(key: String): Long = counts[key]?.sum() ?: 0
}
