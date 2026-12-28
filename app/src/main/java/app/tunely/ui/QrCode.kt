package app.tunely.ui

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer

/** Finds a QR code in the pictures of the camera. Not safe to use from two threads at once. */
class QrCode {
    private val reader = MultiFormatReader().apply {
        setHints(
            mapOf(
                DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                DecodeHintType.TRY_HARDER to true,
                // Light on dark, as pages in dark mode show them.
                DecodeHintType.ALSO_INVERTED to true,
                DecodeHintType.CHARACTER_SET to "UTF-8",
            ),
        )
    }

    /**
     * The text of the code in a picture, or null when there is none. [luma] is how bright each pixel is,
     * in rows of [rowStride] bytes, of which the first [width] are the picture.
     */
    fun read(luma: ByteArray, rowStride: Int, width: Int, height: Int): String? = try {
        val picture = PlanarYUVLuminanceSource(luma, rowStride, height, 0, 0, width, height, false)
        reader.decodeWithState(BinaryBitmap(HybridBinarizer(picture))).text?.trim()?.ifEmpty { null }
    } catch (_: ReaderException) {
        null
    } finally {
        reader.reset()
    }
}
