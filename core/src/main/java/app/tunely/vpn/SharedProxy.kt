package app.tunely.vpn

import app.tunely.Attention
import app.tunely.Host
import app.tunely.data.LogBus
import app.tunely.data.ProxyPorts
import app.tunely.data.Store
import app.tunely.data.Vault
import app.tunely.service.TunnelHub
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InterfaceAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap

/**
 * With [Vault.shareProxy], the main proxy also for devices on the phone's hotspot or the computer's local
 * network. They come out at the VPN's connection, and find nothing while none runs. It listens only at the
 * addresses that [Host.sharedAddresses] gives, never at all of them.
 */
object SharedProxy {
    data class State(
        /** Where others find it, the most likely one first. Empty while there is no network to share with. */
        val addresses: List<String> = emptyList(),
        /** How many devices used it in the last [SEEN_MS]. */
        val devices: Int = 0,
        /** Ports that could not be opened. */
        val taken: Set<Int> = emptySet(),
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    private val doors = HashMap<Pair<String, Int>, ProxyDoor>()
    /** When each device last came. */
    private val seen = ConcurrentHashMap<InetAddress, Long>()
    private val watching = Mutex()

    /** Keeps it as it should be, until it is cancelled. */
    suspend fun watch(): Unit = watching.withLock {
        try {
            Store.vault.map { v -> v.proxyPorts.takeIf { v.shares } }.distinctUntilChanged().collectLatest { ports ->
                if (ports == null) return@collectLatest close()
                while (true) {
                    // A hotspot comes and goes without a word to other programs.
                    sync(ports, runCatching { Host.current.sharedAddresses() }.getOrDefault(emptyList()))
                    // So that what a long connection uses is noted on its day.
                    ProxyUse.collect()
                    delay(if (Attention.screenOn) LOOK_MS else UNSEEN_LOOK_MS)
                }
            }
        } finally {
            close()
        }
    }

    @Synchronized
    internal fun sync(ports: ProxyPorts, at: List<InterfaceAddress>, now: Long = System.currentTimeMillis()) {
        val want = at.filter { it.address is Inet4Address }.flatMap { a -> listOf(ports.socks, ports.http).map { (a.address.hostAddress to it) to a } }.toMap()
        (doors.keys - want.keys).forEach { doors.remove(it)?.close() }
        val taken = HashSet<Int>()
        for ((key, a) in want) if (key !in doors) try {
            doors[key] = ProxyDoor(key.second, TunnelHub::vpnPort, { comesFrom(it, a) }, a.address) { Store.vault.value.chain.lastOrNull()?.id }.start()
            LogBus.i(null, "Other devices can use the proxy at ${key.first}:${key.second}")
        } catch (e: IOException) {
            taken += key.second
            if (key.second !in _state.value.taken) LogBus.w(null, "The proxy at ${key.first}:${key.second} can't be opened: ${e.message}")
        }
        seen.values.removeAll { now - it > SEEN_MS }
        _state.value = State(want.keys.map { it.first }.distinct(), seen.size, taken)
    }

    /** Only from that network itself: a router may pass on what comes from farther away. */
    private fun comesFrom(client: Socket, a: InterfaceAddress): Boolean {
        val from = client.inetAddress
        if (!sameNetwork(from, a.address, a.networkPrefixLength.toInt())) return false
        seen[from] = System.currentTimeMillis()
        return true
    }

    internal fun sameNetwork(a: InetAddress, b: InetAddress, prefix: Int): Boolean {
        val x = a.address
        val y = b.address
        return x.size == y.size && (0 until prefix.coerceIn(0, x.size * 8)).all { i -> (x[i / 8].toInt() xor y[i / 8].toInt()) shr (7 - i % 8) and 1 == 0 }
    }

    @Synchronized
    private fun close() {
        doors.values.forEach { it.close() }
        doors.clear()
        seen.clear()
        _state.value = State()
    }

    private const val LOOK_MS = 5_000L
    private const val UNSEEN_LOOK_MS = 30_000L
    private const val SEEN_MS = 5 * 60_000L
}
