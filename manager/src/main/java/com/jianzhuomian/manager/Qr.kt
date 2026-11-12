package com.jianzhuomian.manager

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.jianzhuomian.core.Art

object Qr {
    /** 二维码：深色点 + 白底 + 留白，电视上远看也好扫 */
    fun bitmap(text: String, size: Int): Bitmap {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.MARGIN to 2,
            EncodeHintType.CHARACTER_SET to "UTF-8",
        ))
        val px = IntArray(m.width * m.height)
        for (y in 0 until m.height) for (x in 0 until m.width) {
            px[y * m.width + x] = if (m.get(x, y)) Color.rgb(0x14, 0x18, 0x22) else Color.WHITE
        }
        return Art.rounded(Bitmap.createBitmap(px, m.width, m.height, Bitmap.Config.ARGB_8888), size * 0.06f)
    }
}
