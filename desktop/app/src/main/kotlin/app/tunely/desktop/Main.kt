package app.tunely.desktop

import app.tunely.mac.Helper
import app.tunely.mac.MacApps
import kotlin.concurrent.thread

/** Tunely for Windows and Linux, or, when Tunely starts itself with an administrator's rights, only the part that needs those. */
fun main(args: Array<String>) {
    if (args.firstOrNull() == Helper.ARGUMENT) return Helper.main(args.drop(1))
    // The first look at Windows' start menu can take seconds, and the firewall would wait for it.
    thread(isDaemon = true, name = "installed-apps") { runCatching { MacApps.installed() } }
    app.tunely.mac.main(args)
}
