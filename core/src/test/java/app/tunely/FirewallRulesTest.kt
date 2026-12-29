package app.tunely

import app.tunely.data.AppGroup
import app.tunely.data.AppRoutes
import app.tunely.data.Exit
import app.tunely.data.Filter
import app.tunely.data.NetPin
import app.tunely.data.OwnRule
import app.tunely.data.Profile
import app.tunely.data.Rule
import app.tunely.data.RuleRanks
import app.tunely.data.RuleSection
import app.tunely.data.movable
import app.tunely.data.withRuleOrder
import app.tunely.data.section
import app.tunely.data.withOwnRuleMoved
import app.tunely.data.SiteRules
import app.tunely.data.Vault
import app.tunely.data.firewallRules
import app.tunely.data.withAppRule
import app.tunely.data.grouped
import app.tunely.data.withRuleOn
import app.tunely.data.withoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The firewall's one list of rules, made from what is saved for apps, filters, lists and sites. */
class FirewallRulesTest {
    private val base = Vault(profiles = listOf(Profile(id = "a"), Profile(id = "b")))
    private val ssh = Filter(site = "example.com", port = 22, target = SiteRules.VPN)
    private val mail = Filter(port = 25, target = AppRoutes.BLOCK)
    private val office = OwnRule(id = "o", name = "Office", sites = listOf("10.20.0.0/16"), target = "b")

    private val full = base.copy(
        appRoutes = AppRoutes(
            apps = mapOf("weather" to AppRoutes.BLOCK, "game" to AppRoutes.BLOCK, "bank" to AppRoutes.DIRECT, "tube" to "b", "chat" to SiteRules.VPN),
            nets = mapOf("chrome" to NetPin.WIFI),
            vpnOnly = setOf("chat"),
            filters = mapOf(AppRoutes.EVERY to listOf(ssh), "slack" to listOf(mail)),
        ),
        ownRules = listOf(office),
        siteRules = mapOf("de" to "a", SiteRules.IRAN to AppRoutes.DIRECT, "s-youtube" to "b", SiteRules.IR_SITES to AppRoutes.DIRECT),
    )

    @Test
    fun everythingIsInOneListAndTheWinnerIsFirst() {
        val rules = full.firewallRules()
        assertEquals(
            listOf(
                "weather,game>block", "slack>Port 25>block", "*>example.com:22>vpn", "bank>direct", "*>Office>b", "*>VPN>vpn", "*>LOCAL>direct",
                "*>s-youtube>b", "*>tld-ir>direct", "*>de>a", "*>ir>direct", "chat>vpn only", "chrome>vpn WIFI", "tube>b",
            ),
            rules.map(::words),
        )
        assertEquals(rules.size, rules.map { it.key }.distinct().size)
    }

    private fun words(r: Rule): String = listOfNotNull(
        r.group?.name ?: r.apps.joinToString(",").ifEmpty { "*" },
        r.filter?.label ?: r.own?.name ?: r.site ?: r.near?.name,
        r.way + (if (r.vpnOnly) " only" else "") + (if (r.net != NetPin.ANY) " ${r.net}" else "") + (r.exit?.let { " by ${it.id}" } ?: ""),
    ).joinToString(">")

    /** Those for private addresses, which are always there. */
    private val NEAR = listOf("*>VPN>vpn", "*>LOCAL>direct")

    @Test
    fun privateAddressesHaveTwoRulesWithASwitch() {
        val (vpn, local) = base.firewallRules().filter { it.near != null }
        val off = base.withRuleOn(local, false)
        assertFalse(off.bypassLan)
        assertTrue(off.vpnNetsOn)
        assertFalse(base.withRuleOn(vpn, false).vpnNetsOn)
        assertEquals(listOf(true, false), off.firewallRules().filter { it.near != null }.map { it.on })
        assertEquals(base, off.withRuleOn(local, true))
    }

    @Test
    fun anEmptyVaultHasOnlyIran() {
        assertEquals(NEAR + "*>ir>direct", base.firewallRules().map(::words))
        assertEquals(NEAR, base.copy(siteRules = emptyMap()).firewallRules().map(::words))
    }

    @Test
    fun appsWithTheSameWayAndLimitsAreOneRule() {
        val lan = Exit("eth0", "LAN")
        val v = base.copy(siteRules = emptyMap()).withAppRule(listOf("backup", "sync"), null, exit = lan).withAppRule(listOf("mail"), null, exit = lan.copy(gateway = "192.168.1.254"))
        assertEquals(listOf("backup,sync>direct by eth0", "mail>direct by eth0>192.168.1.254") + NEAR, v.firewallRules().map(::words))
        assertEquals(AppRoutes.DIRECT, v.wayOfApp("backup"))
    }

    @Test
    fun aRuleForAppsTakesTheirOldOnesAway() {
        val v = full.withAppRule(listOf("weather", "chat"), "a", net = NetPin.MOBILE)
        assertEquals("a", v.appRoutes.apps["weather"])
        assertEquals(NetPin.MOBILE, v.appRoutes.pinned["chat"])
        assertFalse("chat" in v.appRoutes.vpnOnly)
        assertEquals(AppRoutes.BLOCK, v.appRoutes.apps["game"])
        // A limit alone leaves the way to what all others do.
        val pinned = full.withAppRule(listOf("bank"), null, net = NetPin.WIFI)
        assertFalse("bank" in pinned.appRoutes.apps)
        assertEquals(NetPin.WIFI, pinned.appRoutes.pinned["bank"])
        // "VPN only" is not for what goes direct or nowhere.
        assertFalse("bank" in full.withAppRule(listOf("bank"), AppRoutes.DIRECT, vpnOnly = true).appRoutes.vpnOnly)
        assertTrue("bank" in full.withAppRule(listOf("bank"), SiteRules.VPN, vpnOnly = true).appRoutes.vpnOnly)
    }

    @Test
    fun aRuleIsDeletedOrSwitchedOff() {
        val rules = full.firewallRules()
        fun rule(words: String) = rules.first { words(it) == words }
        val noApps = full.withoutRule(rule("weather,game>block"))
        assertFalse("weather" in noApps.appRoutes.apps || "game" in noApps.appRoutes.apps)
        assertTrue(full.withoutRule(rule("slack>Port 25>block")).appRoutes.filters["slack"] == null)
        assertEquals(emptyList<OwnRule>(), full.withoutRule(rule("*>Office>b")).ownRules)
        assertFalse("s-youtube" in full.withoutRule(rule("*>s-youtube>b")).rules)

        val off = full.withRuleOn(rule("*>example.com:22>vpn"), false)
        assertEquals(listOf(ssh.copy(on = false)), off.appRoutes.filters[AppRoutes.EVERY])
        assertFalse(off.firewallRules().first { it.filter?.site == "example.com" }.on)
        assertFalse(full.withRuleOn(rule("*>Office>b"), false).ownRules.single().on)
    }

    @Test
    fun aGroupIsOneRuleAndAnAppsOwnRuleComesBeforeIt() {
        val banks = AppGroup(id = "g", name = "Banking", added = setOf("bank", "wallet", "pay"))
        val v = base.copy(siteRules = emptyMap(), groups = listOf(banks), appRoutes = AppRoutes(apps = mapOf("pay" to "a"), groups = mapOf("g" to AppRoutes.DIRECT))).grouped()
        assertEquals(AppRoutes.DIRECT, v.wayOfApp("bank"))
        assertEquals(listOf("Banking>direct") + NEAR + "pay>a", v.firewallRules().map(::words))
        // A limit of one app of the group is a rule of that app, with the way of its group.
        val pinned = v.withAppRule(listOf("wallet"), null, net = NetPin.WIFI)
        assertEquals(listOf("wallet>direct WIFI", "Banking>direct") + NEAR + "pay>a", pinned.firewallRules().map(::words))
        val gone = v.withoutRule(v.firewallRules().first { it.group != null })
        assertEquals(SiteRules.VPN, gone.wayOfApp("bank"))
        assertEquals(listOf(banks), gone.groups)
    }

    @Test fun rulesStandInPartsAndOwnListsMove() {
        val a = OwnRule(id = "a", name = "A", sites = listOf("one.example"), target = AppRoutes.DIRECT)
        val b = OwnRule(id = "b", name = "B", sites = listOf("one.example"), target = AppRoutes.BLOCK)
        val v = Vault(ownRules = listOf(a, b), appRoutes = AppRoutes(mapOf("game" to AppRoutes.BLOCK, "bank" to AppRoutes.DIRECT)))
        val parts = v.firewallRules().map { it.section }
        // Each part is in one piece, and they come in their order.
        assertEquals(parts.sortedBy { it.ordinal }, parts)
        assertEquals(listOf(RuleSection.BLOCKED, RuleSection.DIRECT, RuleSection.LISTS, RuleSection.NEAR, RuleSection.SITES), parts.distinct())
        assertEquals(listOf("b", "a"), v.withOwnRuleMoved("b", -1).ownRules.map { it.id })
        assertEquals(listOf("b", "a"), v.withOwnRuleMoved("a", 1).ownRules.map { it.id })
        // Nowhere to go.
        assertEquals(v, v.withOwnRuleMoved("a", -1))
        assertEquals("own:b", v.withOwnRuleMoved("b", -1).firewallRules().first { it.own != null }.key)
    }

    @Test
    fun theRulesStandInTheOrderThatTheUserGaveThem() {
        val usual = full.firewallRules()
        val free = usual.filter { it.movable }.map { it.key }
        assertEquals(usual.drop(3).map { it.key }, free)
        // The usual order is not kept: nothing changes for the firewall.
        assertTrue(full.withRuleOrder(free).ruleOrder.isEmpty())
        assertNull(RuleRanks.of(full))

        // The list for the office above the app that goes direct.
        val moved = full.withRuleOrder(listOf("own:o") + (free - "own:o"))
        val rules = moved.firewallRules()
        assertEquals(usual.take(3), rules.take(3))
        assertEquals(listOf("*>Office>b", "bank>direct", "*>VPN>vpn"), rules.drop(3).take(3).map(::words))
        val ranks = RuleRanks.of(moved)!!
        assertTrue(ranks.ofList("o") < ranks.ofApp("bank"))
        assertTrue(ranks.ofApp("bank") < ranks.vpnNets && ranks.vpnNets < ranks.local && ranks.local < ranks.ofSite("de"))
        assertTrue(ranks.ofSite("de") < ranks.ofApp("tube"))
        assertEquals(RuleRanks.LAST, ranks.ofApp("unknown"))
        // The app has to pass through Tunely now, so that what it sends to the office can go there.
        assertEquals(setOf("bank"), ranks.held)
        assertTrue("bank" in moved.looked)
        assertFalse("bank" in full.looked)

        // A rule that is made later stands behind the one that it usually follows, and a deleted one leaves no gap.
        val more = moved.copy(ownRules = moved.ownRules + OwnRule(id = "n", name = "New", sites = listOf("new.example"), target = "a"))
        assertEquals(listOf("*>Office>b", "*>New>a", "bank>direct"), more.firewallRules().drop(3).take(3).map(::words))
        assertEquals(listOf("bank>direct", "*>VPN>vpn"), moved.withoutRule(rules[3]).firewallRules().drop(3).take(2).map(::words))
        // Back to the usual order.
        assertEquals(usual, moved.withRuleOrder(emptyList()).copy(ruleOrder = emptyList()).firewallRules())
    }
}
