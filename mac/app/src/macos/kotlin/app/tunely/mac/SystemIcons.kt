package app.tunely.mac

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import app.tunely.data.LogBus
import app.tunely.mac.AppIcons.PX
import java.awt.Image
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File

/**
 * Icons from macOS. Java's public ways to a file's icon give every app the same folder, so this asks
 * macOS itself, with a class that Java keeps for its own use (it is opened in app/build.gradle.kts).
 */
object SystemIcons {
    @Volatile private var told = false

    fun read(app: String): ImageBitmap? {
        if (app == AppMeter.SYSTEM || !app.startsWith("/") || !File(app).exists()) return null
        val face = MacApps.face(app) ?: return null
        return try {
            val size = Int::class.javaPrimitiveType
            val image = Class.forName("sun.lwawt.macosx.CImage").getMethod("createImageOfFile", String::class.java, size, size)
                .invoke(null, face, PX, PX) as? Image ?: return null
            BufferedImage(PX, PX, BufferedImage.TYPE_INT_ARGB).also { b ->
                b.createGraphics().apply {
                    setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
                    drawImage(image, 0, 0, PX, PX, null)
                    dispose()
                }
            }.toComposeImageBitmap()
        } catch (e: Throwable) {
            if (!told) LogBus.w(null, "The icons of apps can't be shown: ${e.cause ?: e}")
            told = true
            null
        }
    }
}
