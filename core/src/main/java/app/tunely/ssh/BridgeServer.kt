package app.tunely.ssh

import app.tunely.data.Bridge
import app.tunely.data.Forward
import app.tunely.data.ForwardType
import app.tunely.data.Net
import app.tunely.data.Profile
import app.tunely.data.Store
import app.tunely.data.newId
import app.tunely.service.TunnelRunner
import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.Session
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.SecureRandom

/**
 * What a [Bridge] has on its SSH server: two lines in ~/.ssh/authorized_keys and a small script. Nothing is installed.
 * The keys open no shell. The one of the phone that gives may listen on the bridge's port and nowhere else, and the
 * one of the phone that uses it may connect to that port and to nothing else.
 */
object BridgeServer {
    private val random = SecureRandom()

    /**
     * Makes a bridge on [server], or a new one in the place of [old], whose link then stops working. Tries it out before
     * the old one goes. Blocks; throws an [IOException] with what to tell the user.
     */
    fun make(server: Profile, name: String, exit: String, old: Bridge? = null): Bridge {
        val give = KeyTools.generate("tunely", small = true)
        val use = KeyTools.generate("tunely", small = true)
        return withServer(server) { s ->
            val version = s.serverVersion.orEmpty()
            val b = (old ?: Bridge()).copy(
                name = name, server = server.id, exit = exit, host = server.host, sshPort = server.port, username = server.username,
                port = 20_000 + random.nextInt(40_000), secret = newId() + newId(), giveKey = give.privateKey, useKey = use.privateKey, mark = newId(),
                strict = knowsListen(version), code = app.tunely.data.SealedLink.newCode(),
            )
            run(s, script(b, give.publicLine, use.publicLine, knowsRestrict(version)))
            try {
                tryOut(b)
            } catch (e: Exception) {
                runCatching { run(s, removal(b.mark)) }
                throw e
            }
            // The new one works. Should this fail, the old link would go on working without anybody knowing.
            if (old != null) try {
                run(s, removal(old.mark))
            } catch (e: Exception) {
                runCatching { run(s, removal(b.mark)) }
                throw e
            }
            b
        }
    }

    /** Takes the keys of [b] off the server and ends the other phone's connection. Blocks. */
    fun remove(server: Profile, b: Bridge) = withServer(server) { run(it, removal(b.mark)) }

    /** As the phone that gives, right after the login: ends its last one, which the server may still take for alive, with the port in its hands. */
    internal fun takeOver(s: Session) {
        try {
            // Whatever is asked for, the key runs only the bridge's script.
            exec(s, "true", ByteArray(0), 8_000)
        } catch (_: Exception) {
            // Without it the port is free once the server notices by itself.
        }
    }

    private fun <T> withServer(server: Profile, block: (Session) -> T): T {
        val chain = Store.chainFor(server) ?: throw IOException("A jump host of this server was deleted")
        val session = TunnelSession(server, chain, Net.below(server))
        try {
            session.connect()
            return block(session.target ?: throw IOException("The connection to the server was lost"))
        } catch (e: Exception) {
            throw IOException(TunnelRunner.friendly(e), e)
        } finally {
            session.close()
        }
    }

    /** Both sides of it from here, as the two phones will do it. */
    private fun tryOut(b: Bridge) {
        val f = Forward(type = ForwardType.REMOTE_SOCKS, bindHost = "127.0.0.1", bindPort = b.port)
        val give = TunnelSession(b.give.copy(forwards = listOf(f)), listOf(b.give), Net.below(b.give))
        val use = TunnelSession(b.use, listOf(b.use), Net.below(b.use))
        try {
            signIn(give)
            if (give.startForwards().values.any { !it.ok }) throw IOException("The server doesn't allow reverse tunnels. Its sshd_config needs AllowTcpForwarding yes")
            try {
                signIn(use)
            } catch (e: BridgeOffline) {
                throw IOException("The server doesn't let one phone through to the other. Its sshd_config needs AllowTcpForwarding yes", e)
            }
        } finally {
            use.close()
            give.close()
        }
    }

    private fun signIn(s: TunnelSession) = try {
        s.connect()
    } catch (e: Exception) {
        if ("Auth fail" in e.message.orEmpty()) throw IOException("The server doesn't accept the bridge's keys. It may not allow logins with a key", e)
        throw e
    }

    private fun run(s: Session, script: String) {
        val out = exec(s, "/bin/sh -s", script.encodeToByteArray(), 20_000)
        if (DONE !in out) throw IOException("The server didn't let Tunely set this up: " + out.trim().lines().last().take(160).ifEmpty { "this login can't run commands" })
    }

    private fun exec(s: Session, command: String, input: ByteArray, timeoutMs: Int): String {
        val ch = s.openChannel("exec") as ChannelExec
        val out = ByteArrayOutputStream()
        try {
            ch.setCommand(command)
            ch.setInputStream(ByteArrayInputStream(input))
            ch.setOutputStream(out)
            ch.setErrStream(out, true)
            ch.connect(timeoutMs)
            val end = System.currentTimeMillis() + timeoutMs
            while (!ch.isClosed) {
                if (System.currentTimeMillis() > end) throw IOException("The server took too long")
                Thread.sleep(20)
            }
            return out.toString("UTF-8")
        } finally {
            ch.disconnect()
        }
    }

    private const val DONE = "tunely-done"

    private fun opensshAtLeast(version: String, major: Int, minor: Int): Boolean {
        val m = Regex("""OpenSSH_(\d+)\.(\d+)""").find(version) ?: return false
        val (a, b) = m.destructured
        return a.toInt() > major || a.toInt() == major && b.toInt() >= minor
    }

    private fun knowsRestrict(version: String) = opensshAtLeast(version, 7, 2)
    private fun knowsListen(version: String) = opensshAtLeast(version, 7, 8)

    /** The two lines of [b]. A server ignores a whole line with a word in it that it doesn't know. */
    internal fun keyLines(b: Bridge, give: String, use: String, restrict: Boolean): List<String> {
        val base = if (restrict) "restrict,port-forwarding" else "no-pty,no-agent-forwarding,no-X11-forwarding,no-user-rc"
        fun line(listen: String, open: String, command: String, key: String) =
            base + (if (b.strict) ",permitlisten=\"127.0.0.1:$listen\"" else "") + ",permitopen=\"127.0.0.1:$open\",command=\"$command\" " +
                key.trim().split(' ').take(2).joinToString(" ") + " tunely-bridge-${b.mark}"
        // Port 1 stands for none.
        return listOf(
            line("${b.port}", "1", "exec /bin/sh .ssh/tunely-${b.mark}.sh", give),
            line("1", "${b.port}", "exit", use),
        )
    }

    /** Ends the connection that is noted in the file, if it is still the same one. */
    private fun ending(mark: String) = """
        |f=.ssh/tunely-$mark.pid
        |born() { sed 's/.*) //' "/proc/${'$'}1/stat" 2>/dev/null | cut -d' ' -f20; }
        |if [ -r "${'$'}f" ]; then
        |  read -r p s < "${'$'}f" || :
        |  if [ -n "${'$'}p" ] && [ -n "${'$'}s" ] && [ "${'$'}p" != "${'$'}PPID" ] && [ "${'$'}(born "${'$'}p")" = "${'$'}s" ]; then kill "${'$'}p" 2>/dev/null || :; fi
        |fi
        |""".trimMargin()

    /** Changes authorized_keys by way of a copy, so that a full disk or a lost connection can't leave half of it. */
    private fun rewrite(mark: String, add: List<String>) = """
        |f=.ssh/authorized_keys
        |if [ -L "${'$'}f" ]; then f=${'$'}(readlink -f "${'$'}f"); fi
        |[ -e "${'$'}f" ] || : > "${'$'}f"
        |n="${'$'}f.tunely"
        |cp -p "${'$'}f" "${'$'}n"
        |grep -v ' tunely-bridge-$mark${'$'}' "${'$'}f" > "${'$'}n" || [ ${'$'}? -eq 1 ]
        |""".trimMargin() + (if (add.isEmpty()) "" else "cat >> \"\$n\" <<'TUNELY'\n${add.joinToString("\n")}\nTUNELY\n") + "mv \"\$n\" \"\$f\"\n"

    internal fun script(b: Bridge, give: String, use: String, restrict: Boolean): String =
        "set -e\ncd\numask 077\nmkdir -p .ssh\n" +
            "cat > .ssh/tunely-${b.mark}.sh <<'TUNELY'\n" +
            "# A bridge of Tunely. Each login of the phone that gives internet ends its last one, which would keep the port.\n" +
            ending(b.mark) + "echo \"\$PPID \$(born \"\$PPID\")\" > \"\$f\"\nTUNELY\n" +
            rewrite(b.mark, keyLines(b, give, use, restrict)) + "echo $DONE\n"

    internal fun removal(mark: String): String =
        "set -e\ncd\numask 077\n" + rewrite(mark, emptyList()) + ending(mark) + "rm -f .ssh/tunely-$mark.sh .ssh/tunely-$mark.pid\necho $DONE\n"
}
