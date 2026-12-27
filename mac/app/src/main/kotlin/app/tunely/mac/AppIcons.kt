package app.tunely.mac

import androidx.compose.ui.graphics.ImageBitmap
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap

/** The apps' own icons, as the system shows them. */
object AppIcons {
    /** Sharp at 44 points on a Retina screen. */
    const val PX = 96

    private val icons = ConcurrentHashMap<String, Optional<ImageBitmap>>()

    /** Reads an icon. The tests, which run without a system's own, have theirs. */
    @Volatile var read: (String) -> ImageBitmap? = SystemIcons::read

    /** What [icon] found before. */
    fun cached(app: String): ImageBitmap? = icons[app]?.orElse(null)

    /** Null when [app] is not there any more, or is no app. Slow the first time: not in the thread that draws. */
    fun icon(app: String): ImageBitmap? = icons.getOrPut(app) { Optional.ofNullable(read(app)) }.orElse(null)
}
