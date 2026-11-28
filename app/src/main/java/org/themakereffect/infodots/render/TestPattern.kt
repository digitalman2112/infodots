package org.themakereffect.infodots.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint

/**
 * A fixed picture for checking the panel without any music playing.
 *
 *  - Top two thirds: eight color bars (white, yellow, cyan, green, magenta, red, blue, black).
 *    Wrong colors here mean the color order is wrong in WLED.
 *  - Bottom third: black-to-white gradient, left to right. Shows how gamma and
 *    brightness settings treat dark shades.
 *  - A small red square in the top-left corner. If it shows up anywhere else,
 *    the panel orientation is wrong in WLED's 2D settings.
 */
object TestPattern {
    private val BARS = intArrayOf(
        Color.WHITE, Color.YELLOW, Color.CYAN, Color.GREEN,
        Color.MAGENTA, Color.RED, Color.BLUE, Color.BLACK,
    )

    fun render(width: Int, height: Int): Bitmap {
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint()
        val barsBottom = height * 2 / 3

        // Color bars
        for (i in BARS.indices) {
            paint.color = BARS[i]
            val left = width * i / BARS.size
            val right = width * (i + 1) / BARS.size
            canvas.drawRect(left.toFloat(), 0f, right.toFloat(), barsBottom.toFloat(), paint)
        }

        // Gray gradient, one column at a time
        for (x in 0 until width) {
            val v = if (width > 1) 255 * x / (width - 1) else 255
            paint.color = Color.rgb(v, v, v)
            canvas.drawRect(x.toFloat(), barsBottom.toFloat(), (x + 1).toFloat(), height.toFloat(), paint)
        }

        // Orientation marker
        val marker = maxOf(2, minOf(width, height) / 16)
        paint.color = Color.RED
        canvas.drawRect(0f, 0f, marker.toFloat(), marker.toFloat(), paint)

        return out
    }
}
