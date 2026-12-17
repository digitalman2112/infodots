package org.themakereffect.infodots.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint

/**
 * Turns a cover image into a panel-sized frame.
 *
 * At 64x64 the way the image is shrunk decides how good it looks, so this is
 * the part of the app that matters most for quality.
 */
object ArtFrame {

    /** Center-crops to a square, then shrinks to size x size. Also used to save covers at panel size. */
    fun downscale(src: Bitmap, size: Int): Bitmap {
        // 1. Center-crop to a square (some YT Music tracks have 16:9 video thumbnails).
        val side = minOf(src.width, src.height)
        var b = Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)

        // 2. Halve repeatedly with filtering. One big jump (e.g. 544 -> 64) skips
        //    most source pixels and looks jagged; halving averages them properly.
        while (b.width / 2 >= size) {
            b = Bitmap.createScaledBitmap(b, b.width / 2, b.height / 2, true)
        }

        // 3. Final step to the exact size.
        return Bitmap.createScaledBitmap(b, size, size, true)
    }

    /**
     * More saturation plus a mild contrast boost. Photos look flat on LEDs without it.
     * Each row of the second matrix is: output = 1.1 * input - 12.
     */
    fun boostMatrix(saturation: Float): ColorMatrix = ColorMatrix().apply {
        setSaturation(saturation)
        postConcat(
            ColorMatrix(
                floatArrayOf(
                    1.1f, 0f, 0f, 0f, -12f,
                    0f, 1.1f, 0f, 0f, -12f,
                    0f, 0f, 1.1f, 0f, -12f,
                    0f, 0f, 0f, 1f, 0f,
                )
            )
        )
    }

    /**
     * Builds a width x height frame with the cover as a square on the left and
     * black everywhere else.
     *
     * On a 64x64 panel the cover fills the panel. On a wider panel (e.g. 256x64)
     * the area to the right stays black for now; text can be drawn there later.
     *
     * @param saturation color boost amount, or null for no boost at all
     */
    fun build(cover: Bitmap, width: Int, height: Int, saturation: Float?): Bitmap {
        val artSize = minOf(width, height)
        val art = downscale(cover, artSize)

        val paint = Paint()
        if (saturation != null) {
            paint.colorFilter = ColorMatrixColorFilter(boostMatrix(saturation))
        }

        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.BLACK)
        canvas.drawBitmap(art, 0f, 0f, paint)
        return out
    }
}
