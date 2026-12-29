package app.tunely.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.tunely.data.ExitIp
import app.tunely.service.Phase
import app.tunely.service.TunnelStatus
import app.tunely.ssh.formatBytes

/** One way in the graph on the home screen, and who takes it. */
@Composable
fun LaneCard(lane: Lane, look: LaneLook, st: TunnelStatus?, exit: ExitIp?, place: LanePlace, onGate: (GateRule) -> Unit, proxy: ProxyLive?, onProxy: () -> Unit, gateOpen: (Gate) -> Boolean = { true }, gateRate: (Gate) -> Long = { 0 }, onClick: () -> Unit) {
    val (fill, edge) = look.strength
    val shape = RoundedCornerShape(Ds.radiusM)
    val speed = if (!look.flows) null else if (lane.kind == LaneKind.DIRECT) look.rate.takeIf { look.busy } else Traffic.of(lane.profile?.id).lastOrNull()?.let { it.up + it.down }
    Column(
        place.card.fillMaxWidth().clip(shape).background(look.color.copy(alpha = fill))
            .border(1.dp, look.color.copy(alpha = edge), shape)
            .clickable(role = Role.Button, onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 11.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            if (lane.profile != null) Badge(lane.profile, exit, 28.dp)
            else Box(Modifier.size(28.dp).background(look.color.copy(alpha = 0.15f), RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                Icon(look.icon ?: TnIcons.Globe, null, Modifier.size(16.dp), tint = look.color)
            }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        when (lane.kind) {
                            LaneKind.DIRECT -> "Direct"
                            LaneKind.BLOCKED -> "Blocked"
                            else -> lane.profile?.displayName.orEmpty()
                        },
                        Modifier.weight(1f, fill = false), fontWeight = FontWeight.Medium, fontSize = Ds.textName, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    when (lane.kind) {
                        LaneKind.VPN -> Tag("VPN", Tone.Solid)
                        LaneKind.PROXY -> Tag("Proxy", Tone.Accent)
                        else -> {}
                    }
                }
                val trouble = st?.phase.let { it == Phase.ERROR || it == Phase.RECONNECTING }
                Muted(
                    if (trouble) (if (st?.phase == Phase.ERROR) "Not working" else st?.message.orEmpty().ifEmpty { "Reconnecting…" })
                    else listOfNotNull(lane.who, lane.gates.takeIf { lane.kind == LaneKind.DIRECT && it.isNotEmpty() }?.let { "${it.size + 1} ways out" }, lane.via.takeIf { it.isNotEmpty() }?.let { "via ${it.joinToString(" › ")}" }).joinToString(" · "),
                    color = if (trouble) StatusColors.Bad else MaterialTheme.colorScheme.onSurfaceVariant, lines = 1,
                )
            }
            if (speed != null) Text(formatBytes(speed) + "/s", fontFamily = Mono, fontSize = Ds.textMono, color = look.color, maxLines = 1)
        }
        if (lane.apps.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppIconStack(lane.apps, max = 5, size = 22.dp)
            // Beside the rows of single networks, this one says what the rest takes.
            if (lane.kind == LaneKind.DIRECT && lane.gates.isNotEmpty()) Text(ANY_NETWORK, fontSize = Ds.textMeta, maxLines = 1)
        }
        if (lane.sites.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(TnIcons.Route, "Sites", Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Muted(lane.sites.joinToString(", "), lines = 1)
        }
        if (lane.nets.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(TnIcons.Servers, "Networks", Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(lane.netsText, fontFamily = Mono, fontSize = Ds.textMono, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        GateRows(lane, place, { onGate(it.rules.first()) }) { gate ->
            val open = gateOpen(gate)
            val rate = gateRate(gate)
            AppIconStack(gate.apps, max = 3, size = 22.dp)
            Text(
                if (open) gate.title else "${gate.title} · not connected, no internet", Modifier.weight(1f).padding(start = 8.dp),
                fontSize = Ds.textMeta, color = if (open) MaterialTheme.colorScheme.onSurface else StatusColors.Bad, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (open && rate >= 1024) Text(formatBytes(rate) + "/s", Modifier.padding(start = 8.dp), fontFamily = Mono, fontSize = Ds.textMono, color = look.color, maxLines = 1)
        }
        ProxyRow(proxy, place, onProxy) { live ->
            Column(Modifier.weight(1f)) {
                live.senders("phone").forEach { (who, what) -> Text("$who · $what", fontSize = Ds.textMeta, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                Muted("By the proxy, " + live.line("phone").substringAfterLast(", "), lines = 1)
            }
            if (live.rate > 0) Text(formatBytes(live.rate) + "/s", Modifier.padding(start = 8.dp), fontFamily = Mono, fontSize = Ds.textMono, color = look.color, maxLines = 1)
        }
    }
}

/** A tunnel that is up, under the graph: it is beside the ways there, with a login of its own. */
@Composable
fun TunnelRow(line: TunnelLine, onClick: () -> Unit) {
    val shape = RoundedCornerShape(Ds.radiusM)
    Row(
        Modifier.fillMaxWidth().clip(shape).border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .clickable(onClickLabel = "Open the tunnels", role = Role.Button, onClick = onClick).padding(horizontal = 11.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(TnIcons.Proxy, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            Text(line.title, fontWeight = FontWeight.Medium, fontSize = Ds.textMeta, maxLines = 1)
            Muted(line.detail, lines = 1)
        }
        if (line.rate >= 1024) Text(formatBytes(line.rate) + "/s", fontFamily = Mono, fontSize = Ds.textMono, color = MaterialTheme.colorScheme.primary, maxLines = 1)
    }
}
