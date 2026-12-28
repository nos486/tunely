package app.tunely.service

import android.content.Context
import app.tunely.data.Store
import app.tunely.data.iranDirect
import app.tunely.data.simple
import app.tunely.geo.IranianApps

/** In Simple, sends the Iranian apps on this phone direct without asking. Many refuse an address from abroad. */
object IranDirect {
    /** Not on the main thread. */
    fun sync(ctx: Context) {
        val vault = Store.vault.value
        if (!vault.simple || !vault.iranDirect) return
        IranianApps.sync()
        Store.setIranianApps(IranianApps.among(ctx.packageManager.getInstalledApplications(0).map { it.packageName } - ctx.packageName))
    }
}
