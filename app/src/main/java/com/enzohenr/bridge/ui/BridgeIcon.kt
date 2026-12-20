package com.enzohenr.bridge.ui

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable

internal enum class Glyph { BRIDGE, HOME, SCREEN, PLAYER, AUDIO, LOG, SETTINGS, SEARCH, PERMISSION, CHECK, CHEVRON }

/** Small resolution-independent monochrome line icons for Bridge's native views. */
internal class BridgeIcon(private val glyph: Glyph, color: Int, private val size: Int) : Drawable() {
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.STROKE
        strokeWidth = 1.8f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    override fun getIntrinsicWidth() = size
    override fun getIntrinsicHeight() = size
    override fun setAlpha(alpha: Int) { stroke.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(colorFilter: ColorFilter?) { stroke.colorFilter = colorFilter; invalidateSelf() }
    @Suppress("DEPRECATION")
    override fun getOpacity() = PixelFormat.TRANSLUCENT

    override fun draw(canvas: Canvas) {
        val restore = canvas.save()
        canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
        canvas.scale(bounds.width() / 24f, bounds.height() / 24f)
        fun line(x: Float, y: Float, a: Float, b: Float) = canvas.drawLine(x, y, a, b, stroke)
        fun circle(x: Float, y: Float, r: Float) = canvas.drawCircle(x, y, r, stroke)
        fun rect(l: Float, t: Float, r: Float, b: Float, radius: Float) =
            canvas.drawRoundRect(l, t, r, b, radius, radius, stroke)
        fun trace(vararg points: Float) {
            val p = Path()
            p.moveTo(points[0], points[1])
            for (i in 2 until points.size step 2) p.lineTo(points[i], points[i + 1])
            canvas.drawPath(p, stroke)
        }
        when (glyph) {
            Glyph.BRIDGE -> {
                canvas.drawArc(2f, 5f, 14f, 17f, 195f, 190f, false, stroke)
                canvas.drawArc(10f, 7f, 22f, 19f, 15f, 190f, false, stroke)
            }
            Glyph.HOME -> trace(3f, 11f, 12f, 3f, 21f, 11f, 21f, 21f, 15f, 21f, 15f, 15f, 9f, 15f, 9f, 21f, 3f, 21f, 3f, 11f)
            Glyph.SCREEN -> { rect(2f, 4f, 22f, 17f, 2f); line(12f, 17f, 12f, 21f); line(8f, 21f, 16f, 21f) }
            Glyph.PLAYER -> { rect(2f, 7f, 22f, 17f, 5f); line(6f, 12f, 9f, 12f); circle(17f, 12f, .8f) }
            Glyph.AUDIO -> { trace(3f, 9f, 7f, 9f, 12f, 5f, 12f, 19f, 7f, 15f, 3f, 15f, 3f, 9f); canvas.drawArc(9f, 5f, 23f, 19f, -55f, 110f, false, stroke) }
            Glyph.LOG -> { rect(4f, 3f, 20f, 21f, 2f); for (y in listOf(8f, 12f, 16f)) line(8f, y, 16f, y) }
            Glyph.SETTINGS -> {
                for ((y, x) in listOf(6f to 8f, 12f to 15f, 18f to 10f)) {
                    line(3f, y, x - 2f, y); line(x + 2f, y, 21f, y); circle(x, y, 2f)
                }
            }
            Glyph.SEARCH -> { circle(10f, 10f, 6f); line(14.5f, 14.5f, 21f, 21f) }
            Glyph.PERMISSION -> { circle(15f, 8f, 5f); trace(12f, 12f, 4f, 20f, 2f, 20f, 2f, 17f, 9f, 10f) }
            Glyph.CHECK -> trace(5f, 12f, 10f, 17f, 19f, 8f)
            Glyph.CHEVRON -> trace(9f, 5f, 16f, 12f, 9f, 19f)
        }
        canvas.restoreToCount(restore)
    }
}
