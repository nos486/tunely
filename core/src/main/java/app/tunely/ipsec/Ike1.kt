package app.tunely.ipsec

import app.tunely.tunnel.BadPacketException
import app.tunely.tunnel.Bytes
import app.tunely.tunnel.TunnelAddress
import app.tunely.tunnel.VpnConfigException
import app.tunely.tunnel.getByte
import app.tunely.tunnel.getInt
import app.tunely.tunnel.getShort
import java.io.IOException
import java.net.InetAddress
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * A sign-in with a name of one's own inside IKEv1, for a tunnel that carries IP packets: XAuth for the
 * username and password, and "mode config" for the address, as FortiGate and Cisco do it.
 */
class RemoteAccess(
    /** Empty for a server that wants no more than the key. */
    val username: String,
    val password: String,
    /** Aggressive mode: says our name in the clear, by which the server finds the right key. */
    val aggressive: Boolean,
    /** The name the server is to know us by, or empty. */
    val localId: String,
    /** Asks the user, such as for a one-time code, and waits. Null if there is nobody to ask, or they cancelled. */
    val ask: ((title: String, hint: String) -> String?)? = null,
)

/**
 * The client's side of IKEv1 (RFC 2409) with a pre-shared key: main mode, or aggressive mode, then
 * quick mode for the keys of an ESP tunnel, always inside UDP (RFC 3947) as an app can't send ESP
 * itself. For L2TP that is in transport mode, and with [remote] it is a tunnel for IP packets. The server may start a quick mode of its own later on, when its keys get old.
 *
 * Driven from outside by one thread, with [receive] and [tick].
 */
internal class Ike1(
    psk: String,
    /** The server's address, if known. */
    private val serverIp: ByteArray?,
    private val now: () -> Long,
    /** Sends a message, to port 4500 if the flag is set, else to port 500. */
    private val send: (ByteArray, Boolean) -> Unit,
    /** New keys for ESP: from the server and to it. */
    private val onKeys: (Esp, Esp) -> Unit,
    /** The server is done with the keys we send with that have this number. */
    private val onDelete: (Int) -> Unit,
    private val log: (String) -> Unit,
    private val remote: RemoteAccess? = null,
) {
    private val psk = psk.toByteArray()

    /** An address of ours, as it could be behind a NAT. The server only repeats it. */
    private val ownIp = byteArrayOf(192.toByte(), 168.toByte(), (RANDOM.nextInt(200) + 20).toByte(), (RANDOM.nextInt(250) + 2).toByte())

    private inner class PhaseOne(
        /** For aggressive mode, which has no time to agree on a group: the one to use. */
        val group: Int = 0,
    ) {
        val cookie = ByteArray(8).also { RANDOM.nextBytes(it) }
        var theirCookie = ByteArray(8)
        val nonce = nonce()
        val offer = offer(group)
        val aggressive = group != 0
        var hash = ""
        var suite: Suite? = null
        var dh: Dh? = if (group == 0) null else Dh.of(group)
        /** The server says whether it is still there when asked. */
        var answersProbes = false
        var theirPublic = ByteArray(0)
        var skeyid = ByteArray(0)
        var skeyidD = ByteArray(0)
        var skeyidA = ByteArray(0)
        var key = ByteArray(0)
        var iv = ByteArray(0)
        /** What we wait for: message 2, 4 or 6 of main mode, message 2 of aggressive mode, or 0 when it is done. */
        var step = 2
        val prf get() = "Hmac$hash"
        val since = now()
        var renewAt = Long.MAX_VALUE
    }

    /** One quick mode, by its message number. */
    private inner class QuickMode(val id: Int, var iv: ByteArray, val ours: Boolean) {
        val nonce = nonce()
        val spi = RANDOM.nextInt() or 0x01000000 and 0x7FFFFFFF
        var theirNonce = ByteArray(0)
        var theirSpi = 0
        var suite: Suite? = null
        var shared = ByteArray(0)
        /** A key exchange of its own, if it has one (PFS). */
        var dh: Dh? = null
        var done = false
        val since = now()
    }

    private var phase: PhaseOne? = null
    /** Being made to replace [phase], which goes on working until then. */
    private var next: PhaseOne? = null
    private val quick = LinkedHashMap<Int, QuickMode>()

    /** The last message that needs an answer. */
    private var pending: ByteArray? = null
    private var pendingFloated = false
    private var sentAt = 0L
    private var tries = 0

    private var lastIn = ByteArray(0)
    private var lastOut: Pair<ByteArray, Boolean>? = null

    var failure: Exception? = null
        private set
    /** ESP can start. */
    var ready = false
        private set

    // ---- Only with [remote] ----

    /** What the server gave us, before [ready]. */
    var address: TunnelAddress? = null
        private set
    /** When the server last said something that nobody else could have said. */
    @Volatile var heardAt = now()
        private set
    /** Whether [probe] gets an answer. */
    val answersProbes get() = phase?.answersProbes == true
    private var passwordSent = false
    /** What the answer to a message was, for when the server repeats it. The latest few. */
    private val replies = ArrayDeque<Pair<ByteArray, ByteArray>>()
    /** The exchanges for the sign-in and the address, by message number, with what the next message starts from. */
    private val talks = HashMap<Int, ByteArray>()
    private var addressTalk = 0
    /** Since when it is the server's turn, or 0. */
    private var waitingSince = 0L
    /** Which of the guesses is being tried: the group of aggressive mode, and then the one for new keys. */
    private var groupTry = 0
    private var pfsTry = 0
    private var pfsGroups = listOf(0)

    fun start() = beginPhaseOne()

    private fun beginPhaseOne() {
        if (remote?.aggressive == true) return beginAggressive()
        val p = PhaseOne()
        next = p
        // Once the server is known to be there on port 4500, there is no going back to 500.
        val payloads = listOf(Payload(SA, p.offer), Payload(VENDOR, NAT_T), Payload(VENDOR, DPD)) +
            if (remote == null) listOf() else listOf(Payload(VENDOR, XAUTH))
        ask(message(p, MAIN, 0, payloads), floated = phase != null)
    }

    private fun beginAggressive() {
        val p = PhaseOne(GROUP_GUESSES[groupTry % GROUP_GUESSES.size])
        next = p
        val payloads = listOf(
            Payload(SA, p.offer), Payload(KE, p.dh!!.public), Payload(NONCE, p.nonce), Payload(ID, ourName()),
            Payload(VENDOR, NAT_T), Payload(VENDOR, XAUTH), Payload(VENDOR, DPD),
        )
        ask(message(p, AGGRESSIVE, 0, payloads), false)
    }

    /** Aggressive mode has to guess the group of the key exchange, and a wrong guess often gets no answer at all. */
    private fun nextGroup(): Boolean {
        if (++groupTry >= GROUP_GUESSES.size * 2) return false
        beginAggressive()
        return true
    }

    /** The name we go by: the one the user gave, or an address. */
    private fun ourName(): ByteArray {
        val id = remote?.localId.orEmpty()
        return Bytes().byte(if (id.isEmpty()) 1 else if ('@' in id) 3 else 2).byte(0).short(0).add(if (id.isEmpty()) ownIp else id.toByteArray()).done()
    }

    private fun ask(m: ByteArray, floated: Boolean) {
        pending = m
        pendingFloated = floated
        sentAt = now()
        tries = 1
        out(m, floated)
    }

    private fun out(m: ByteArray, floated: Boolean) {
        lastOut = m to floated
        send(m, floated)
    }

    private fun answered() {
        pending = null
    }

    fun tick() {
        val t = now()
        quick.values.removeAll { t - it.since > 60_000 }
        phase?.let {
            if (next == null && t > it.renewAt) {
                // That would mean a new sign-in and maybe another address, which is what a new connection does.
                if (remote != null) return fail(IOException("Time to renew the connection's keys"))
                beginPhaseOne()
            }
        }
        if (waitingSince != 0L && t - waitingSince > SERVERS_TURN_MS) return fail(IOException("The server stopped answering during the sign-in"))
        val m = pending ?: return
        if (t - sentAt < 1000L * (1 shl (tries - 1).coerceAtMost(2))) return
        if (remote != null && !ready && tries >= GUESS_TRIES) {
            if (next?.aggressive == true && nextGroup()) return
            if (next == null && address != null && nextPfs()) return
        }
        if (tries >= MAX_TRIES) {
            fail(IOException(when {
                remote != null && !ready && next == null -> if (address == null) "The server gave this device no address" else NO_TUNNEL
                next?.aggressive == true -> "The server doesn't answer IPsec (UDP port 500). It may use main mode, or another local ID"
                ready -> "The server stopped answering"
                next?.step == 6 -> WRONG_KEY
                next?.step == 2 -> "The server doesn't answer IPsec (UDP port 500)"
                else -> "The server stopped answering during the IPsec sign-in. The network may block UDP port 4500"
            }))
            return
        }
        tries++
        sentAt = t
        send(m, pendingFloated)
    }

    /** Asks for new ESP keys, such as when the ones in use get old. */
    fun renewKeys() {
        val p = phase ?: return
        if (quick.values.any { it.ours && !it.done }) return
        beginQuickMode(p)
    }

    /** Tells the server that we leave, so it doesn't hold the old connection against the next one. */
    fun stop(spi: Int?) {
        val p = phase ?: return
        if (spi != null) inform(p, Payload(DELETE, Bytes().int(1).byte(ESP).byte(4).short(1).int(spi).done()))
        inform(p, Payload(DELETE, Bytes().int(1).byte(ISAKMP).byte(16).short(1).add(p.cookie).add(p.theirCookie).done()))
    }

    /** Asks the server whether it is still there. */
    fun probe() {
        val p = phase ?: return
        inform(p, Payload(NOTIFY, Bytes().int(1).byte(ISAKMP).byte(16).short(ARE_YOU_THERE).add(p.cookie).add(p.theirCookie).int(++probes).done()))
    }

    private var probes = RANDOM.nextInt(1 shl 20)

    // ---- Messages ----

    private fun message(p: PhaseOne, exchange: Int, id: Int, payloads: List<Payload>): ByteArray {
        val body = join(payloads)
        return ikeHeader(p.cookie, p.theirCookie, payloads.first().type, VERSION, exchange, 0, id, body.size) + body
    }

    /** Encrypts too. Returns the message and what the next one in this exchange starts from. */
    private fun sealed(p: PhaseOne, exchange: Int, id: Int, iv: ByteArray, payloads: List<Payload>): Pair<ByteArray, ByteArray> {
        val suite = p.suite!!
        val body = join(payloads)
        val block = suite.cipher.block
        val data = crypt(p, Cipher.ENCRYPT_MODE, iv, body.copyOf((body.size + block - 1) / block * block))
        val m = ikeHeader(p.cookie, p.theirCookie, payloads.first().type, VERSION, exchange, ENCRYPTED, id, data.size) + data
        return m to data.copyOfRange(data.size - block, data.size)
    }

    private fun crypt(p: PhaseOne, mode: Int, iv: ByteArray, data: ByteArray): ByteArray = p.suite!!.cipher.let { c ->
        Cipher.getInstance(c.jca).run {
            init(mode, SecretKeySpec(p.key, c.key), IvParameterSpec(iv))
            doFinal(data)
        }
    }

    private fun inform(p: PhaseOne, payload: Payload) {
        val id = messageId()
        val hash = mac(p.prf, p.skeyidA, int4(id), join(listOf(payload)))
        send(sealed(p, INFO, id, firstIv(p, id), listOf(Payload(HASH, hash), payload)).first, true)
    }

    private fun firstIv(p: PhaseOne, id: Int): ByteArray = digest(p, p.iv, int4(id)).copyOf(p.suite!!.cipher.block)

    private fun digest(p: PhaseOne, vararg parts: ByteArray): ByteArray = MessageDigest.getInstance(p.hash.replace("SHA", "SHA-")).run {
        parts.forEach { update(it) }
        digest()
    }

    /** Handles an IKE message. Damaged and unknown ones are dropped. */
    fun receive(b: ByteArray, at: Int, length: Int) {
        if (failure != null) return
        val h = IkeHeader.parse(b, at, length) ?: return
        val raw = b.copyOfRange(at, at + h.length)
        replies.firstOrNull { it.first.contentEquals(raw) }?.let { return send(it.second, true) }
        if (raw.contentEquals(lastIn)) {
            // It didn't get our answer.
            lastOut?.let { send(it.first, it.second) }
            return
        }
        val p = listOfNotNull(next, phase).firstOrNull { it.cookie.contentEquals(h.initiatorSpi) } ?: return
        if (p.step != 2 && !p.theirCookie.contentEquals(h.responderSpi)) return
        try {
            when (h.exchange) {
                MAIN -> if (p.step != 0) {
                    main(p, h, raw)
                    lastIn = raw
                }
                QUICK -> if (p.step == 0) {
                    quick(p, h, raw)
                    lastIn = raw
                }
                AGGRESSIVE -> if (p.step == 2 && p.aggressive) {
                    aggressive(p, h, raw)
                    lastIn = raw
                }
                TRANSACTION -> if (p.step == 0 && remote != null) {
                    transaction(p, h, raw)
                    lastIn = raw
                }
                INFO -> info(p, h, raw)
            }
        } catch (e: VpnConfigException) {
            fail(e)
        } catch (e: BadPacketException) {
            log("IPsec: dropped ${e.message}")
        } catch (e: IOException) {
            fail(e)
        } catch (e: Exception) {
            log("IPsec: a message could not be read (${e.javaClass.simpleName}: ${e.message})")
        }
    }

    // ---- Phase one: who we are ----

    /** Every combination of what we know, best first. The server picks one. */
    private fun offer(only: Int): ByteArray {
        val transforms = mutableListOf<ByteArray>()
        if (remote != null) {
            // Not all that is possible: the message has to fit into one packet.
            val way = if (remote.username.isEmpty()) 1 else XAUTH_PSK
            for (hash in listOf(4, 6, 5, 2)) for (group in if (only != 0) listOf(only) else if (hash == 2) listOf(14, 5, 2) else listOf(14, 5, 20)) {
                for ((cipher, bits) in listOf(7 to 256, 7 to 128, 5 to 0)) {
                    if (cipher == 5 && hash != 2) continue
                    transforms += Bytes().apply {
                        attribute(1, cipher)
                        if (bits > 0) attribute(14, bits)
                        attribute(2, hash).attribute(3, way).attribute(4, group).attribute(11, 1).int(0x000C0004).int(REMOTE_PHASE_ONE_SECONDS)
                    }.done()
                }
            }
            return proposal(ISAKMP, ByteArray(0), 1, transforms)
        }
        for ((cipher, bits) in listOf(7 to 256, 7 to 128, 5 to 0)) for (hash in listOf(4, 2)) for (group in listOf(14, 19, 5, 2)) {
            transforms += Bytes().apply {
                attribute(1, cipher)
                if (bits > 0) attribute(14, bits)
                attribute(2, hash).attribute(3, 1).attribute(4, group).attribute(11, 1).attribute(12, PHASE_ONE_SECONDS)
            }.done()
        }
        return proposal(ISAKMP, ByteArray(0), 1, transforms)
    }

    private fun Bytes.attribute(type: Int, value: Int) = short(0x8000 or type).short(value)

    /** The body of an SA payload with one proposal. */
    private fun proposal(protocol: Int, spi: ByteArray, id: Int, transforms: List<ByteArray>, ids: List<Int>? = null): ByteArray {
        val t = Bytes()
        transforms.forEachIndexed { i, a ->
            t.byte(if (i == transforms.lastIndex) 0 else 3).byte(0).short(8 + a.size).byte(i + 1).byte(ids?.get(i) ?: id).short(0).add(a)
        }
        val body = t.done()
        return Bytes().int(1).int(1).byte(0).byte(0).short(8 + spi.size + body.size).byte(1).byte(protocol).byte(spi.size).byte(transforms.size)
            .add(spi).add(body).done()
    }

    private class Transform(val number: Int, val id: Int, val attributes: Map<Int, Int>, val raw: ByteArray)
    private class Proposal(val number: Int, val protocol: Int, val spi: ByteArray, val transforms: List<Transform>)

    private fun proposals(sa: ByteArray): List<Proposal> {
        if (sa.size < 8) throw BadPacketException("a damaged IKE message")
        val list = mutableListOf<Proposal>()
        for (p in split(PROPOSAL, sa, 8)) {
            val b = p.body
            val spiSize = b.getByte(2)
            val from = 4 + spiSize
            list += Proposal(b.getByte(0), b.getByte(1), b.copyOfRange(4, from), split(TRANSFORM, b, from).map { t ->
                val attributes = HashMap<Int, Int>()
                var i = 4
                while (i + 4 <= t.body.size) {
                    val type = t.body.getShort(i)
                    val v = t.body.getShort(i + 2)
                    if (type and 0x8000 != 0) {
                        attributes[type and 0x7FFF] = v
                        i += 4
                    } else {
                        if (v == 4 && i + 8 <= t.body.size) attributes[type] = t.body.getInt(i + 4)
                        i += 4 + v
                    }
                }
                Transform(t.body.getByte(0), t.body.getByte(1), attributes, t.body)
            })
        }
        return list
    }

    /** Takes the server's choice of encryptions. */
    private fun choose(p: PhaseOne, h: IkeHeader, payloads: List<Payload>) {
        val sa = payloads.firstOrNull { it.type == SA } ?: throw BadPacketException("an IKE message without a choice")
        val a = proposals(sa.body).firstOrNull()?.transforms?.firstOrNull()?.attributes ?: throw BadPacketException("an IKE message without a choice")
        val integrity = when (a[2]) {
            4 -> Integrity.SHA256
            5 -> Integrity.SHA384
            6 -> Integrity.SHA512
            else -> Integrity.SHA1
        }
        p.suite = Suite(
            when (a[1]) {
                7 -> Encryption.AES_CBC
                5 -> Encryption.TRIPLE_DES
                else -> throw VpnConfigException("The server chose an IPsec encryption that Tunely doesn't have")
            },
            if (a[1] == 5) 24 else (a[14] ?: 128) / 8, integrity,
        )
        p.hash = integrity.name
        val group = a[4] ?: 2
        if (p.dh == null) p.dh = Dh.of(group) else if (group != p.group) throw BadPacketException("a key of another group")
        if (p.dh == null) throw VpnConfigException("The server chose an IPsec key exchange that Tunely doesn't have")
        if (payloads.none { it.type == VENDOR && it.body.contentEquals(NAT_T) }) {
            throw VpnConfigException("This server doesn't do IPsec over UDP (NAT traversal), and an app can't connect without it")
        }
        p.answersProbes = payloads.any { it.type == VENDOR && it.body.contentEquals(DPD) }
        val seconds = a[12]?.takeIf { it > 0 } ?: PHASE_ONE_SECONDS
        p.renewAt = now() + seconds * 850L
        p.theirCookie = h.responderSpi
    }

    /** What tells both sides whether there is a NAT. Our own address is made to look wrong, which makes the server put everything in UDP. */
    private fun addresses(p: PhaseOne): List<Payload> {
        val theirs = serverIp?.let { digest(p, p.cookie, p.theirCookie, it, byteArrayOf(1, 0xF4.toByte())) } ?: ByteArray(digest(p).size).also { RANDOM.nextBytes(it) }
        val ours = ByteArray(theirs.size).also { RANDOM.nextBytes(it) }
        return listOf(Payload(NAT_D, theirs), Payload(NAT_D, ours))
    }

    /** Makes the keys, once both sides have shown their halves. */
    private fun makeKeys(p: PhaseOne, payloads: List<Payload>) {
        p.theirPublic = payloads.firstOrNull { it.type == KE }?.body ?: throw BadPacketException("an IKE message without a key")
        val theirNonce = payloads.firstOrNull { it.type == NONCE }?.body ?: throw BadPacketException("an IKE message without a key")
        val dh = p.dh!!
        val shared = dh.secret(p.theirPublic)
        val suite = p.suite!!
        p.skeyid = mac(p.prf, psk, p.nonce, theirNonce)
        p.skeyidD = mac(p.prf, p.skeyid, shared, p.cookie, p.theirCookie, byteArrayOf(0))
        p.skeyidA = mac(p.prf, p.skeyid, p.skeyidD, shared, p.cookie, p.theirCookie, byteArrayOf(1))
        val e = mac(p.prf, p.skeyid, p.skeyidA, shared, p.cookie, p.theirCookie, byteArrayOf(2))
        p.key = if (e.size >= suite.keyBytes) e.copyOf(suite.keyBytes) else {
            var k = mac(p.prf, e, byteArrayOf(0))
            var all = k
            while (all.size < suite.keyBytes) {
                k = mac(p.prf, e, k)
                all += k
            }
            all.copyOf(suite.keyBytes)
        }
        p.iv = digest(p, dh.public, p.theirPublic).copyOf(suite.cipher.block)
    }

    private fun ourProof(p: PhaseOne, id: ByteArray) = mac(p.prf, p.skeyid, p.dh!!.public, p.theirPublic, p.cookie, p.theirCookie, p.offer, id)

    /** Whether the server has the pre-shared key too. */
    private fun checkProof(p: PhaseOne, payloads: List<Payload>) {
        val id = payloads.firstOrNull { it.type == ID } ?: throw BadPacketException("an answer without a name")
        val hash = payloads.firstOrNull { it.type == HASH } ?: throw BadPacketException("an answer without proof")
        val expected = mac(p.prf, p.skeyid, p.theirPublic, p.dh!!.public, p.theirCookie, p.cookie, p.offer, id.body)
        if (!MessageDigest.isEqual(expected, hash.body)) throw VpnConfigException("The server doesn't know the pre-shared key")
    }

    /** Aggressive mode in one go: the server's half and proof, and then ours. */
    private fun aggressive(p: PhaseOne, h: IkeHeader, raw: ByteArray) {
        if (h.flags and ENCRYPTED != 0) return
        val payloads = split(h.next, raw, IkeHeader.SIZE)
        choose(p, h, payloads)
        makeKeys(p, payloads)
        checkProof(p, payloads)
        val (m, iv) = sealed(p, AGGRESSIVE, 0, p.iv, listOf(Payload(HASH, ourProof(p, ourName()))) + addresses(p))
        p.iv = iv
        answered()
        reply(raw, m)
        signedIn(p)
    }

    /** Sends [m], and again whenever the server repeats [raw]. */
    private fun reply(raw: ByteArray, m: ByteArray) {
        replies.addLast(raw to m)
        if (replies.size > 8) replies.removeFirst()
        send(m, true)
    }

    private fun signedIn(p: PhaseOne) {
        p.step = 0
        answered()
        heardAt = now()
        if (phase != null) log("IPsec: signed in again")
        phase = p
        next = null
        if (ready) return
        log("IPsec: signed in, ${p.suite} and group ${p.dh!!.group}")
        if (remote == null) return beginQuickMode(p)
        val group = p.dh!!.group
        pfsGroups = (listOf(group, 0) + GROUP_GUESSES).distinct()
        // Now the server asks for the username.
        if (remote.username.isEmpty()) askAddress(p) else waitingSince = now()
    }

    // ---- The username and password, and the address (XAuth and mode config) ----

    private fun askAddress(p: PhaseOne) {
        waitingSince = 0
        val id = messageId()
        addressTalk = id
        val wanted = Bytes().apply { for (a in listOf(IP4_ADDRESS, IP4_MASK, IP4_DNS, SPLIT_INCLUDE)) short(a).short(0) }.done()
        ask(transactionMessage(p, id, firstIv(p, id), CONFIG_REQUEST, 1, wanted), true)
    }

    private fun transactionMessage(p: PhaseOne, id: Int, iv: ByteArray, type: Int, number: Int, attributes: ByteArray): ByteArray {
        val body = Payload(CONFIG, Bytes().byte(type).byte(0).short(number).add(attributes).done())
        val (m, last) = sealed(p, TRANSACTION, id, iv, listOf(Payload(HASH, mac(p.prf, p.skeyidA, int4(id), join(listOf(body)))), body))
        talks[id] = last
        return m
    }

    private fun transaction(p: PhaseOne, h: IkeHeader, raw: ByteArray) {
        val id = h.messageId
        val (payloads, iv) = unseal(p, h, raw, talks[id] ?: firstIv(p, id))
        val hash = payloads.firstOrNull()?.takeIf { it.type == HASH }?.body ?: throw BadPacketException("an IKE message without proof")
        val rest = payloads.drop(1)
        if (!MessageDigest.isEqual(mac(p.prf, p.skeyidA, int4(id), join(rest)), hash)) throw BadPacketException("a forged IKE message")
        heardAt = now()
        talks[id] = iv
        val body = rest.firstOrNull { it.type == CONFIG }?.body ?: throw BadPacketException("an IKE message without a question")
        val number = body.getShort(2)
        val attributes = mutableListOf<Pair<Int, ByteArray>>()
        var i = 4
        while (i + 4 <= body.size) {
            val type = body.getShort(i)
            if (type and 0x8000 != 0) attributes += type and 0x7FFF to body.copyOfRange(i + 2, i + 4)
            else {
                val n = body.getShort(i + 2)
                if (i + 4 + n > body.size) break
                attributes += type to body.copyOfRange(i + 4, i + 4 + n)
                i += n
            }
            i += 4
        }
        when (body.getByte(0)) {
            CONFIG_REQUEST -> {
                if (attributes.none { it.first in XAUTH_ATTRIBUTES }) return
                val answer = credentials(attributes)
                reply(raw, transactionMessage(p, id, iv, CONFIG_REPLY, number, answer))
                waitingSince = now()
            }
            CONFIG_SET -> {
                val status = attributes.firstOrNull { it.first == XAUTH_STATUS }?.second
                val accepted = Bytes().apply { attributes.forEach { (type, _) -> if (type == XAUTH_STATUS) attribute(type, status!!.last().toInt()) else short(type).short(0) } }.done()
                reply(raw, transactionMessage(p, id, iv, CONFIG_ACK, number, accepted))
                if (status != null && status.all { it.toInt() == 0 }) throw VpnConfigException("Login failed: check the username and password")
                if (status != null) log("IPsec: the server accepted the username and password")
                if (address != null) return
                if (attributes.any { it.first == IP4_ADDRESS && it.second.size == 4 }) take(p, attributes)
                else if (status != null && addressTalk == 0) askAddress(p)
            }
            CONFIG_REPLY -> if (id == addressTalk && address == null) {
                answered()
                take(p, attributes)
            }
        }
    }

    private fun take(p: PhaseOne, attributes: List<Pair<Int, ByteArray>>) {
        fun all(type: Int) = attributes.filter { it.first == type && it.second.size >= 4 }.map { it.second }
        fun text(ip: ByteArray) = InetAddress.getByAddress(ip.copyOf(4)).hostAddress!!
        val ip = all(IP4_ADDRESS).firstOrNull() ?: throw IOException("The server gave this device no address")
        waitingSince = 0
        // Each has 14 bytes: the network, its mask, and what no one uses.
        val only = all(SPLIT_INCLUDE).flatMap { b -> (0..b.size - 8 step 14).map { network(b.copyOfRange(it, it + 8)) } }
        address = TunnelAddress(text(ip), all(IP4_DNS).map(::text).filter { it != "0.0.0.0" }.distinct(), REMOTE_MTU, only)
        tellNetworks(only, log)
        beginQuickMode(p)
    }

    /** Answers each thing that the server asks for: the username, the password, and after that a code. */
    private fun credentials(asked: List<Pair<Int, ByteArray>>): ByteArray {
        val r = remote!!
        val hint = asked.firstOrNull { it.first == XAUTH_MESSAGE }?.second?.decodeToString().orEmpty().filter { it >= ' ' }.take(200)
        fun question(title: String): ByteArray {
            val asker = r.ask ?: throw VpnConfigException("The server asks for \"$title\" when signing in, so it can only be connected, not tested")
            log("The server asks for \"$title\"")
            return (asker(title, hint) ?: throw VpnConfigException("The sign-in was cancelled")).toByteArray()
        }
        val b = Bytes()
        for ((type, value) in asked) {
            val answer = when (type) {
                XAUTH_TYPE -> {
                    if (value.any { it.toInt() != 0 }) throw VpnConfigException("The server wants a way to sign in that Tunely doesn't have")
                    b.attribute(type, 0)
                    continue
                }
                XAUTH_NAME -> r.username.toByteArray()
                XAUTH_PASSWORD -> if (passwordSent) question("One-time code") else if (r.password.isEmpty()) question("Password") else r.password.toByteArray()
                XAUTH_PASSCODE, XAUTH_NEXT_PIN, XAUTH_ANSWER -> question("One-time code")
                XAUTH_DOMAIN -> ByteArray(0)
                else -> continue
            }
            if (type == XAUTH_PASSWORD) passwordSent = true
            b.short(type).short(answer.size).add(answer)
        }
        return b.done()
    }

    private fun main(p: PhaseOne, h: IkeHeader, raw: ByteArray) {
        val encrypted = h.flags and ENCRYPTED != 0
        if (encrypted != (p.step == 6)) return
        when (p.step) {
            2 -> {
                val payloads = split(h.next, raw, IkeHeader.SIZE)
                choose(p, h, payloads)
                p.step = 4
                ask(message(p, MAIN, 0, listOf(Payload(KE, p.dh!!.public), Payload(NONCE, p.nonce)) + addresses(p)), phase != null)
            }
            4 -> {
                makeKeys(p, split(h.next, raw, IkeHeader.SIZE))
                val id = ourName()
                val (m, iv) = sealed(p, MAIN, 0, p.iv, listOf(Payload(ID, id), Payload(HASH, ourProof(p, id))))
                p.iv = iv
                p.step = 6
                ask(m, true)
            }
            6 -> {
                val (payloads, iv) = unseal(p, h, raw, p.iv)
                checkProof(p, payloads)
                p.iv = iv
                signedIn(p)
            }
        }
    }

    private fun unseal(p: PhaseOne, h: IkeHeader, raw: ByteArray, iv: ByteArray): Pair<List<Payload>, ByteArray> {
        val data = raw.copyOfRange(IkeHeader.SIZE, raw.size)
        val block = p.suite!!.cipher.block
        if (h.flags and ENCRYPTED == 0 || data.isEmpty() || data.size % block != 0) throw BadPacketException("an IKE message that isn't encrypted")
        return split(h.next, crypt(p, Cipher.DECRYPT_MODE, iv, data)) to data.copyOfRange(data.size - block, data.size)
    }

    // ---- Phase two: keys for ESP ----

    private fun attributes(suite: Suite, group: Int): ByteArray = Bytes().apply {
        attribute(1, 1).attribute(2, PHASE_TWO_SECONDS)
        if (group != 0) attribute(3, group)
        attribute(4, if (remote == null) UDP_TRANSPORT else UDP_TUNNEL)
        attribute(5, when (suite.integrity) {
            Integrity.SHA256 -> 5
            Integrity.SHA1 -> 2
            Integrity.SHA384 -> 6
            Integrity.SHA512 -> 7
            Integrity.MD5 -> 1
        })
        if (suite.cipher == Encryption.AES_CBC) attribute(6, suite.keyBytes * 8)
    }.done()

    private fun beginQuickMode(p: PhaseOne) {
        val id = messageId()
        val q = QuickMode(id, firstIv(p, id), ours = true)
        quick[id] = q
        val suites = if (remote == null) ESP_SUITES else REMOTE_ESP_SUITES
        val group = if (remote == null) 0 else pfsGroups[pfsTry]
        val dh = Dh.of(group)
        q.dh = dh
        val sa = proposal(ESP, int4(q.spi), 0, suites.map { attributes(it, group) }, suites.map { if (it.cipher == Encryption.AES_CBC) 12 else 3 })
        val ids = if (remote == null) listOf(udp(ownIp), udp(serverIp ?: ByteArray(4)))
        // Our address there, and everywhere.
        else listOf(byteArrayOf(1, 0, 0, 0) + InetAddress.getByName(address!!.ip).address, byteArrayOf(4) + ByteArray(11))
        val rest = listOf(Payload(SA, sa), Payload(NONCE, q.nonce)) + listOfNotNull(dh?.let { Payload(KE, it.public) }) + ids.map { Payload(ID, it) }
        val hash = mac(p.prf, p.skeyidA, int4(id), join(rest))
        val (m, iv) = sealed(p, QUICK, id, q.iv, listOf(Payload(HASH, hash)) + rest)
        q.iv = iv
        ask(m, true)
    }

    /** A server wants a key exchange of its own for the tunnel's keys, in its group, or it wants none, and says neither. */
    private fun nextPfs(): Boolean {
        if (pfsTry >= pfsGroups.lastIndex) return false
        pfsTry++
        beginQuickMode(phase ?: return false)
        return true
    }

    /** "UDP port 1701 at this address". */
    private fun udp(ip: ByteArray): ByteArray = Bytes().byte(1).byte(17).short(L2TP_PORT).add(ip).done()

    private fun quick(p: PhaseOne, h: IkeHeader, raw: ByteArray) {
        val q = quick[h.messageId] ?: QuickMode(h.messageId, firstIv(p, h.messageId), ours = false)
        if (q.done) return
        val (payloads, iv) = unseal(p, h, raw, q.iv)
        val hash = payloads.firstOrNull()?.takeIf { it.type == HASH }?.body ?: throw BadPacketException("an IKE message without proof")
        val rest = join(payloads.drop(1))
        val expected = when {
            q.ours -> mac(p.prf, p.skeyidA, int4(q.id), q.nonce, rest)
            q.theirSpi == 0 -> mac(p.prf, p.skeyidA, int4(q.id), rest)
            else -> mac(p.prf, p.skeyidA, byteArrayOf(0), int4(q.id), q.theirNonce, q.nonce)
        }
        if (!MessageDigest.isEqual(expected, hash)) throw BadPacketException("a forged IKE message")
        q.iv = iv
        if (!q.ours && q.theirSpi != 0) {
            // The server has our half: its question is settled.
            q.done = true
            return use(p, q)
        }
        val sa = payloads.firstOrNull { it.type == SA } ?: throw BadPacketException("an IKE message without a choice")
        q.theirNonce = payloads.firstOrNull { it.type == NONCE }?.body ?: throw BadPacketException("an IKE message without a nonce")
        val offered = proposals(sa.body).filter { it.protocol == ESP && it.spi.size == 4 }
        val (choice, transform) = offered.firstNotNullOfOrNull { o -> o.transforms.firstOrNull { suite(it) != null && it.attributes[4] in if (remote == null) TRANSPORT else TUNNEL }?.let { o to it } }
            ?: throw BadPacketException("a request for keys that Tunely doesn't have")
        q.suite = suite(transform)
        q.theirSpi = choice.spi.getInt(0)
        if (q.ours) {
            q.dh?.let { dh -> q.shared = dh.secret(payloads.firstOrNull { it.type == KE }?.body ?: throw BadPacketException("an IKE message without a key")) }
            val (m, last) = sealed(p, QUICK, q.id, q.iv, listOf(Payload(HASH, mac(p.prf, p.skeyidA, byteArrayOf(0), int4(q.id), q.nonce, q.theirNonce))))
            q.iv = last
            q.done = true
            answered()
            out(m, true)
            return use(p, q)
        }
        // The server renews the keys. It gets its own words back, with our half.
        quick[q.id] = q
        val body = Bytes().int(1).int(1).byte(0).byte(0).short(12 + 4 + transform.raw.size).byte(choice.number).byte(ESP).byte(4).byte(1)
            .int(q.spi).byte(0).byte(0).short(4 + transform.raw.size).add(transform.raw).done()
        val answer = mutableListOf(Payload(SA, body), Payload(NONCE, q.nonce))
        payloads.firstOrNull { it.type == KE }?.let {
            val dh = Dh.of(transform.attributes[3] ?: 0) ?: throw BadPacketException("a request for keys that Tunely doesn't have")
            q.shared = dh.secret(it.body)
            answer += Payload(KE, dh.public)
        }
        answer += payloads.filter { it.type == ID }
        val (m, last) = sealed(p, QUICK, q.id, q.iv, listOf(Payload(HASH, mac(p.prf, p.skeyidA, int4(q.id), q.theirNonce, join(answer)))) + answer)
        q.iv = last
        out(m, true)
    }

    private fun suite(t: Transform): Suite? {
        val integrity = when (t.attributes[5]) {
            1 -> Integrity.MD5
            2 -> Integrity.SHA1
            5 -> Integrity.SHA256
            6 -> Integrity.SHA384
            7 -> Integrity.SHA512
            else -> return null
        }
        return when (t.id) {
            3 -> Suite(Encryption.TRIPLE_DES, 24, integrity)
            12 -> Suite(Encryption.AES_CBC, (t.attributes[6] ?: 128) / 8, integrity)
            else -> null
        }
    }

    private fun use(p: PhaseOne, q: QuickMode) {
        fun esp(spi: Int): Esp {
            val suite = q.suite!!
            val size = suite.cipherSecret + suite.integritySecret
            val seed = concat(q.shared, byteArrayOf(ESP.toByte()), int4(spi), if (q.ours) q.nonce else q.theirNonce, if (q.ours) q.theirNonce else q.nonce)
            var k = mac(p.prf, p.skeyidD, seed)
            var all = k
            while (all.size < size) {
                k = mac(p.prf, p.skeyidD, k, seed)
                all += k
            }
            return Esp(spi, suite, all)
        }
        log(if (ready) "IPsec: new keys" else "IPsec: tunnel ready, ${q.suite}")
        ready = true
        onKeys(esp(q.spi), esp(q.theirSpi))
    }

    // ---- Everything else the server says ----

    private fun info(p: PhaseOne, h: IkeHeader, raw: ByteArray) {
        if (h.flags and ENCRYPTED == 0) {
            // Anyone could have sent this, so it is only believed while there is nothing to lose.
            if (p.step == 0 || phase != null) return
            val n = split(h.next, raw, IkeHeader.SIZE).firstOrNull { it.type == NOTIFY }?.body?.takeIf { it.size >= 8 } ?: return
            when (val code = n.getShort(6)) {
                14 -> if (next?.aggressive != true || !nextGroup()) throw VpnConfigException("The server accepts none of the IPsec encryptions that Tunely offers")
                in 1..30 -> if (p.step == 6) fail(IOException(WRONG_KEY)) else log("IPsec: the server answered with error $code")
            }
            return
        }
        if (p.skeyidA.isEmpty()) return
        val (payloads, _) = unseal(p, h, raw, firstIv(p, h.messageId))
        val hash = payloads.firstOrNull()?.takeIf { it.type == HASH }?.body ?: throw BadPacketException("an IKE message without proof")
        val rest = payloads.drop(1)
        if (!MessageDigest.isEqual(mac(p.prf, p.skeyidA, int4(h.messageId), join(rest)), hash)) throw BadPacketException("a forged IKE message")
        heardAt = now()
        for (x in rest) when (x.type) {
            NOTIFY -> {
                if (x.body.size < 8) continue
                val from = 8 + x.body.getByte(5)
                when (val code = x.body.getShort(6)) {
                    ARE_YOU_THERE -> inform(p, Payload(NOTIFY, Bytes().int(1).byte(ISAKMP).byte(16).short(HERE_I_AM).add(p.cookie).add(p.theirCookie).add(x.body.copyOfRange(from, x.body.size)).done()))
                    14, 18 -> if (!ready && address != null) {
                        if (!nextPfs()) fail(VpnConfigException(NO_TUNNEL))
                    } else if (!ready) fail(VpnConfigException("The server accepts the pre-shared key, but not the tunnel (error $code)"))
                    in 1..30 -> log("IPsec: the server answered with error $code")
                }
            }
            DELETE -> {
                if (x.body.size < 8) continue
                val size = x.body.getByte(5)
                if (x.body.getByte(4) == ESP && size == 4) {
                    for (i in 0 until x.body.getShort(6)) if (12 + i * 4 <= x.body.size) onDelete(x.body.getInt(8 + i * 4))
                } else if (remote != null) {
                    if (p === phase) fail(if (ready) IOException("The server ended the connection") else VpnConfigException("The server ended the sign-in. " + if (address == null) "Check the username and password" else NO_TUNNEL))
                } else if (p === phase && next == null) {
                    if (!ready) fail(IOException("The server ended the IPsec sign-in")) else beginPhaseOne()
                }
            }
        }
    }

    private fun fail(e: Exception) {
        if (failure == null) failure = e
        pending = null
    }

    private fun nonce() = ByteArray(32).also { RANDOM.nextBytes(it) }
    private fun messageId(): Int {
        while (true) RANDOM.nextInt().let { if (it != 0 && it !in quick) return it }
    }

    private companion object {
        val RANDOM = SecureRandom()
        const val MAX_TRIES = 6
        const val WRONG_KEY = "The server didn't accept the pre-shared key, so the key is probably wrong"
        const val L2TP_PORT = 1701
        /** The most that fits, with ESP's own bytes and a mobile network's, in one packet. */
        const val REMOTE_MTU = 1360
        const val NO_TUNNEL = "The server accepts the sign-in, but none of the tunnels that Tunely offers"
        const val SERVERS_TURN_MS = 30_000L
        /** How often to ask before trying another guess. */
        const val GUESS_TRIES = 2
        /** The groups for a key exchange that FortiGate has by default, now and in the past, first. */
        val GROUP_GUESSES = listOf(14, 5, 20, 2, 21, 19)
        const val VERSION = 0x10
        const val ENCRYPTED = 1
        const val PHASE_ONE_SECONDS = 28_800
        const val REMOTE_PHASE_ONE_SECONDS = 86_400
        const val PHASE_TWO_SECONDS = 3_600

        const val MAIN = 2
        const val AGGRESSIVE = 4
        const val INFO = 5
        const val TRANSACTION = 6
        const val QUICK = 32

        const val SA = 1
        const val PROPOSAL = 2
        const val TRANSFORM = 3
        const val KE = 4
        const val ID = 5
        const val HASH = 8
        const val NONCE = 10
        const val NOTIFY = 11
        const val DELETE = 12
        const val VENDOR = 13
        const val CONFIG = 14
        const val NAT_D = 20

        const val CONFIG_REQUEST = 1
        const val CONFIG_REPLY = 2
        const val CONFIG_SET = 3
        const val CONFIG_ACK = 4
        const val IP4_ADDRESS = 1
        const val IP4_MASK = 2
        const val IP4_DNS = 3
        const val SPLIT_INCLUDE = 28676

        /** "The initiator signs in with XAuth after the pre-shared key." */
        const val XAUTH_PSK = 65001
        const val XAUTH_TYPE = 16520
        const val XAUTH_NAME = 16521
        const val XAUTH_PASSWORD = 16522
        const val XAUTH_PASSCODE = 16523
        const val XAUTH_MESSAGE = 16524
        const val XAUTH_DOMAIN = 16526
        const val XAUTH_STATUS = 16527
        const val XAUTH_NEXT_PIN = 16528
        const val XAUTH_ANSWER = 16529
        val XAUTH_ATTRIBUTES = XAUTH_TYPE..XAUTH_ANSWER

        const val ISAKMP = 1
        const val ESP = 3

        const val ARE_YOU_THERE = 36136
        const val HERE_I_AM = 36137

        /** Transport mode inside UDP, by the standard's number, its drafts', and plainly. */
        const val UDP_TRANSPORT = 4
        val TRANSPORT = listOf(UDP_TRANSPORT, 61444, 2)

        const val UDP_TUNNEL = 3
        val TUNNEL = listOf(UDP_TUNNEL, 61443, 1)

        val REMOTE_ESP_SUITES = listOf(Integrity.SHA256, Integrity.SHA1, Integrity.SHA512, Integrity.SHA384)
            .flatMap { listOf(Suite(Encryption.AES_CBC, 32, it), Suite(Encryption.AES_CBC, 16, it)) } + Suite(Encryption.TRIPLE_DES, 24, Integrity.SHA1)

        val ESP_SUITES = listOf(
            Suite(Encryption.AES_CBC, 32, Integrity.SHA256), Suite(Encryption.AES_CBC, 32, Integrity.SHA1),
            Suite(Encryption.AES_CBC, 16, Integrity.SHA256), Suite(Encryption.AES_CBC, 16, Integrity.SHA1),
            Suite(Encryption.TRIPLE_DES, 24, Integrity.SHA1), Suite(Encryption.TRIPLE_DES, 24, Integrity.MD5),
        )

        private fun bytes(hex: String) = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        /** "I know RFC 3947", "I answer whether I am still there", and "I can sign in with a username". */
        val NAT_T = bytes("4a131c81070358455c5728f20e95452f")
        val DPD = bytes("afcad71368a1f1c96b8696fc77570100")
        val XAUTH = bytes("09002689dfd6b712")
    }
}
