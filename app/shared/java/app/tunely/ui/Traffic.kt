package app.tunely.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import app.tunely.data.Store
import app.tunely.data.Used
import app.tunely.service.TunnelStatus
import app.tunely.vpn.ProxyUse

/** Bytes a second. */
data class Speed(val up: Long, val down: Long)

/** How fast each connection was in the last minute, as long as someone was looking. */
object Traffic {
    const val SECONDS = 60
    private class Seen(val at: Long, val since: Long, val sent: Long, val received: Long)

    private val before = HashMap<String, Seen>()
    private val speeds = mutableStateMapOf<String, List<Speed>>()

    /** The newest last. */
    fun of(id: String?): List<Speed> = speeds[id].orEmpty()

    /** That of the last seconds at its fastest, so that one quiet second doesn't look like the end. */
    fun lately(id: String?): Long = of(id).takeLast(LATELY).maxOfOrNull { it.up + it.down } ?: 0

    /** Everything that the device sends and receives, for [around]. Goes with each [sample]. */
    fun sampleAll(s: Speed) {
        speeds[ALL] = (of(ALL) + s).takeLast(SECONDS)
    }

    /**
     * What goes around all connections: the rest of everything after what [outer] carry, the
     * connections that reach the internet by themselves. The two are not counted at the same moment, so
     * theirs is taken from a second more at each end, and with something for what encryption adds. So
     * little next to much isn't seen, but nothing is seen where there is none.
     */
    fun around(outer: Collection<String>): Long = rest(ALL, outer)

    /** What the connection [id] carries besides that of the proxy. */
    fun besideProxy(id: String): Long = rest(id, listOf(way(id)))

    private fun rest(whole: String, outer: Collection<String>): Long {
        val all = of(whole).dropLast(1).takeLast(WINDOW)
        if (all.isEmpty()) return 0
        val sum = all.sumOf { it.up + it.down }
        val theirs = outer.sumOf { id -> of(id).takeLast(WINDOW + 2).sumOf { it.up + it.down } }
        return ((sum - theirs * 115 / 100) / all.size).coerceAtLeast(0)
    }

    private const val ALL = " all"
    private const val LATELY = 3
    private const val WINDOW = 6

    /** All that goes through the proxies of this device, whoever sends it. */
    const val PROXY = " proxy"

    /** The key in [of] of one user of the proxy, by its id in [ProxyUse]. */
    fun user(id: String) = " proxy/$id"

    /** The same of all that the proxy sends through one connection, by the id of that. */
    fun way(id: String) = " way/$id"

    /** The same of a [app.tunely.data.PortTunnel], by its id. */
    fun tunnel(id: String) = " tunnel/$id"

    private val counted = HashMap<String, Used>()
    private var countedAt = 0L

    /** What each user of the proxy and each tunnel has used so far, by their ids. Goes with each [sample]. */
    fun sampleProxy(
        users: Map<String, Used> = ProxyUse.users.value.associate { it.id to it.used },
        tunnels: Map<String, Used> = Store.vault.value.tunnels.associate { it.id to ProxyUse.tunnelUsed(it.id) },
        now: Long = System.currentTimeMillis(),
        ways: Map<String, Used> = ProxyUse.users.value.flatMap { it.ways.entries }.groupBy({ it.key }, { it.value.used }).mapValues { (_, u) -> u.fold(Used(), Used::plus) },
    ) {
        val ms = now - countedAt
        val first = countedAt == 0L
        // Two close together say nothing about a second.
        if (!first && ms < 500) return
        countedAt = now
        fun next(key: String, u: Used): Speed? {
            // One that wasn't there a second ago began from nothing.
            val old = counted.put(key, u) ?: Used()
            if (first) return null
            return Speed((u.up - old.up).coerceAtLeast(0) * 1000 / ms, (u.down - old.down).coerceAtLeast(0) * 1000 / ms).also { speeds[key] = (of(key) + it).takeLast(SECONDS) }
        }
        val all = users.mapNotNull { (id, u) -> next(user(id), u) }
        if (!first) speeds[PROXY] = (of(PROXY) + Speed(all.sumOf { it.up }, all.sumOf { it.down })).takeLast(SECONDS)
        tunnels.forEach { (id, u) -> next(tunnel(id), u) }
        ways.forEach { (id, u) -> next(way(id), u) }
    }

    private var from = 0L

    /** After a time without samples. The bytes are not counted then either, so those from before [now] would make a peak. */
    fun restart(now: Long = System.currentTimeMillis()) {
        from = now
        before.clear()
        counted.clear()
        countedAt = 0
        speeds.clear()
    }

    fun sample(statuses: Map<String, TunnelStatus>, now: Long = System.currentTimeMillis()) {
        statuses.forEach { (id, s) ->
            if (s.countedAt < from) return@forEach
            val old = before.put(id, Seen(now, s.since, s.sent, s.received))
            if (s.proxyPort == 0) {
                speeds.remove(id)
                return@forEach
            }
            // Counted from zero again after every new connection.
            val ms = (now - (old?.at ?: now)).takeIf { it > 0 } ?: return@forEach
            val new = old!!.since != s.since
            val up = (s.sent - if (new) 0 else old.sent).coerceAtLeast(0) * 1000 / ms
            val down = (s.received - if (new) 0 else old.received).coerceAtLeast(0) * 1000 / ms
            speeds[id] = (of(id) + Speed(up, down)).takeLast(SECONDS)
        }
    }
}

/** A line for [values], the newest at the right edge, over a tint that fades away. */
@Composable
fun Sparkline(values: List<Long>, color: Color, modifier: Modifier) = Canvas(modifier) {
    val line = 1.5.dp.toPx()
    val top = (values.maxOrNull() ?: 0).coerceAtLeast(1)
    val step = size.width / (Traffic.SECONDS - 1)
    val all = List(Traffic.SECONDS - values.size) { 0L } + values
    fun y(v: Long) = size.height - line - (size.height - 2 * line) * v / top
    val path = Path()
    all.forEachIndexed { i, v ->
        if (i == 0) path.moveTo(0f, y(v)) else {
            // Soft corners: halfway between two points, the line runs flat.
            val x = i * step
            path.cubicTo(x - step / 2, y(all[i - 1]), x - step / 2, y(v), x, y(v))
        }
    }
    val area = Path().apply {
        addPath(path)
        lineTo(size.width, size.height)
        lineTo(0f, size.height)
        close()
    }
    drawPath(area, Brush.verticalGradient(listOf(color.copy(alpha = 0.22f), color.copy(alpha = 0f))))
    drawPath(path, color, style = Stroke(line, cap = StrokeCap.Round, join = StrokeJoin.Round))
}
