package org.themakereffect.infodots.output

import android.graphics.Bitmap

object FrameCodec {
    /**
     * Converts a panel-sized bitmap to packed RGB bytes: 3 bytes per pixel,
     * row by row, starting at the top-left.
     *
     * Panel orientation and serpentine wiring are handled by WLED's 2D settings,
     * not here.
     */
    fun toRgb(frame: Bitmap): ByteArray {
        val w = frame.width
        val h = frame.height
        val pixels = IntArray(w * h)
        frame.getPixels(pixels, 0, w, 0, 0, w, h)

        val rgb = ByteArray(pixels.size * 3)
        for (i in pixels.indices) {
            val c = pixels[i]               // 0xAARRGGBB
            rgb[i * 3] = (c shr 16).toByte()     // red
            rgb[i * 3 + 1] = (c shr 8).toByte()  // green
            rgb[i * 3 + 2] = c.toByte()          // blue
        }
        return rgb
    }
}
