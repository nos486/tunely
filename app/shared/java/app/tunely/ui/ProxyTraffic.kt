package app.tunely.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.tunely.data.AppRoutes
import app.tunely.data.SiteRules
import app.tunely.data.UsageHistory
import app.tunely.data.Used
import app.tunely.data.ForwardType
import app.tunely.data.Vault
import app.tunely.service.Phase
import app.tunely.service.TunnelStatus
import app.tunely.ssh.formatBytes
import app.tunely.vpn.ProxyUse
import kotlin.math.roundToInt

/*
 * What the Proxy page says about its traffic, on every system.
 */

/** Someone who uses the proxy: [name] is "This phone", or what the device seems to be. */
data class ProxyUser(val id: String, val name: String, val address: String, val open: Int, val today: Used, val last: Long) {
    val here: Boolean get() = id == ProxyUse.HERE
}

fun proxyUserName(id: String, device: String) = if (id == ProxyUse.HERE) "This $device" else ProxyUse.kindOf(id).ifEmpty { "Device" }

/** Those of today: this device first, and then the one that used the most. */
fun proxyUsers(users: List<ProxyUse.User>, history: UsageHistory, today: Long, device: String): List<ProxyUser> {
    val day = history.days[today].orEmpty()
    val now = users.associateBy { it.id }
    return (day.keys + users.filter { it.open > 0 }.map { it.id }).distinct().map { id ->
        ProxyUser(id, proxyUserName(id, device), if (id == ProxyUse.HERE) "127.0.0.1" else id, now[id]?.open ?: 0, day[id] ?: Used(), history.last[id] ?: 0)
    }.sortedWith(compareBy<ProxyUser> { !it.here }.thenByDescending { it.today.total }.thenBy { it.id })
}

/** The proxy while something uses it: programs on this device ([here]), and so many others. [rate] is in bytes a second. */
data class ProxyLive(val here: Boolean, val devices: Int, val open: Int, val rate: Long, /** What the other devices seem to be, for those that told. */ val names: List<String> = emptyList())

/**
 * What uses the proxy now, or only what goes through the connection [way], or null if nothing does. Programs close and
 * open connections all the time, so whoever sent or received something a moment ago is still there.
 */
fun proxyLive(users: List<ProxyUse.User>, way: String? = null): ProxyLive? {
    fun open(u: ProxyUse.User) = if (way == null) u.open else u.ways[way]?.open ?: 0
    fun moved(key: String) = Traffic.of(key).takeLast(LINGER).any { it.up + it.down > 0 }
    val key = if (way == null) Traffic.PROXY else Traffic.way(way)
    val lately = moved(key)
    val now = users.filter { u -> open(u) > 0 || lately && (way == null || way in u.ways) && moved(Traffic.user(u.id)) }
    if (now.isEmpty()) return null
    val others = now.filter { it.id != ProxyUse.HERE }
    return ProxyLive(now.size > others.size, others.size, now.sumOf(::open), Traffic.lately(key), others.map { ProxyUse.kindOf(it.id) }.filter { it.isNotEmpty() })
}

/** In seconds. */
private const val LINGER = 20

/**
 * Who sends through the proxy, a line for each kind in the graph: the programs on this device, and the other devices
 * of its network or hotspot, by what they seem to be if all of them told.
 */
fun ProxyLive.senders(device: String): List<Pair<String, String>> = listOfNotNull(
    if (here) "Programs" to "on this $device" else null,
    if (devices > 0) "Devices on the network" to (if (names.size == devices) names.distinct().joinToString(", ") else devices(devices)) else null,
)

/** A tunnel that is up, as a line under the graph. [rate] is in bytes a second. */
data class TunnelLine(val id: String, val title: String, val detail: String, val rate: Long)

/** The tunnels that are up now. They have a login of their own, so they are beside the ways of the graph, and not on one. */
fun tunnelLines(vault: Vault, statuses: Map<String, TunnelStatus>, device: String): List<TunnelLine> =
    vault.tunnels.filter { it.on && statuses[it.key]?.phase == Phase.CONNECTED }.map { t ->
        val f = t.forward
        val server = vault.profiles.firstOrNull { it.id == t.server }?.displayName ?: "the server"
        val (title, detail) = if (t.bridge) "Bridge" to "another phone goes out " + (if (t.exit == AppRoutes.DIRECT) "from this $device" else "by ${vault.exitName(t.exit)}") else when (f.type) {
            ForwardType.REMOTE -> "Port tunnel" to "$server:${f.bindPort} comes in to this $device:${f.targetPort}"
            ForwardType.LOCAL -> "Port tunnel" to "this $device:${f.bindPort} reaches ${f.targetHost}:${f.targetPort} from $server"
            ForwardType.DYNAMIC -> "Proxy tunnel" to "programs at 127.0.0.1:${f.bindPort} go out from $server"
            ForwardType.REMOTE_SOCKS -> "Reverse tunnel" to "programs on $server go out " + if (t.exit == AppRoutes.DIRECT) "from this $device" else "by ${vault.exitName(t.exit).replaceFirstChar { if (t.exit == SiteRules.VPN) it.lowercase() else it.toString() }}"
        }
        TunnelLine(t.id, title, detail, Traffic.lately(Traffic.tunnel(t.id)))
    }

/** "This phone and 2 devices, 17 connections". */
fun ProxyLive.line(device: String): String =
    listOfNotNull(if (here) "This $device" else null, if (devices > 0) devices(devices) else null).joinToString(" and ") + ", " + if (open == 0) "no connection now" else connections(open)

private fun connections(n: Int) = if (n == 1) "1 connection" else "$n connections"

/** Whether the proxy can be used now, by whomever. */
val Vault.proxyOn: Boolean get() = chain.isNotEmpty()

/** Under the name of a user: "192.168.43.20, 4 connections". */
fun ProxyUser.line(ago: String): String = address + when {
    open > 0 -> ", ${connections(open)}"
    last > 0 -> ", $ago"
    else -> ""
}

/** "↓ 1.2 MB/s  ↑ 40 KB/s" while something passes, and what has passed otherwise. Empty before anything did. */
fun tunnelTraffic(id: String): String {
    val now = Traffic.of(Traffic.tunnel(id)).lastOrNull() ?: Speed(0, 0)
    val all = ProxyUse.tunnelUsed(id).total
    return if (now.up + now.down > 0) " · ↓ ${formatBytes(now.down)}/s  ↑ ${formatBytes(now.up)}/s" else if (all > 0) " · ${formatBytes(all)} used" else ""
}

/** The end of the scale: a round number that [top] fits under, and never so small that a sign of life looks like a peak. */
internal fun scaleFor(top: Long): Long {
    var unit = 8 * 1024L
    while (true) {
        for (k in listOf(1L, 2L, 4L)) if (top <= unit * k) return unit * k
        unit *= 8
    }
}

/**
 * The last minute, received and sent on one scale, the newest at the right edge. The one under the finger or
 * the mouse goes to [onPick], counted back from the newest, and null when that has left.
 */
@Composable
fun SpeedGraph(speeds: List<Speed>, down: Color, up: Color, grid: Color, picked: Int?, modifier: Modifier, onPick: (Int?) -> Unit) {
    val pick by rememberUpdatedState(onPick)
    val what = speeds.lastOrNull().let { "The last minute. Now ${formatBytes(it?.down ?: 0)}/s down and ${formatBytes(it?.up ?: 0)}/s up" }
    Canvas(
        modifier.semantics { contentDescription = what }.pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val e = awaitPointerEvent()
                    val p = e.changes.first()
                    // Nothing is consumed, so the page still scrolls from here.
                    val gone = e.type == PointerEventType.Exit || e.type == PointerEventType.Release || p.isConsumed
                    pick(if (gone) null else ((1 - p.position.x / size.width) * (Traffic.SECONDS - 1)).roundToInt().coerceIn(0, Traffic.SECONDS - 1))
                }
            }
        },
    ) {
        val line = 2.dp.toPx()
        val top = scaleFor(speeds.maxOfOrNull { maxOf(it.up, it.down) } ?: 0)
        val step = size.width / (Traffic.SECONDS - 1)
        fun y(v: Long) = size.height - line / 2 - (size.height - line) * v / top
        for (i in 0..2) (line / 2 + (size.height - line) * i / 2).let { drawLine(grid, Offset(0f, it), Offset(size.width, it), 1.dp.toPx()) }
        fun draw(values: List<Long>, color: Color, tint: Float) {
            val all = List(Traffic.SECONDS - values.size) { 0L } + values
            val path = Path()
            all.forEachIndexed { i, v ->
                if (i == 0) path.moveTo(0f, y(v)) else {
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
            drawPath(area, Brush.verticalGradient(listOf(color.copy(alpha = tint), color.copy(alpha = 0f))))
            drawPath(path, color, style = Stroke(line, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        draw(speeds.map { it.down }, down, 0.20f)
        draw(speeds.map { it.up }, up, 0.10f)
        if (picked != null) {
            val x = size.width - picked * step
            val s = speeds.getOrNull(speeds.lastIndex - picked) ?: Speed(0, 0)
            drawLine(grid.copy(alpha = 0.5f), Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
            drawCircle(down, 4.dp.toPx(), Offset(x, y(s.down)))
            drawCircle(up, 4.dp.toPx(), Offset(x, y(s.up)))
        }
    }
}
