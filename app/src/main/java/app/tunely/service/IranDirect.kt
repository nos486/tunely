package app.tunely.service

import android.content.Context
import app.tunely.data.Store
import app.tunely.data.iranDirect
import app.tunely.data.simple
import app.tunely.geo.IranianApps

/**
 * Finds the Iranian apps on this phone: for their group (see [app.tunely.data.AppGroup]), and in Simple to send
 * them direct without asking. Many refuse an address from abroad.
 */
object IranDirect {
    /** What was looked through the last time, and what of it is Iranian. */
    private var last: Pair<Any, Set<String>>? = null

    /** Not on the main thread. */
    @Synchronized
    fun sync(ctx: Context) {
        IranianApps.sync()
        val apps = ctx.packageManager.getInstalledApplications(0).mapTo(HashSet()) { it.packageName } - ctx.packageName
        val from = apps to IranianApps.version.value
        // The lists are long, and this is asked often.
        val found = last?.takeIf { it.first == from }?.second ?: IranianApps.among(apps).also { last = from to it }
        Store.setFound(found)
        val vault = Store.vault.value
        if (vault.simple && vault.iranDirect) Store.setIranianApps(found)
    }
}
