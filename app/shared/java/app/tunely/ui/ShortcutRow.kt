package app.tunely.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tunely.Pulse
import app.tunely.data.AppRoutes
import app.tunely.data.Shortcuts
import app.tunely.data.SiteRules
import app.tunely.data.Store
import app.tunely.data.Vault
import app.tunely.data.shortcutOn
import app.tunely.data.wayOfRule
import app.tunely.geo.AdBlock
import app.tunely.geo.AdListStatus
import app.tunely.geo.GeoRules
import app.tunely.service.TunnelStatus
import app.tunely.vpn.ProxyUse
import app.tunely.vpn.SharedProxy
import kotlinx.coroutines.delay

/*
 * The small buttons under the firewall and the VPN on the home page, on every system. What there is
 * a button for is in app.tunely.data.Shortcuts.
 */

/** WAITS: it is on, but something else has to be on too before it does anything. */
enum class ShortcutMood { OFF, WAITS, BUSY, ON, BAD }

/** A button: its name, how that is doing in a word or two, and what a tap does, or null if there is nothing to turn on yet. */
class ShortcutView(val title: String, val text: String, val icon: ImageVector, val mood: ShortcutMood, val does: String?)

/** What the buttons need to know about the system they are on. */
class ShortcutPlace(
    /** A Mac or a PC: it shares with its local network, as it has no hotspot of its own. */
    val computer: Boolean,
    /** Why the firewall stops nothing now, in two words, or null while it works. */
    val wall: String?,
    /** The firewall covers every program, not only those that follow the proxy settings. */
    val whole: Boolean = true,
)

/** The name of what the rule [key] is about, short enough for a button. */
private fun shortName(key: String) = SiteRules.name(key).substringBefore(':')

/** How the button [key] looks now, or null if what it was for is gone. */
fun shortcutView(key: String, vault: Vault, statuses: Map<String, TunnelStatus>, shared: SharedProxy.State, ads: AdListStatus, place: ShortcutPlace): ShortcutView? {
    val on = vault.shortcutOn(key) ?: return null
    fun view(title: String, icon: ImageVector, state: Pair<ShortcutMood, String>) =
        if (on) ShortcutView(title, state.second, icon, state.first, "Turn off") else ShortcutView(title, "Off", icon, ShortcutMood.OFF, "Turn on")

    /** A rule for sites. Those that block hold on a computer without the VPN too. */
    fun rule(name: String, target: String, icon: ImageVector) = view(
        when (target) {
            AppRoutes.DIRECT -> "$name direct"
            AppRoutes.BLOCK -> "$name blocked"
            else -> name
        },
        icon,
        when {
            place.wall != null -> ShortcutMood.WAITS to place.wall
            !vault.leads && !(place.computer && target == AppRoutes.BLOCK) -> ShortcutMood.WAITS to "VPN off"
            target == AppRoutes.DIRECT || target == AppRoutes.BLOCK -> ShortcutMood.ON to "On"
            else -> ShortcutMood.ON to (vault.profiles.firstOrNull { it.id == target }?.displayName ?: "VPN")
        },
    )
    return when (key) {
        Shortcuts.ADS -> view(
            "Ad block", TnIcons.Block,
            when {
                place.wall != null -> ShortcutMood.WAITS to place.wall
                !place.whole && !vault.leads -> ShortcutMood.WAITS to "VPN off"
                ads.names == 0 && ads.updating -> ShortcutMood.BUSY to "Loading"
                ads.names == 0 && ads.error != null -> ShortcutMood.BAD to "No list"
                else -> ShortcutMood.ON to "On"
            },
        )
        Shortcuts.SHARE -> view(
            if (place.computer) "Share" else "Hotspot", TnIcons.Wifi,
            when {
                shared.taken.isNotEmpty() -> ShortcutMood.BAD to "Port in use"
                vault.chain.isEmpty() -> ShortcutMood.WAITS to "VPN off"
                shared.addresses.isEmpty() -> ShortcutMood.WAITS to if (place.computer) "No network" else "Hotspot off"
                shared.devices > 0 -> ShortcutMood.ON to devices(shared.devices)
                else -> ShortcutMood.ON to "On"
            },
        )
        Shortcuts.TUNNELS -> {
            if (vault.tunnels.none { it.reverse }) return ShortcutView("Tunnels", "None yet", TnIcons.Proxy, ShortcutMood.OFF, null)
            val all = vault.wantedTunnels.filter { it.reverse }
            val up = all.count { isUp(it, statuses) }
            view(
                "Tunnels", TnIcons.Proxy,
                when (tunnelsMood(vault, statuses)) {
                    PortMood.UP -> ShortcutMood.ON to "$up up"
                    PortMood.BAD -> ShortcutMood.BAD to if (up > 0) "$up of ${all.size} up" else "Not up"
                    else -> ShortcutMood.BUSY to if (up > 0) "$up of ${all.size} up" else "Connecting"
                },
            )
        }
        else -> Shortcuts.ruleOf(key)?.let { rule(shortName(it), vault.wayOfRule(it), if (SiteRules.isCountry(it) || it == SiteRules.IR_SITES) TnIcons.Globe else TnIcons.Route) }
            ?: vault.ownRules.first { it.id == Shortcuts.ownOf(key) }.let { rule(it.displayName, it.target, TnIcons.Route) }
    }
}

/** What is known of the button [key] where buttons are chosen. */
fun aboutShortcut(key: String, computer: Boolean, device: String): String = when (key) {
    Shortcuts.ADS -> "Ads and trackers, in all apps"
    Shortcuts.SHARE -> if (computer) "Devices on the local network may use the VPN of this $device" else "Devices on the hotspot may use the VPN of this $device"
    Shortcuts.TUNNELS -> "All reverse tunnels together"
    Shortcuts.rule(SiteRules.IRAN) -> "Known Iranian sites, and addresses in Iran"
    Shortcuts.rule(SiteRules.IR_SITES) -> "Every name under .ir"
    else -> if (Shortcuts.ownOf(key) != null) "Your own list" else if (SiteRules.isCountry(Shortcuts.ruleOf(key).orEmpty())) "Sites of a country" else "Sites of a service"
}

/** After a tap: turns it on or off, and gets the lists that it needs. */
fun flipShortcut(key: String) {
    Store.flip(key)
    if (key == Shortcuts.ADS) AdBlock.sync()
    if (Shortcuts.ruleOf(key) != null) GeoRules.sync(onlyMissing = true)
}

/** Something that grows each time the button [key] has something to show for itself. */
private fun beatOf(key: String, vault: Vault): Long = when (key) {
    Shortcuts.SHARE -> ProxyUse.shared()
    Shortcuts.TUNNELS -> vault.tunnels.filter { it.reverse }.sumOf { ProxyUse.tunnel(it.id) }
    else -> Pulse.of(key)
}

/**
 * The buttons of [Vault.shortcuts], and one to change them. A tap is [onTap]; to hold one, or a click with
 * the right button, is [onHold]. While somebody looks ([seen]), one lights up when something passes
 * through it, the ad blocker in red for what it stops.
 */
@Composable
fun ShortcutRow(
    vault: Vault,
    statuses: Map<String, TunnelStatus>,
    shared: SharedProxy.State,
    ads: AdListStatus,
    place: ShortcutPlace,
    seen: Boolean,
    onTap: (String) -> Unit,
    onHold: (String) -> Unit,
    onEdit: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    /** There is little room, so a button with a long name gets more of it. */
    tight: Boolean = false,
) {
    val shown = vault.shortcuts.mapNotNull { k -> shortcutView(k, vault, statuses, shared, ads, place)?.let { k to it } }
    val beats = remember { mutableStateMapOf<String, Int>() }
    val now by rememberUpdatedState(vault)
    // However much happens, a button lights up once in each round: that can be read, and doesn't flicker.
    if (seen) LaunchedEffect(Unit) {
        val before = HashMap<String, Long>()
        while (true) {
            for (k in now.shortcuts) {
                val n = beatOf(k, now)
                val old = before.put(k, n)
                if (old != null && n > old) beats[k] = (beats[k] ?: 0) + 1
            }
            delay(ROUND_MS)
        }
    }
    fun share(v: ShortcutView) = if (tight) maxOf(v.title.length, v.text.length).coerceIn(8, 12) / 8f else 1f
    Row(modifier.fillMaxWidth()) {
        shown.forEach { (k, v) ->
            key(k) { ShortcutButton(v, if (k == Shortcuts.ADS) MaterialTheme.colorScheme.error else good(), beats[k] ?: 0, size, Modifier.weight(share(v)), { if (v.does == null) onHold(k) else onTap(k) }) { onHold(k) } }
        }
        ShortcutButton(ShortcutView("Edit", "", TnIcons.Edit, ShortcutMood.OFF, "Choose the buttons"), Color.Unspecified, 0, size, Modifier.weight(if (tight) 0.8f else 1f), onEdit, null)
    }
}

private const val ROUND_MS = 700L
private const val FADE_MS = 600

@Composable
private fun good(): Color = Palette.good(isDark())

@Composable
private fun isDark(): Boolean = MaterialTheme.colorScheme.background.luminance() < 0.5f

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ShortcutButton(v: ShortcutView, light: Color, beat: Int, size: Dp, modifier: Modifier, onTap: () -> Unit, onHold: (() -> Unit)?) {
    val cs = MaterialTheme.colorScheme
    val glow = remember { Animatable(0f) }
    val first = remember { beat }
    LaunchedEffect(beat) {
        if (beat == first) return@LaunchedEffect
        glow.snapTo(1f)
        glow.animateTo(0f, tween(FADE_MS))
    }
    val color = when (v.mood) {
        ShortcutMood.OFF -> cs.onSurfaceVariant
        ShortcutMood.WAITS, ShortcutMood.ON -> cs.primary
        ShortcutMood.BUSY -> Palette.warn(isDark())
        ShortcutMood.BAD -> cs.error
    }
    // What does nothing now doesn't light up either.
    val lit = if (v.mood == ShortcutMood.ON || v.mood == ShortcutMood.BUSY) glow.value else 0f
    val edit = onHold == null
    val hold by rememberUpdatedState(onHold)
    Column(
        modifier.clip(RoundedCornerShape(10.dp))
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent(PointerEventPass.Initial)
                        if (e.type != PointerEventType.Press || !e.buttons.isSecondaryPressed) continue
                        e.changes.forEach { it.consume() }
                        hold?.invoke()
                    }
                }
            }
            .combinedClickable(role = Role.Button, onClickLabel = v.does, onLongClickLabel = if (edit) null else "Open its settings", onLongClick = onHold, onClick = onTap)
            .padding(horizontal = 1.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val fill = when (v.mood) {
            ShortcutMood.OFF -> cs.onSurface.copy(alpha = if (edit) 0f else 0.06f)
            ShortcutMood.WAITS -> Color.Transparent
            else -> color.copy(alpha = 0.16f)
        }
        Box(
            Modifier.size(size)
                .drawBehind { if (lit > 0f) drawCircle(light.copy(alpha = 0.30f * lit), this.size.minDimension / 2 * (1f + 0.18f * lit)) }
                .background(if (lit > 0f) lerp(fill, light.copy(alpha = 0.34f), lit) else fill, CircleShape)
                .then(
                    if (edit) Modifier.drawBehind {
                        val w = 1.2.dp.toPx()
                        drawCircle(cs.onSurfaceVariant.copy(alpha = 0.5f), this.size.minDimension / 2 - w, style = Stroke(w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))))
                    } else if (v.mood == ShortcutMood.WAITS) Modifier.border(1.2.dp, color.copy(alpha = 0.45f), CircleShape) else Modifier,
                ),
            contentAlignment = Alignment.Center,
        ) { Icon(v.icon, null, Modifier.size(size * 0.45f), tint = if (lit > 0f) lerp(color, light, lit) else color) }
        Text(
            v.title, Modifier.padding(top = 5.dp), fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
            color = if (edit) cs.onSurfaceVariant else cs.onSurface,
        )
        if (v.text.isNotEmpty()) Text(
            v.text, fontSize = 10.5.sp, lineHeight = 14.sp, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = if (v.mood == ShortcutMood.OFF || v.mood == ShortcutMood.WAITS) cs.onSurfaceVariant else color,
        )
    }
}
