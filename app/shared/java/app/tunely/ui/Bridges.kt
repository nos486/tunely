package app.tunely.ui

import app.tunely.data.AppRoutes
import app.tunely.data.Bridge
import app.tunely.data.BridgeGift
import app.tunely.data.Bundle
import app.tunely.data.PortTunnel
import app.tunely.data.Profile
import app.tunely.data.SealedLink
import app.tunely.data.Store
import app.tunely.data.Vault
import app.tunely.data.ruleBundle
import app.tunely.data.tunnelBundle
import app.tunely.service.Phase
import app.tunely.service.TunnelStatus
import app.tunely.ssh.BridgeServer
import app.tunely.xray.BadLinkException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/*
 * Bridges between two phones (app.tunely.data.Bridge), and the links for a part of the app, as every system words
 * them. [device] is "phone", "Mac" or "PC".
 */

const val BRIDGE_WHAT = "Two phones meet at an SSH server that both can reach, and this one goes online through the other. Nothing is installed on the server."

/** Work on the server of a bridge. It goes on when its page is left. */
object BridgeDesk {
    sealed interface State {
        data object Idle : State
        data class Busy(val text: String) : State
        /** [gone] when it was the deletion of the bridge [id] that failed. */
        data class Failed(val text: String, val id: String = "", val gone: Boolean = false) : State
        data class Done(val id: String) : State
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state

    fun seen() {
        if (_state.value !is State.Busy) _state.value = State.Idle
    }

    fun make(server: Profile, name: String, exit: String) = work("Setting up the server") { make(server, name, exit, null) }

    /** Ends what had the old link, and makes another one. */
    fun renew(b: Bridge) = work("Making new keys", b.id) { make(loginOf(b), b.name, b.exit, b) }

    fun delete(b: Bridge) = work("Taking the keys off the server", b.id, gone = true) {
        BridgeServer.remove(loginOf(b), b)
        Store.deleteBridge(b.id)
        ""
    }

    private fun make(server: Profile, name: String, exit: String, old: Bridge?): String {
        val b = BridgeServer.make(server, name, exit, old)
        // It may have been locked or unlocked meanwhile.
        Store.putBridge(b.copy(locked = Store.vault.value.bridges.firstOrNull { it.id == b.id }?.locked ?: true))
        return b.id
    }

    /** The full login to the server of [b]: the one that it was made with, or the same one added again. */
    private fun loginOf(b: Bridge): Profile = Store.vault.value.sshServers.let { all ->
        fun Profile.fits() = host == b.host && port == b.sshPort && username == b.username
        all.firstOrNull { it.id == b.server && it.fits() } ?: all.firstOrNull { it.fits() }
            ?: throw IllegalStateException("Tunely has no login for ${b.username}@${b.host} any more. Add that SSH server again")
    }

    private fun work(text: String, id: String = "", gone: Boolean = false, block: () -> String) {
        if (_state.value is State.Busy) return
        _state.value = State.Busy(text)
        scope.launch {
            _state.value = try {
                State.Done(block())
            } catch (e: Exception) {
                State.Failed(e.message ?: "It didn't work", id, gone)
            }
        }
    }
}

/** What the other phone can go out by. The server in the middle would lead nowhere new. */
fun bridgeExits(vault: Vault, server: String): List<Profile> = vault.shownProfiles.filter { Bridge.canExit(it) && it.id != server }

fun Vault.bridgeExitName(b: Bridge): String = if (b.exit.isEmpty()) "Internet" else profiles.firstOrNull { it.id == b.exit }?.displayName ?: "Deleted VPN"

fun Vault.middleOf(b: Bridge): String = profiles.firstOrNull { it.id == b.server }?.displayName ?: b.host

/** How a bridge that was made here is doing. [reach] is how many steps of the way are there: the server, the other phone and what is behind it. */
class BridgeView(val on: Boolean, val use: PortState, val other: PortState?, val reach: Int, val hint: String)

fun bridgeView(b: Bridge, statuses: Map<String, TunnelStatus>, on: Boolean, now: Long): BridgeView {
    val st = statuses[b.id]
    val waits = st?.phase == Phase.RECONNECTING && OFFLINE in st.lastError
    return when {
        !on -> BridgeView(false, if (st?.phase == Phase.ERROR) PortState(st.message, PortMood.BAD) else PortState("Off", PortMood.OFF), null, 0, "")
        st?.phase == Phase.CONNECTED -> BridgeView(true, PortState("Connected for ${inWords(now - st.since)}", PortMood.UP), PortState("Online", PortMood.UP), 3, "")
        waits -> BridgeView(
            true, PortState("Waiting for the other phone", PortMood.BUSY), PortState("It was turned off, or has no internet", PortMood.BUSY), 1,
            "The server answers, so the problem is on the other phone. The bridge comes back by itself.",
        )
        st?.phase == Phase.ERROR -> BridgeView(true, PortState(st.message, PortMood.BAD), null, 0, "")
        st?.phase == Phase.RECONNECTING -> BridgeView(true, PortState(st.lastError.ifEmpty { "Reconnecting" }, PortMood.BUSY), null, 0, "")
        else -> BridgeView(true, PortState("Connecting…", PortMood.BUSY), null, 0, "")
    }
}

/** See app.tunely.ssh.BridgeOffline. */
private const val OFFLINE = "other phone is not connected"

/** How this device's side of somebody's bridge is doing, for the big button. */
class GiveView(val mood: PortMood, val title: String, val text: String)

fun giveView(t: PortTunnel, vault: Vault, statuses: Map<String, TunnelStatus>, now: Long, device: String): GiveView {
    val s = portState(t, statuses, now, device)
    val trouble = vault.exitTrouble(t, statuses)
    return when {
        !t.on -> GiveView(PortMood.OFF, "Bridge is off", "${if (device == "phone") "Tap" else "Click"} to give internet to the other phone")
        s.mood == PortMood.UP && trouble != null -> GiveView(PortMood.BUSY, "Almost there", trouble)
        s.mood == PortMood.UP -> GiveView(PortMood.UP, "Bridge is on", "Giving internet for ${inWords(now - (statuses[t.key]?.since ?: now))}")
        s.mood == PortMood.BAD -> GiveView(PortMood.BAD, "Not connected", s.text)
        else -> GiveView(PortMood.BUSY, "Connecting", s.text)
    }
}

// ---- Links ----

/** A link of [SealedLink] that was opened, pasted or scanned, until its question is answered. */
object Incoming {
    private val _link = MutableStateFlow<String?>(null)
    val link: StateFlow<String?> = _link

    /** Whether there is one in [text]. If so, it is asked about. */
    fun take(text: String?): Boolean {
        _link.value = SealedLink.find(text.orEmpty()) ?: return false
        return true
    }

    fun done() {
        _link.value = null
    }
}

/** What such a link has in it: the other side of a bridge, or a part of the app. */
class Opened(val gift: BridgeGift?, val bundle: Bundle?) {
    /** Adds it. Throws with what to tell the user. */
    fun add() {
        gift?.let(Store::acceptGift)
        bundle?.let(Store::addBundle)
    }

    companion object {
        /** Slow with a [code], on purpose. Throws [BadLinkException]. */
        fun of(link: String, code: String? = null): Opened {
            val o = SealedLink.open(link, code)
            return when (o.kind) {
                SealedLink.BRIDGE -> Opened(BridgeGift.of(o.text), null)
                SealedLink.TUNNELS, SealedLink.RULES -> Opened(null, Bundle.of(o.text))
                else -> throw BadLinkException("This link is from a newer version. Update Tunely")
            }
        }
    }
}

/** A part of what is in a link, in a row. */
class LinkPart(val title: String, val text: String)

/** Something to hand over as a link or QR code: what it is called, what is in it, and the text to send it with. */
class Handover(val title: String, val hint: String, val parts: List<LinkPart>, val make: (code: String?) -> String, private val message: String) {
    /** Most messengers make no link of tunely://, so it goes as the address of a page that opens the app. What is after the # never leaves the browser. */
    fun web(link: String): String = PAGE + link.removePrefix("tunely://")

    fun letter(link: String): String =
        "$message\n${web(link)}\n\nIf it doesn't open in Tunely: copy this whole message, then choose Add, Import from clipboard there."

    companion object {
        /** site/public/open.html */
        private const val PAGE = "https://tunely-5qt.pages.dev/open#"

        fun bridge(vault: Vault, b: Bridge): Handover {
            val exit = vault.profiles.firstOrNull { it.id == b.exit }
            return Handover(
                "Link for the other phone", "Open it on the phone that gives internet. Use it on one phone only.",
                listOfNotNull(
                    LinkPart(
                        "A key only for this bridge",
                        if (b.strict) "It opens no shell and no other port. Your own password or key is not in it"
                        else "It opens no shell. Your server's SSH is too old to keep it to one port. Your own password or key is not in it",
                    ),
                    exit?.let { LinkPart(it.displayName, "The whole VPN with its login, as in a normal share link") },
                ),
                { code -> b.gift(Store.vault.value).link(code) },
                "Help me go online through your phone: “${b.name}”. Install Tunely from https://github.com/nos486/tunely, then open this link on that phone:",
            )
        }

        fun tunnels(vault: Vault, ids: Collection<String>): Handover {
            val bundle = vault.tunnelBundle(ids)
            val kept = vault.tunnels.filter { it.id in ids }.flatMap { t -> listOf(t.server, t.exit) + t.rules.map { it.target } }.toSet()
            val left = vault.profiles.filter { x -> x.id in kept && bundle.profiles.none { it.id == x.id } }
            return Handover(
                "Export tunnels", "They come in turned off on the other device.",
                bundle.profiles.map { LinkPart(it.displayName, "${it.address}, with its password or key") } +
                    left.map { LinkPart(it.displayName, "Can't go into a link. The tunnel waits for the VPN there") },
                { code -> vault.tunnelBundle(ids).link(code) }, "My tunnels for Tunely:",
            )
        }

        fun rules(vault: Vault, id: String): Handover {
            val b = vault.ruleBundle(id)
            val r = b.routes!!
            return Handover(
                "Export rules", "They come in as a profile of their own. Nothing there is replaced.",
                listOfNotNull(
                    LinkPart(r.name, r.summary),
                    b.named.takeIf { it.isNotEmpty() }?.let { n -> LinkPart(n.joinToString(", ") { it.name }, "Only their names. Connections are not in this link") },
                ),
                { code -> b.link(code) }, "My rules “${r.name}” for Tunely:",
            )
        }
    }
}

/** What to say about a [Bundle] before it is added. */
fun Bundle.question(): String = if (routes != null) "Add the rules “${routes!!.name}”?" else if (tunnels.size == 1) "Add 1 tunnel?" else "Add ${tunnels.size} tunnels?"

fun Bundle.added(): String = if (routes != null) "The rules are in use now, as a profile of their own" else "Added. Turn them on under Proxy, Tunnels"

/** This device is here only to help with a bridge: all that is saved came with that. */
val Vault.onlyHelps: Boolean get() = helping.size == 1 && chain.isEmpty() && shownProfiles.all { it.id == helping.single().exit }

/** "Its own internet" or the VPN that came with the bridge. */
fun Vault.givesBy(t: PortTunnel, device: String): String = if (t.exit == AppRoutes.DIRECT) "This $device's own internet" else exitName(t.exit)
