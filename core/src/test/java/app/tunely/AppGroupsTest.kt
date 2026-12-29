package app.tunely

import app.tunely.data.AppGroup
import app.tunely.data.AppMode
import app.tunely.data.AppRoutes
import app.tunely.data.ChainEntry
import app.tunely.data.Exit
import app.tunely.data.Profile
import app.tunely.data.RouteProfile
import app.tunely.data.SiteRules
import app.tunely.data.Templates
import app.tunely.data.Vault
import app.tunely.data.apart
import app.tunely.data.groupFor
import app.tunely.data.grouped
import app.tunely.data.iranSites
import app.tunely.data.iranSitesDiffer
import app.tunely.data.ownWay
import app.tunely.data.rest
import app.tunely.data.wayWithoutOwn
import app.tunely.data.withApartFollowing
import app.tunely.data.withApps
import app.tunely.data.withFound
import app.tunely.data.withoutRule
import app.tunely.data.firewallRules
import app.tunely.data.withIranianDefault
import app.tunely.data.withGroup
import app.tunely.data.withGroupFirst
import app.tunely.data.withMode
import app.tunely.data.withRest
import app.tunely.data.withRoutesChanged
import app.tunely.data.withoutGroup
import app.tunely.vpn.StandIns
import java.net.InetAddress
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AppGroupsTest {
    private val work = AppGroup("work", "Work", added = setOf("mail", "chat"))
    private val base = Vault(profiles = listOf(Profile(id = "iran"), Profile(id = "de")), lastChain = listOf(ChainEntry("de", vpn = true)), siteRules = emptyMap())
        .withFound(setOf("ir.bank", "ir.taxi")).withGroup(work)

    private fun Vault.set(group: String, way: String?) = withRoutesChanged(routeProfile) { it.withGroup(group, way) }
    private fun Vault.own(app: String, way: String) = copy(appRoutes = appRoutes.copy(apps = appRoutes.apps + (app to way), byGroup = appRoutes.byGroup - app)).grouped()

    @Test fun whatWasSavedBeforeStaysTheSame() {
        val v = Json { ignoreUnknownKeys = true }.decodeFromString(Vault.serializer(), """{"appRoutes":{"apps":{"bank":"direct","tube":"a"},"vpnOnly":["tube"]},"restDirect":true}""")
        assertSame(v.appRoutes, v.grouped().appRoutes)
        assertEquals(v.appRoutes, v.withFound(setOf("bank", "tube", "new")).appRoutes)
        // A group without a way says nothing.
        assertEquals(v.appRoutes, v.withGroup(work).appRoutes)
    }

    @Test fun anAppThatJoinsAGroupGoesItsWayInEveryProfile() {
        val two = base.set(AppGroup.IRANIAN, AppRoutes.DIRECT).withNewRoutes(Templates.abroad("Abroad", "iran")).grouped()
        assertEquals("iran", two.wayOfApp("ir.bank"))
        assertEquals(AppRoutes.DIRECT, two.wayOfApp("ir.new"))
        val more = two.withFound(setOf("ir.bank", "ir.taxi", "ir.new"))
        assertEquals("iran", more.wayOfApp("ir.new"))
        assertEquals(AppRoutes.DIRECT, more.withRoutes(RouteProfile.FIRST).wayOfApp("ir.new"))
        // Uninstalled, or taken out by hand.
        assertNull(two.withFound(setOf("ir.taxi")).appRoutes.apps["ir.bank"])
        val out = more.withGroup(more.groups.first { it.ready }.let { it.with(it.apps - "ir.new" + "mybank") })
        assertNull(out.appRoutes.apps["ir.new"])
        assertEquals("iran", out.wayOfApp("mybank"))
        // It stays out when the phone is looked through again.
        assertNull(out.withFound(setOf("ir.new", "ir.bank")).withFound(setOf("ir.bank")).withFound(setOf("ir.new")).appRoutes.apps["ir.new"])
    }

    @Test fun abroadIsInIranTheOtherWayRound() {
        val home = base.withNewRoutes(Templates.inIran("In Iran")).grouped()
        assertEquals(listOf(AppRoutes.DIRECT, SiteRules.VPN), listOf("ir.bank", "other").map(home::wayOfApp))
        assertEquals(AppRoutes.DIRECT, home.currentRoutes.iranSites)
        assertEquals(SiteRules.VPN, home.currentRoutes.rest)
        val away = home.withNewRoutes(Templates.abroad("Abroad", "iran")).grouped()
        assertEquals(listOf("iran", AppRoutes.DIRECT), listOf("ir.bank", "other").map(away::wayOfApp))
        assertEquals("iran", away.currentRoutes.iranSites)
        assertEquals(AppRoutes.DIRECT, away.currentRoutes.rest)
        // Rules for sites still hold in all other apps, so those are in the VPN.
        assertTrue(away.hasRules && !away.appRoutes.onlyListed)
        // It runs for them, next to what "Connect" starts.
        assertEquals(listOf("iran"), away.copy(chain = away.plan, power = true).appConnections())
    }

    @Test fun theChoiceForOneAppWinsOverItsGroup() {
        val v = base.own("mail", AppRoutes.BLOCK).set("work", "iran")
        assertEquals(listOf(AppRoutes.BLOCK, "iran"), listOf("mail", "chat").map(v::wayOfApp))
        assertEquals(AppRoutes.BLOCK, v.appRoutes.ownWay("mail"))
        assertNull(v.appRoutes.ownWay("chat"))
        assertEquals("iran", v.wayWithoutOwn("mail"))
        assertEquals(setOf("mail"), v.currentRoutes.apart(v.groups.first()))
        assertEquals("iran", v.withApartFollowing(v.routeProfile, v.groups.first()).wayOfApp("mail"))
        // Its own choice stays when the group goes another way, and when the group is gone.
        val gone = v.set("work", AppRoutes.DIRECT).withoutGroup("work")
        assertEquals(mapOf("mail" to AppRoutes.BLOCK), gone.appRoutes.apps)
        assertEquals(emptyMap<String, String>(), gone.appRoutes.groups)
        // Also one that is what the group says anyway.
        val same = base.set("work", "iran").own("chat", "iran").set("work", AppRoutes.DIRECT)
        assertEquals(listOf(AppRoutes.DIRECT, "iran"), listOf("mail", "chat").map(same::wayOfApp))
    }

    @Test fun ofTwoGroupsTheUpperOneDecides() {
        val v = base.withGroup(AppGroup("play", "Play", added = setOf("chat"))).set("work", "iran").set("play", AppRoutes.BLOCK)
        assertEquals(AppRoutes.BLOCK, v.wayOfApp("chat"))
        assertEquals("play", v.groupFor("chat")?.id)
        assertEquals("iran", v.withGroupFirst("work").wayOfApp("chat"))
        // One that says nothing in this profile leaves it to the other.
        assertEquals("iran", v.set("play", null).wayOfApp("chat"))
    }

    @Test fun anAppTakenOutOfAWayDoesNotFollowItsGroupBack() {
        val direct = base.set("work", AppRoutes.DIRECT)
        val v = direct.withApps(AppRoutes.DIRECT, listOf("mail"))
        assertEquals(listOf(AppRoutes.DIRECT, SiteRules.VPN), listOf("mail", "chat").map(v::wayOfApp))
        assertNull(v.appRoutes.ownWay("mail"))
        // The same from the list of the apps in the VPN, both ways.
        assertEquals(SiteRules.VPN, direct.withVpnApps(listOf("chat"), emptyList()).grouped().wayOfApp("chat"))
        val rest = base.withRoutesChanged(base.routeProfile) { it.withRest(AppRoutes.DIRECT) }.set("work", SiteRules.VPN)
        assertEquals(AppRoutes.DIRECT, rest.withVpnApps(emptyList(), listOf("chat")).grouped().wayOfApp("chat"))
    }

    @Test fun limitsOfSingleAppsHoldInAGroup() {
        // One that may only use the VPN doesn't go around it, but may use another connection.
        val v = base.withVpnOnly(setOf("mail"))
        assertEquals(SiteRules.VPN, v.set("work", AppRoutes.DIRECT).wayOfApp("mail"))
        assertEquals(setOf("mail"), v.set("work", AppRoutes.DIRECT).appRoutes.vpnOnly)
        assertEquals("iran", v.copy(appRoutes = v.appRoutes.copy(apps = emptyMap())).set("work", "iran").wayOfApp("mail"))
        // One on a network of its own stays there.
        val d = base.set("work", AppRoutes.DIRECT)
        val wired = d.copy(appRoutes = d.appRoutes.withExit("mail", Exit("en7"))).grouped().set("work", "iran")
        assertEquals(setOf("mail"), wired.appRoutes.routed.keys)
        assertEquals("iran", wired.wayOfApp("chat"))
    }

    @Test fun aDeletedConnectionLeavesTheGroups() {
        val r = base.set("work", "iran").appRoutes.without("iran")
        assertEquals(AppRoutes(), r)
    }

    @Test fun aProfileThatIsNotInUseCanBeChanged() {
        val v = base.withNewRoutes(RouteProfile("p", "Other")).grouped()
        val changed = v.withRoutesChanged(RouteProfile.FIRST) { it.withGroup("work", AppRoutes.BLOCK).withRest(AppRoutes.DIRECT) }
        assertEquals(v.appRoutes, changed.appRoutes)
        assertEquals(listOf(AppRoutes.BLOCK, AppRoutes.DIRECT), listOf("chat", "x").map(changed.withRoutes(RouteProfile.FIRST)::wayOfApp))
    }

    @Test fun simpleKeepsItsOwnWays() {
        val v = base.set("work", AppRoutes.BLOCK).withMode(AppMode.SIMPLE).grouped()
        assertEquals(SiteRules.VPN, v.wayOfApp("mail"))
        val back = v.withGroup(work.with(setOf("mail"))).withMode(AppMode.ADVANCED).grouped()
        assertEquals(listOf(AppRoutes.BLOCK, SiteRules.VPN), listOf("mail", "chat").map(back::wayOfApp))
    }

    @Test fun theSuggestionStopsOnceTheGroupHasAWay() {
        val all = setOf("ir.bank", "ir.taxi")
        assertEquals(all, base.directToSuggest(all))
        assertEquals(emptySet<String>(), base.set(AppGroup.IRANIAN, SiteRules.VPN).directToSuggest(all))
        val differ = base.withRule(SiteRules.IRAN, AppRoutes.DIRECT).currentRoutes
        assertTrue(differ.iranSitesDiffer && differ.iranSites == null)
        assertFalse(base.currentRoutes.iranSitesDiffer)
    }

    @Test fun standInAddressesLeadBackToTheName() {
        val a = StandIns.of("bank.ir")
        assertArrayEquals(a, StandIns.of("bank.ir"))
        fun text(ip: ByteArray) = InetAddress.getByAddress(ip).hostAddress!!
        assertEquals("bank.ir", StandIns.nameOf(text(a)))
        listOf("198.18.0.2", "198.18.0.5", "198.18.191.255", "198.18.255.1", "198.19.128.0", "8.8.8.8", "bank.ir").forEach { assertNull(it, StandIns.nameOf(it)) }
        // The oldest make room, and those in use stay.
        for (i in 0 until 20_000) {
            val ip = StandIns.of("s$i.ir")
            if (i % 100 == 0) assertEquals("bank.ir", StandIns.nameOf(text(a)))
            assertEquals("s$i.ir", StandIns.nameOf(text(ip)))
        }
    }

    @Test fun iranianAppsGoDirectOnceAndTheRuleCanBeDeleted() {
        val found = Vault().withFound(setOf("ir.bank", "ir.taxi")).withIranianDefault()
        assertEquals(AppRoutes.DIRECT, found.appRoutes.groups[AppGroup.IRANIAN])
        assertEquals(AppRoutes.DIRECT, found.wayOfApp("ir.bank"))
        val rule = found.firewallRules().single { it.group != null }
        val gone = found.withoutRule(rule)
        assertNull(gone.appRoutes.groups[AppGroup.IRANIAN])
        // It doesn't come back with the next look at the phone's apps.
        assertNull(gone.withFound(setOf("ir.bank", "ir.taxi", "ir.new")).withIranianDefault().appRoutes.groups[AppGroup.IRANIAN])
        // Nothing to say without such apps, and the first one that is installed later still gets the rule.
        val none = Vault().withFound(emptySet()).withIranianDefault()
        assertNull(none.appRoutes.groups[AppGroup.IRANIAN])
        assertEquals(AppRoutes.DIRECT, none.withFound(setOf("ir.bank")).withIranianDefault().appRoutes.groups[AppGroup.IRANIAN])
    }
}
