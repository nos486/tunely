package app.tunely.update

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import app.tunely.R
import app.tunely.TunelyApp
import app.tunely.data.LogBus
import app.tunely.ui.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking

/** Looks for a new version now and then, also while Tunely is closed, and tells of each one once with a notification. */
object UpdateNotice {
    const val NOTIFICATION = 44
    /** What the notification opens Tunely with. */
    const val OPEN = "app.tunely.UPDATE"
    /** The same, and the download starts at once. */
    const val DOWNLOAD = "app.tunely.UPDATE_DOWNLOAD"

    private const val AGAIN_MS = 12 * 3_600_000L
    private const val LOOKED = "looked"
    private const val TOLD = "told"
    private const val NAME = "name"

    /** The notification was tapped, and the page with the update is not open yet. */
    val opened = MutableStateFlow(false)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private fun manager(ctx: Context) = ctx.getSystemService(NotificationManager::class.java)

    /** Not on the main thread. A look that fails is no news, and is repeated the next time. */
    @Synchronized
    fun check(
        ctx: Context,
        now: Long = System.currentTimeMillis(),
        wanted: Boolean = Updater.watches,
        fetch: suspend () -> Updater.Remote = Updater::fetchLatest,
    ) {
        val prefs = prefs(ctx)
        // The clock may have been set back since.
        if (!wanted || now - prefs.getLong(LOOKED, 0) in 0 until AGAIN_MS) return
        val remote = runCatching { runBlocking { fetch() } }.getOrNull() ?: return
        prefs.edit().putLong(LOOKED, now).apply()
        if (!Updater.isNewer(remote)) return
        UpdateController.found(remote)
        // While notifications are off, nobody would see it. It comes once they are on.
        if (remote.versionCode <= prefs.getInt(TOLD, 0) || !manager(ctx).areNotificationsEnabled()) return
        prefs.edit().putInt(TOLD, remote.versionCode).putString(NAME, remote.versionName).apply()
        LogBus.i(null, "Tunely ${remote.label} is out")
        tell(ctx, remote)
    }

    private fun tell(ctx: Context, remote: Updater.Remote) {
        val n = NotificationCompat.Builder(ctx, TunelyApp.CHANNEL_UPDATES)
            .setSmallIcon(R.drawable.ic_stat_tunnel)
            .setContentTitle("Tunely ${remote.label} is out")
            .setContentText("Tap to download the new version")
            .setAutoCancel(true)
            .setContentIntent(opens(ctx, OPEN))
            .addAction(0, "Download", opens(ctx, DOWNLOAD))
            .build()
        runCatching { manager(ctx).notify(NOTIFICATION, n) }
    }

    private fun opens(ctx: Context, action: String): PendingIntent = PendingIntent.getActivity(
        ctx, 0, Intent(ctx, MainActivity::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Tunely was opened with [intent], maybe from the notification. */
    fun open(ctx: Context, intent: Intent) {
        if (intent.action != OPEN && intent.action != DOWNLOAD) return
        // Opened from the list of recent apps, it comes with the intent of the last time.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        clear(ctx)
        // Tunely may have been closed since it found the version.
        val remote = Updater.Remote(prefs(ctx).getInt(TOLD, 0), prefs(ctx).getString(NAME, null).orEmpty())
        UpdateController.found(remote)
        if (intent.action == DOWNLOAD) (UpdateController.state.value as? UpdateState.Available)?.let { UpdateController.download(ctx, it.remote) }
        opened.value = true
    }

    /** Also after an update, however it was installed. */
    fun clear(ctx: Context) = manager(ctx).cancel(NOTIFICATION)
}
