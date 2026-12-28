package app.tunely

import app.tunely.ui.QrCode
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Reads codes out of pictures like the camera's: 1280 by 720, with some unused bytes after each row. */
class QrCodeTest {
    private val width = 1280
    private val height = 720
    private val stride = 1344

    private fun picture(text: String, dark: Int = 30, light: Int = 220): ByteArray {
        val size = 600
        val code = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.CHARACTER_SET to "UTF-8"))
        val luma = ByteArray(stride * height) { light.toByte() }
        for (y in 0 until size) for (x in 0 until size) if (code.get(x, y)) luma[(y + 60) * stride + x + 340] = dark.toByte()
        return luma
    }

    private fun read(luma: ByteArray) = QrCode().read(luma, stride, width, height)

    @Test fun readsLinks() {
        val vless = "vless://b831381d-6324-4d53-ad4f-8cda48b30811@de.example.com:443?type=tcp&security=reality&pbk=Zq4mJk7u0y1vS8h2Yb3cXn5tRw6eLp9aKd0fGi1oHsM&fp=chrome&sni=www.example.com&sid=6ba85179e30d4fc2&flow=xtls-rprx-vision#Frankfurt"
        assertEquals(vless, read(picture(vless)))
        assertEquals("https://panel.example.com/sub/abc123", read(picture("https://panel.example.com/sub/abc123")))
    }

    @Test fun readsNamesInOtherAlphabets() {
        val link = "trojan://secret@de.example.com:443#آلمان"
        assertEquals(link, read(picture(link)))
    }

    @Test fun readsLightCodesOnDark() {
        val link = "https://panel.example.com/sub/abc123"
        assertEquals(link, read(picture(link, dark = 220, light = 30)))
    }

    @Test fun findsNothingInAnEmptyPictureAndGoesOn() {
        val code = QrCode()
        assertNull(code.read(ByteArray(stride * height) { 120 }, stride, width, height))
        assertEquals("ss://x", code.read(picture("ss://x"), stride, width, height))
    }
}
