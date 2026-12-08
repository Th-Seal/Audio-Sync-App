package com.audiosync.app.discovery

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter

object QrCodeCodec {

    fun encodeMatrix(content: String, sizePx: Int = 512): BitMatrix {
        return QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx)
    }

    fun encodeToBitmap(content: String, sizePx: Int = 512): Bitmap {
        val matrix = encodeMatrix(content, sizePx)
        val width = matrix.width
        val height = matrix.height
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            val rowOffset = y * width
            for (x in 0 until width) {
                pixels[rowOffset + x] = if (matrix.get(x, y)) Color.BLACK else Color.WHITE
            }
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    fun matrixToLuminance(matrix: BitMatrix): ByteArray {
        val width = matrix.width
        val height = matrix.height
        val luminance = ByteArray(width * height)
        for (y in 0 until height) {
            val rowOffset = y * width
            for (x in 0 until width) {
                luminance[rowOffset + x] = if (matrix.get(x, y)) 0x00 else 0xFF.toByte()
            }
        }
        return luminance
    }

    fun decodeLuminance(luminance: ByteArray, width: Int, height: Int): String? {
        if (width <= 0 || height <= 0 || luminance.size < width * height) return null
        val source = PlanarYUVLuminanceSource(
            luminance,
            width,
            height,
            0,
            0,
            width,
            height,
            false
        )
        val bitmap = BinaryBitmap(HybridBinarizer(source))
        val hints = mapOf(
            DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
            DecodeHintType.TRY_HARDER to true
        )
        return runCatching {
            MultiFormatReader().decode(bitmap, hints).text
        }.getOrNull()
    }
}
