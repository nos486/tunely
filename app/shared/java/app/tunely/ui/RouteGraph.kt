package app.tunely.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import app.tunely.data.Exit
import app.tunely.data.RuleSection
import app.tunely.service.Phase
import app.tunely.service.TunnelStatus
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** Where the lanes start; left of that are the device and the lines to them. */
private val LINES = 82.dp
/** How much more room there is for the stations, if there are any. The lines are straight in the last part. */
private val STATIONS = 22.dp
private val STRAIGHT = 32.dp
/** How wide the boxes of the senders are, and the room for the lines from them. */
private val SENDERS = 214.dp
private val SENDER_LINES = 34.dp
/** How far the two hubs are from the middle, when the proxy has one too. */
private val HUB_APART = 36.dp

/**
 * Who sends, as a box left of the graph where there is room for it: the apps of this device, or with [proxy], what
 * comes in by the proxy, such as other devices of the network. [rate] is in bytes a second.
 */
data class Sender(val icon: ImageVector, val title: String, val text: String, val proxy: Boolean, val rate: Long = 0)
private val STATION = 24.dp
private val DEVICE = 44.dp

/**
 * The phone or the Mac, and a line from it to every way that its traffic takes. Dots run along a line
 * while something is sent or received there. It is whole but faint while nothing is, and dashed while nothing can be.
 * Apps with a rule have a line of their own, through a station for each rule ([Lane.gates]). So has what uses the
 * proxy, which runs on this device and sends all of it to the end of that line.
 */
@Composable
fun RouteGraph(
    lanes: List<Lane>,
    statuses: Map<String, TunnelStatus>,
    /** The VPN is up. While it isn't, the lanes tell what would be. */
    on: Boolean,
    device: ImageVector,
    deviceName: String,
    /** Bytes a second that take this way now. */
    rate: (Lane) -> Long,
    /** Draws the dots. False while nobody sees the graph, which would be drawn all the time. */
    moves: Boolean = true,
    /** What the rules of a gate ask for is there: the kind of network, that is. */
    gateOpen: (Gate) -> Boolean = { true },
    /** Bytes a second of these apps now. */
    gateRate: (Gate) -> Long = { 0 },
    /** A tap on a station. */
    onGate: (GateRule) -> Unit = {},
    /** A tap on the station of a network of the computer. */
    onExit: (Exit) -> Unit = {},
    /** What the proxy sends this way now, or null while nothing uses it. */
    proxy: (Lane) -> ProxyLive? = { null },
    /** A tap on its station. */
    onProxy: () -> Unit = {},
    /** Boxes left of the graph for who sends. Those of the proxy are left out while nothing uses it. */
    senders: List<Sender> = emptyList(),
    /** One way, in the look of the app. */
    card: @Composable (Lane, LaneLook, LanePlace) -> Unit,
) {
    val places = remember { mutableStateMapOf<String, LanePlace>() }
    val lives = lanes.mapNotNull { lane -> proxy(lane)?.let { lane.key to it } }.toMap()
    val gated = lives.isNotEmpty() || lanes.any { it.gates.isNotEmpty() }
    val lines = if (gated) LINES + STATIONS else LINES
    val shown = senders.filter { !it.proxy || lives.isNotEmpty() }
    // The proxy has a hub of its own, under that of the device.
    val twoHubs = shown.any { it.proxy }
    val left = if (shown.isEmpty()) 0.dp else SENDERS + SENDER_LINES
    val apart = if (twoHubs) HUB_APART else 0.dp
    val senderAt = remember { mutableStateMapOf<Int, Float>() }
    var whole by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val accent = MaterialTheme.colorScheme.primary
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val hairline = MaterialTheme.colorScheme.onSurface.copy(alpha = if (dark) 0.07f else 0.09f)
    val looks = lanes.map { it to lookOf(it, statuses, on, accent, dark, rate(it)) }
    val run = remember { mutableFloatStateOf(0f) }
    // With pauses, not with every frame of the screen: at up to 120 a second, that would cost battery
    // for dots that move this slowly.
    val gates = lanes.flatMap { lane -> lane.gates.map { GateLine(lane, it, gateLookOf(lane, it, statuses, accent, dark, gateOpen(it), gateRate(it))) } }
    val proxies = lanes.mapNotNull { lane -> lives[lane.key]?.let { lane to LaneLook(accent, flows = statuses[lane.profile?.id]?.phase == Phase.CONNECTED, closed = false, null, it.rate) } }
    // What the proxy sends has a line of its own, so the ordinary one moves only for the rest.
    // A connection that is only a proxy carries nothing else.
    val ordinary = looks.filter { (lane, _) -> lane.open && !(lane.kind == LaneKind.PROXY && lane.key in lives) }.map { (lane, look) ->
        lane to if (lane.key !in lives) look else LaneLook(look.color, look.flows, look.closed, look.icon, minOf(look.rate, Traffic.besideProxy(lane.key)))
    }
    if (moves && (looks.any { it.second.busy } || gates.any { it.look.busy } || proxies.any { it.second.busy })) LaunchedEffect(Unit) {
        while (true) {
            delay(STEP_MS)
            run.floatValue = (run.floatValue + STEP_MS / ROUND_MS) % 1f
        }
    }

    Box(Modifier.fillMaxWidth().onPlaced { whole = it }) {
        Canvas(Modifier.matchParentSize()) {
            val from = Offset((left + DEVICE).toPx(), size.height / 2 - apart.toPx())
            val fromProxy = Offset(from.x, size.height / 2 + apart.toPx())
            // The ones that stand out are drawn last, over the others where they leave together.
            val straight = if (gated) STRAIGHT.toPx() else 0f
            val ends = ordinary.mapNotNull { (lane, look) -> places[lane.key]?.middle(lane, lane.key in lives)?.let { it to look } } +
                gates.mapNotNull { g -> places[g.lane.key]?.middle(g.gate)?.let { it to g.look } } +
                proxies.mapNotNull { (lane, look) -> places[lane.key]?.proxyMiddle?.let { it to look } }
            val ofProxy = proxies.map { it.second }.toSet()
            ends.sortedBy { (_, l) -> if (l.busy) 2 else if (l.flows) 1 else 0 }.forEach { (y, look) ->
                link(if (twoHubs && look in ofProxy) fromProxy else from, Offset((left + lines).toPx(), y), straight, look, run)
            }
            // From each sender to its hub.
            shown.forEachIndexed { i, s ->
                val y = senderAt[i] ?: return@forEachIndexed
                val hub = if (s.proxy) fromProxy else from
                link(Offset(SENDERS.toPx(), y), Offset(hub.x - DEVICE.toPx(), hub.y), 0f, LaneLook(if (s.proxy) accent else muted, flows = true, closed = false, null, s.rate), run)
            }
        }
        Box(
            Modifier.align(Alignment.CenterStart).offset(x = left, y = -apart).size(DEVICE).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .border(1.5.dp, if (on) accent.copy(alpha = 0.6f) else hairline, CircleShape),
            contentAlignment = Alignment.Center,
        ) { Icon(device, deviceName, Modifier.size(22.dp), tint = if (on) accent else muted) }
        if (twoHubs) Box(
            Modifier.align(Alignment.CenterStart).offset(x = left, y = apart).size(DEVICE).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .border(1.5.dp, accent.copy(alpha = 0.6f), CircleShape).clickable(role = Role.Button, onClick = onProxy),
            contentAlignment = Alignment.Center,
        ) { Icon(TnIcons.Proxy, "Proxy", Modifier.size(22.dp), tint = accent) }
        if (shown.isNotEmpty()) Column(Modifier.align(Alignment.CenterStart).width(SENDERS), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val shape = RoundedCornerShape(10.dp)
            shown.forEachIndexed { i, s ->
                Row(
                    Modifier.fillMaxWidth().onPlaced { box -> whole?.takeIf { it.isAttached }?.let { senderAt[i] = it.localPositionOf(box, Offset.Zero).y + box.size.height / 2f } }
                        .clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHigh).border(1.dp, hairline, shape).padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(s.icon, null, Modifier.size(16.dp), tint = if (s.proxy) accent else muted)
                    Column {
                        Text(s.title, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(s.text, fontSize = 11.sp, lineHeight = 14.sp, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        Column(Modifier.padding(start = left + lines), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            looks.forEach { (lane, look) ->
                key(lane.key) {
                    val place = remember { LanePlace() }
                    places[lane.key] = place
                    card(lane, look, place)
                }
            }
        }
        gates.forEach { g ->
            key(g.lane.key, g.gate.key) {
                val exit = g.gate.exit
                val marks = if (exit != null) listOf(Mark(TnIcons.Cable, exit.title) { onExit(exit) }) else g.gate.rules.map { Mark(it.icon, it.title) { onGate(it) } }
                Station(marks, g.look, Modifier.align(Alignment.TopStart).station(left + lines, marks.size) { places[g.lane.key]?.middle(g.gate) })
            }
        }
        proxies.forEach { (lane, look) ->
            key(lane.key, "proxy") {
                Station(listOf(Mark(TnIcons.Proxy, "Proxy", onProxy)), look, Modifier.align(Alignment.TopStart).station(left + lines, 1) { places[lane.key]?.proxyMiddle })
            }
        }
    }
}

/** On the straight end of its line, with room for [n] signs. */
private fun Modifier.station(lines: Dp, n: Int, middle: () -> Float?) = offset {
    // Out of sight until its row has a place.
    val y = middle() ?: return@offset IntOffset(-10_000, 0)
    IntOffset((lines - STRAIGHT / 2 - STATION / 2).roundToPx(), (y - (STATION * n).toPx() / 2).roundToInt())
}

private class GateLine(val lane: Lane, val gate: Gate, val look: LaneLook)

/** Where the lines to one card end. The card tells by using these modifiers. */
@Stable
class LanePlace {
    private var top by mutableFloatStateOf(Float.NaN)
    private var height by mutableFloatStateOf(0f)
    private val rows = mutableStateMapOf<Any, Offset>()
    private var proxyRow by mutableStateOf<Offset?>(null)
    private var at: LayoutCoordinates? = null

    /** For the card as a whole, before what gives it a size and a look. */
    val card: Modifier = Modifier.onPlaced {
        at = it
        top = it.positionInParent().y
        height = it.size.height.toFloat()
    }

    /** For the row in it with the apps of [gate]. */
    fun row(gate: Gate): Modifier = Modifier.onPlaced { row ->
        placeOf(row)?.let { rows[gate.key] = it }
    }

    /** For the row in it about the proxy. */
    val proxy: Modifier = Modifier.onPlaced { row -> placeOf(row)?.let { proxyRow = it } }

    /** Where a row begins in the card, and how high it is. */
    private fun placeOf(row: LayoutCoordinates): Offset? = at?.takeIf { it.isAttached }?.localPositionOf(row, Offset.Zero)?.let { Offset(it.y, row.size.height.toFloat()) }

    /** The middle of a row, or null until it is known. */
    internal fun middle(gate: Gate): Float? = rows[gate.key]?.let { top + it.x + it.y / 2 }?.takeUnless { it.isNaN() }

    internal val proxyMiddle: Float? get() = proxyRow?.let { top + it.x + it.y / 2 }?.takeUnless { it.isNaN() }

    /** The middle of what is over the first of those rows. [proxy]: there is one about that. */
    internal fun middle(lane: Lane, proxy: Boolean): Float? {
        if (lane.gates.isEmpty() && !proxy) return (top + height / 2).takeUnless { it.isNaN() }
        val starts = lane.gates.mapNotNull { rows[it.key]?.x } + listOfNotNull(proxyRow?.x?.takeIf { proxy })
        return starts.minOrNull()?.let { top + it / 2 }?.takeUnless { it.isNaN() }
    }
}

private class Mark(val icon: ImageVector, val title: String, val onClick: () -> Unit)

/** The signs on a line: one for each rule of the apps that take it, or that of the proxy. */
@Composable
private fun Station(marks: List<Mark>, look: LaneLook, modifier: Modifier) {
    val color = if (look.flows) look.color else Palette.bad(MaterialTheme.colorScheme.background.luminance() < 0.5f)
    Column(modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh).background(color.copy(alpha = 0.14f)).border(1.5.dp, color.copy(alpha = 0.7f), CircleShape)) {
        marks.forEach { m ->
            Box(Modifier.size(STATION).clickable(role = Role.Button, onClick = m.onClick), contentAlignment = Alignment.Center) {
                Icon(m.icon, m.title + if (look.flows) "" else ", no connection", Modifier.size(14.dp), tint = color)
            }
        }
    }
}

val GateRule.icon: ImageVector get() = when (this) {
    GateRule.VPN_ONLY -> TnIcons.Lock
    GateRule.WIFI -> TnIcons.Wifi
    GateRule.MOBILE -> TnIcons.Signal
    GateRule.WIRED -> TnIcons.Cable
}

val GateRule.title: String get() = when (this) {
    GateRule.VPN_ONLY -> "VPN only"
    GateRule.WIFI -> "Wi-Fi only"
    GateRule.MOBILE -> "Mobile data only"
    GateRule.WIRED -> "Wired only"
}

/** What a row says its apps are kept to: "VPN only, Wi-Fi only", or the name of the computer's network. */
val Gate.title: String get() = exit?.let { it.name.ifEmpty { it.card } } ?: rules.joinToString(", ") { it.title }

/** More about the network of a computer: "eth0, gateway 192.168.1.1". Empty for all others. */
val Gate.detail: String get() = exit?.let { e -> listOfNotNull(e.card.takeIf { e.name.isNotEmpty() && it != e.name }, e.gateway.takeIf { it.isNotEmpty() }?.let { "gateway $it" }).joinToString(", ") }.orEmpty()

/** The sign for the rules of this part. */
val RuleSection.icon: ImageVector get() = when (this) {
    RuleSection.TUNNELS -> TnIcons.Proxy
    RuleSection.NEAR -> TnIcons.Servers
    RuleSection.LISTS -> TnIcons.Route
    RuleSection.SITES -> TnIcons.Globe
    else -> TnIcons.Shield
}

/** What the rules are about, in one text: "YouTube, Telegram and 3 more". [name] gives that of an app. */
fun LaneRules.text(name: (String) -> String): String = rules.take(MOST_RULES).joinToString(", ") { r ->
    if (r.apps.isEmpty()) r.what else r.apps.take(2).joinToString(", ", transform = name) + (if (r.apps.size > 2) " and ${r.apps.size - 2} more" else "") + ": " + r.what
} + if (rules.size > MOST_RULES) " and ${rules.size - MOST_RULES} more" else ""

private const val MOST_RULES = 6

/** A row for each part of the firewall's list with rules that lead this way. */
@Composable
fun RuleRows(lane: Lane, name: @Composable (String) -> String, size: TextUnit) = lane.rules.forEach { r ->
    val names = r.rules.take(MOST_RULES).flatMap { it.apps.take(2) }.distinct().associateWith { name(it) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(r.section.icon, r.section.title, Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(r.text { names[it] ?: it }, fontSize = size, lineHeight = size * 1.35f, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** The rows of a card that the lines of its gates lead to. [content] shows some apps and what they are kept to. A tap opens the list, as the station does. */
@Composable
fun GateRows(lane: Lane, place: LanePlace, onGate: (Gate) -> Unit, content: @Composable RowScope.(Gate) -> Unit) = lane.gates.forEach { gate ->
    key(gate.key) {
        Row(
            // As high as the station, and wide enough to be hit.
            place.row(gate).fillMaxWidth().heightIn(min = STATION * maxOf(1, gate.rules.size) + 2.dp).clickable(onClickLabel = "Show the list for ${gate.title}") { onGate(gate) },
            verticalAlignment = Alignment.CenterVertically,
        ) { content(gate) }
    }
}

/** The row of a card that the proxy's line leads to. [content] tells who uses it. */
@Composable
fun ProxyRow(live: ProxyLive?, place: LanePlace, onProxy: () -> Unit, content: @Composable RowScope.(ProxyLive) -> Unit) {
    if (live != null) Row(
        place.proxy.fillMaxWidth().heightIn(min = STATION + 2.dp).clickable(onClickLabel = "Open the proxy page", onClick = onProxy),
        verticalAlignment = Alignment.CenterVertically,
    ) { content(live) }
}

/** How a way looks: [flows] while traffic can take it, [closed] when it leads nowhere. [rate] is what takes it now, in bytes a second. */
class LaneLook(val color: Color, val flows: Boolean, val closed: Boolean, val icon: ImageVector?, val rate: Long = 0) {
    /** Not for the few bytes that only keep a connection open. */
    val busy: Boolean get() = flows && rate >= BUSY

    /** How strong its card stands out: the background, and the line around it. */
    val strength: Pair<Float, Float> get() = if (busy || closed) 0.08f to 0.35f else if (flows) 0.05f to 0.2f else 0.03f to 0.15f
}

private const val BUSY = 1_024L
private const val STEP_MS = 40L
private const val ROUND_MS = 2_600f

private fun lookOf(lane: Lane, statuses: Map<String, TunnelStatus>, on: Boolean, accent: Color, dark: Boolean, rate: Long): LaneLook {
    val up = statuses[lane.profile?.id]?.phase == Phase.CONNECTED
    return when (lane.kind) {
        LaneKind.DIRECT -> LaneLook(Palette.good(dark), flows = lane.who != NOTHING, closed = false, TnIcons.Globe, rate)
        LaneKind.BLOCKED -> LaneLook(Palette.bad(dark), flows = false, closed = true, TnIcons.Close)
        LaneKind.PROXY -> LaneLook(accent, flows = up, closed = false, null, rate)
        else -> LaneLook(accent, flows = (on || !lane.open || lane.apart) && up && lane.who != NOTHING, closed = false, null, rate)
    }
}

/** The line of a gate is there for its apps also while the VPN is off for all others. */
private fun gateLookOf(lane: Lane, gate: Gate, statuses: Map<String, TunnelStatus>, accent: Color, dark: Boolean, open: Boolean, rate: Long): LaneLook {
    val direct = lane.kind == LaneKind.DIRECT
    val up = direct || statuses[lane.profile?.id]?.phase == Phase.CONNECTED
    return LaneLook(if (direct) Palette.good(dark) else accent, flows = open && up, closed = false, null, rate)
}

private const val DOTS = 3

private fun DrawScope.link(from: Offset, to: Offset, straight: Float, look: LaneLook, run: State<Float>) {
    val bend = (to.x - straight - from.x) * 0.6f
    val end = if (look.closed) to.copy(x = to.x - 10.dp.toPx()) else to
    val path = Path().apply {
        moveTo(from.x, from.y)
        cubicTo(from.x + bend, from.y, end.x - straight - bend, end.y, end.x - straight, end.y)
        if (straight > 0) lineTo(end.x, end.y)
    }
    if (!look.flows) {
        val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
        drawPath(path, look.color.copy(alpha = 0.45f), style = Stroke(1.5.dp.toPx(), pathEffect = dash))
        if (look.closed) {
            val r = 4.dp.toPx()
            val c = end.copy(x = end.x + r)
            drawLine(look.color, c - Offset(r, r), c + Offset(r, r), 2.dp.toPx(), StrokeCap.Round)
            drawLine(look.color, c + Offset(-r, r), c + Offset(r, -r), 2.dp.toPx(), StrokeCap.Round)
        }
        return
    }
    if (!look.busy) return drawPath(path, look.color.copy(alpha = 0.3f), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
    drawPath(path, look.color.copy(alpha = 0.16f), style = Stroke(7.dp.toPx(), cap = StrokeCap.Round))
    drawPath(path, look.color.copy(alpha = 0.75f), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
    val way = PathMeasure().apply { setPath(path, false) }
    repeat(DOTS) { i ->
        val at = (run.value + i / DOTS.toFloat()) % 1f
        drawCircle(look.color, 2.6.dp.toPx(), way.getPosition(at * way.length))
    }
}
