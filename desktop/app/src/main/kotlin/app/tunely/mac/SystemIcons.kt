package app.tunely.mac

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import app.tunely.mac.AppIcons.PX
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import javax.swing.filechooser.FileSystemView

/** Icons as Windows' Explorer shows them, or from Linux' icon themes. */
object SystemIcons {
    fun read(app: String): ImageBitmap? = if (!Os.isApp(app) || app == AppMeter.SYSTEM) null else runCatching { if (Os.windows) windows(app) else linux(app) }.getOrNull()

    private fun windows(app: String): ImageBitmap? {
        val file = File(app)
        val program = if (file.isDirectory) newest(file) else file.takeIf { it.isFile }
        val icon = FileSystemView.getFileSystemView().getSystemIcon(program ?: return null, PX, PX) ?: return null
        return square { g -> icon.paintIcon(null, g, (PX - icon.iconWidth) / 2, (PX - icon.iconHeight) / 2) }
    }

    /** The program in the newest version of an app whose folder has many. */
    private fun newest(folder: File): File? = folder.listFiles { f -> f.isDirectory && f.name.any(Char::isDigit) }.orEmpty().sortedByDescending { it.lastModified() }
        .firstNotNullOfOrNull { v -> v.listFiles { f -> f.name.endsWith(".exe", ignoreCase = true) }.orEmpty().maxByOrNull { it.length() } }

    private fun linux(app: String): ImageBitmap? {
        val name = MacApps.icon(app)?.ifEmpty { null } ?: return null
        val file = if (name.startsWith("/")) File(name) else {
            val share = MacApps.folders().map { it.parentFile }
            // Only the sizes that look sharp. Java can't read SVG.
            share.flatMap { s -> SIZES.map { File(s, "icons/hicolor/${it}x$it/apps/$name.png") } + File(s, "pixmaps/$name.png") }.firstOrNull { it.isFile }
        }
        val image = ImageIO.read(file?.takeIf { it.isFile } ?: return null) ?: return null
        return square { g -> g.drawImage(image, 0, 0, PX, PX, null) }
    }

    private val SIZES = listOf(128, 96, 256, 64, 512, 48)

    private fun square(draw: (java.awt.Graphics2D) -> Unit): ImageBitmap = BufferedImage(PX, PX, BufferedImage.TYPE_INT_ARGB).also { b ->
        b.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            draw(this)
            dispose()
        }
    }.toComposeImageBitmap()
}
