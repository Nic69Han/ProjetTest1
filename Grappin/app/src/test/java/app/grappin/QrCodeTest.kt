package app.grappin

import app.grappin.comfort.QrCode
import app.grappin.comfort.QrMatrix
import app.grappin.comfort.ShareLogic
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QrCodeTest {
    private val qr = QrCode.encode(ShareLogic.RELEASES_URL)

    /** What a phone camera sees: the modules scaled up with a quiet zone, black on white. */
    private fun render(m: QrMatrix, scale: Int = 8, quiet: Int = 4): Triple<Int, Int, IntArray> {
        val n = (m.size + 2 * quiet) * scale
        val px = IntArray(n * n) { 0xFFFFFFFF.toInt() }
        for (y in 0 until m.size) for (x in 0 until m.size) if (m[x, y]) {
            for (dy in 0 until scale) for (dx in 0 until scale) px[((y + quiet) * scale + dy) * n + (x + quiet) * scale + dx] = 0xFF000000.toInt()
        }
        return Triple(n, n, px)
    }

    @Test fun theReleasesAddressFitsVersion6() {
        // 44 bytes in byte mode at level H need version 6 = 4 * 6 + 17 modules (version 5 is too small once the header is counted).
        assertEquals(44, ShareLogic.RELEASES_URL.length)
        assertEquals(41, qr.size)
    }

    @Test fun theFixedPatternsOfTheSymbolAreThere() {
        val n = qr.size
        // Three 7x7 finder patterns (dark ring, light ring, dark 3x3 centre) in the corners.
        for ((ox, oy) in listOf(0 to 0, n - 7 to 0, 0 to n - 7)) {
            for (i in 0 until 7) for (j in 0 until 7) {
                val ring = maxOf(kotlin.math.abs(i - 3), kotlin.math.abs(j - 3))
                assertEquals("finder at ($ox,$oy) cell ($i,$j)", ring != 2, qr[ox + i, oy + j])
            }
        }
        // Timing patterns alternate dark / light between the finders, starting dark.
        for (i in 8..n - 9) {
            assertEquals("timing row at $i", i % 2 == 0, qr[i, 6])
            assertEquals("timing column at $i", i % 2 == 0, qr[6, i])
        }
        // The always-dark module next to the bottom-left finder.
        assertTrue(qr[8, 4 * 6 + 9])
    }

    @Test fun aScannerReadsTheAddressBack() {
        val (w, h, px) = render(qr)
        val result = QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(w, h, px))))
        assertEquals(ShareLogic.RELEASES_URL, result.text)
    }

    @Test fun otherTextRoundTripsToo() {
        for (text in listOf("a", "Grappin — téléchargements 日本語", "https://example.com/" + "x".repeat(300))) {
            val (w, h, px) = render(QrCode.encode(text), scale = 6)
            assertEquals(text, QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(w, h, px)))).text)
        }
    }
}
