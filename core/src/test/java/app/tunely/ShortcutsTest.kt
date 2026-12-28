package app.tunely

import app.tunely.data.AppRoutes
import app.tunely.data.Forward
import app.tunely.data.ForwardType
import app.tunely.data.OwnRule
import app.tunely.data.PortTunnel
import app.tunely.data.Profile
import app.tunely.data.Shortcuts
import app.tunely.data.SiteRules
import app.tunely.data.Vault
import app.tunely.data.flipped
import app.tunely.data.shortcutOn
import app.tunely.data.wayOfRule
import app.tunely.geo.OwnRules
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortcutsTest {
    @Test
    fun oldFilesGetTheUsualButtons() {
        assertEquals(Shortcuts.DEFAULT, Json.decodeFromString(Vault.serializer(), "{}").shortcuts)
        assertEquals(Shortcuts.MAX, Shortcuts.DEFAULT.size)
    }

    @Test
    fun aRuleComesBackToWhereItsSitesWent() {
        val key = Shortcuts.rule("s-youtube")
        val v = Vault(profiles = listOf(Profile(id = "a"))).withRule("s-youtube", "a")
        val off = v.flipped(key)
        assertEquals(false, off.shortcutOn(key))
        assertEquals("a", off.flipped(key).rules["s-youtube"])
        // Also when it was removed on its own page.
        assertEquals("a", v.withRule("s-youtube", null).flipped(key).rules["s-youtube"])
        // Not around the VPN once its connection is gone.
        assertEquals(SiteRules.VPN, off.copy(profiles = emptyList()).wayOfRule("s-youtube"))
        val iran = Shortcuts.rule(SiteRules.IRAN)
        assertEquals(true, Vault().shortcutOn(iran))
        assertEquals(AppRoutes.DIRECT, Vault().flipped(iran).flipped(iran).rules[SiteRules.IRAN])
    }

    @Test
    fun onlyTheTunnelsThatWereOnComeBack() {
        fun tunnel(id: String, type: ForwardType, on: Boolean) = PortTunnel(id, "s", Forward(id, type), on = on)
        val v = Vault(
            profiles = listOf(Profile(id = "s")),
            tunnels = listOf(tunnel("a", ForwardType.REMOTE, true), tunnel("b", ForwardType.REMOTE_SOCKS, false), tunnel("here", ForwardType.LOCAL, true)),
        )
        fun Vault.on() = tunnels.filter { it.on }.map { it.id }
        val off = v.flipped(Shortcuts.TUNNELS)
        // A port of this device is not one of them.
        assertEquals(listOf("here"), off.on())
        assertEquals(listOf("a", "here"), off.flipped(Shortcuts.TUNNELS).on())
        // None was on before: all of them.
        assertEquals(listOf("a", "b", "here"), off.copy(lastTunnels = emptySet()).flipped(Shortcuts.TUNNELS).on())
    }

    @Test
    fun aListOfTheUsersIsTurnedOffAndGoneOnceDeleted() {
        val v = Vault(ownRules = listOf(OwnRule("x", "Office", listOf("company.com"))))
        val key = Shortcuts.own("x")
        assertTrue(key in Shortcuts.all(v))
        assertEquals(false, v.flipped(key).ownRules.single().on)
        assertNull(Vault().shortcutOn(key))
        assertEquals(Vault(), Vault().flipped(key))
    }

    @Test
    fun aRulePulsesWhenItDecides() {
        val rules = OwnRules(listOf(OwnRule("pulse", "", listOf("company.com", "10.0.0.0/8"))))
        fun count() = Pulse.of(Shortcuts.own("pulse"))
        assertEquals(0, count())
        rules.ofName("mail.company.com")
        rules.ofName("example.com")
        rules.ofAddress(byteArrayOf(10, 1, 2, 3))
        assertEquals(2, count())
    }
}
