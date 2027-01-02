package app.tunely.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** The dots of a QR code with [text], without an edge. */
fun qrCode(text: String): BitMatrix =
    QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 1, 1, mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.L))

/** Dark on light in every theme, with the quiet edge that cameras look for. */
@Composable
fun QrPicture(code: BitMatrix, modifier: Modifier = Modifier) = Canvas(
    modifier.aspectRatio(1f).background(Color.White, RoundedCornerShape(14.dp)).padding(14.dp).semantics { contentDescription = "QR code" },
) {
    // Whole pixels, or thin lines show between the dots.
    val dot = (size.minDimension / code.width).toInt().coerceAtLeast(1).toFloat()
    val left = ((size.minDimension - dot * code.width) / 2).toInt().toFloat()
    for (y in 0 until code.height) {
        var x = 0
        while (x < code.width) {
            val from = x
            while (x < code.width && code.get(x, y)) x++
            if (x > from) drawRect(Color.Black, Offset(left + from * dot, left + y * dot), Size((x - from) * dot, dot)) else x++
        }
    }
}
