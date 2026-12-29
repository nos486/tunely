package app.tunely

import app.tunely.data.NetNow
import app.tunely.data.NetPin
import app.tunely.data.NetRule
import app.tunely.data.Vault
import app.tunely.data.netStep
import app.tunely.data.ruleOn
import app.tunely.data.switchesByNet
import app.tunely.data.withNetRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class NetSwitchTest {
    private val home = NetRule(net = NetPin.WIFI, wifi = "Home", use = "a")
    private val wifi = NetRule(net = NetPin.WIFI, use = "b")
    private val mobile = NetRule(net = NetPin.MOBILE, use = "c")
    private val v = Vault(netRules = listOf(wifi, home, mobile))

    private fun Vault.arrive(now: NetNow): Pair<Vault, String?> = netStep(now)?.let { copy(netMark = it.mark) to it.rule?.use } ?: (this to null)

    @Test fun aNameComesBeforeAnyWifi() {
        assertEquals(home, v.ruleOn(NetNow(NetPin.WIFI, "Home")))
        assertEquals(wifi, v.ruleOn(NetNow(NetPin.WIFI, "Cafe")))
        // Without its name, it could be any.
        assertEquals(wifi, v.ruleOn(NetNow(NetPin.WIFI)))
        assertEquals(mobile, v.ruleOn(NetNow(NetPin.MOBILE)))
        assertNull(v.ruleOn(NetNow(NetPin.LAN)))
        assertNull(v.copy(netRules = listOf(home)).ruleOn(NetNow(NetPin.WIFI)))
    }

    @Test fun aRuleCountsOnceForEachArrival() {
        val (atHome, first) = v.arrive(NetNow(NetPin.WIFI, "Home"))
        assertEquals("a", first)
        assertNull(atHome.netStep(NetNow(NetPin.WIFI, "Home")))
        val (outside, second) = atHome.arrive(NetNow(NetPin.MOBILE))
        assertEquals("c", second)
        assertEquals("a", outside.arrive(NetNow(NetPin.WIFI, "Home")).second)
    }

    @Test fun comingBackFromANetworkWithoutARuleCounts() {
        val only = v.copy(netRules = listOf(home))
        val (left, none) = only.arrive(NetNow(NetPin.WIFI, "Home")).first.arrive(NetNow(NetPin.MOBILE))
        assertNull(none)
        assertEquals("a", left.arrive(NetNow(NetPin.WIFI, "Home")).second)
    }

    @Test fun anotherChoiceForThisNetworkCountsAtOnce() {
        val there = v.arrive(NetNow(NetPin.MOBILE)).first
        assertNull(there.withNetRule(home.copy(use = "z")).netStep(NetNow(NetPin.MOBILE)))
        assertEquals("z", there.withNetRule(mobile.copy(use = "z")).arrive(NetNow(NetPin.MOBILE)).second)
    }

    @Test fun oneRuleForEachNetwork() {
        val new = NetRule(net = NetPin.MOBILE, use = "z")
        assertEquals(listOf(wifi, home, new), v.withNetRule(new).netRules)
        // One that is changed to be about the network of another takes its place.
        assertEquals(listOf(wifi, home.copy(net = NetPin.MOBILE, wifi = "")), v.withNetRule(home.copy(net = NetPin.MOBILE, wifi = "")).netRules)
    }

    @Test fun offIsOff() {
        assertFalse(Vault().switchesByNet)
        assertNull(v.copy(netSwitch = false).netStep(NetNow(NetPin.MOBILE)))
    }
}
