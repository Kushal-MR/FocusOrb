package com.kushal.focusorb.ui.orb

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Shader
import android.os.Build
import kotlin.math.exp
import kotlin.math.hypot

/**
 * Draws many small lights at once, at most [most]. One call for all of them costs the watch far less than a
 * circle for each. Fill it with [add], then [draw] also empties it.
 */
class Sparks(most: Int) {
    private val at = FloatArray(most * 8)
    private val picture = FloatArray(most * 8) { if ((it % 8) in RIGHT_OR_BELOW) DOT.toFloat() else 0f }
    private val colours = IntArray(most * 4)
    private val corners = ShortArray(most * 6) { (it / 6 * 4 + CORNERS[it % 6]).toShort() }
    private var count = 0
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        shader = BitmapShader(dot, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) blendMode = BlendMode.PLUS
    }

    /** @param radius Of the bright middle, in pixels. Its glow reaches further. */
    fun add(x: Float, y: Float, radius: Float, colour: Int, strength: Float) {
        if (strength < 0.01f || (count + 1) * 8 > at.size) return
        val r = radius.coerceAtLeast(0.7f) * 3.4f
        val i = count * 8
        at[i] = x - r; at[i + 1] = y - r
        at[i + 2] = x + r; at[i + 3] = y - r
        at[i + 4] = x + r; at[i + 5] = y + r
        at[i + 6] = x - r; at[i + 7] = y + r
        colours.fill(colour and 0xFFFFFF or ((strength.coerceAtMost(1f) * 255).toInt() shl 24), count * 4, count * 4 + 4)
        count++
    }

    fun draw(canvas: Canvas) {
        // Older versions of Android can't do this on the graphics chip. There the dust is simply missing.
        if (count > 0 && (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q || !canvas.isHardwareAccelerated)) {
            canvas.drawVertices(Canvas.VertexMode.TRIANGLES, count * 8, at, 0, picture, 0, colours, 0, corners, 0, count * 6, paint)
        }
        count = 0
    }

    private companion object {
        const val DOT = 48
        val CORNERS = intArrayOf(0, 1, 2, 0, 2, 3)
        val RIGHT_OR_BELOW = setOf(2, 4, 5, 7)
        /** A bright middle with a faint glow around it. */
        val dot: Bitmap by lazy {
            Bitmap.createBitmap(IntArray(DOT * DOT) { i ->
                val r = hypot(i % DOT + 0.5f - DOT / 2f, i / DOT + 0.5f - DOT / 2f) / (DOT / 2f)
                val light = (exp(-r * r / 0.05f) + 0.22f * exp(-r * r / 0.22f)) * (1 - r).coerceIn(0f, 0.25f) * 4
                Color.argb((light.coerceAtMost(1f) * 255).toInt(), 255, 255, 255)
            }, DOT, DOT, Bitmap.Config.ARGB_8888)
        }
    }
}
