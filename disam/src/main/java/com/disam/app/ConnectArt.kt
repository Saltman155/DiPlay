package com.disam.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.View

/** A vector illustration in a 400 × 300 viewport. No animations during pairing. */
internal class ConnectArt(context: Context) : View(context) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val body = Path().apply {
        moveTo(64f, 186f)
        lineTo(80f, 155f)
        cubicTo(126f, 150f, 157f, 102f, 209f, 101f)
        cubicTo(282f, 98f, 302f, 121f, 339f, 151f)
        quadTo(381f, 155f, 387f, 177f)
        lineTo(392f, 204f)
        quadTo(388f, 216f, 333f, 217f)
        lineTo(97f, 217f)
        close()
    }
    private val glass = Path().apply {
        moveTo(141f, 148f)
        quadTo(178f, 108f, 221f, 109f)
        quadTo(281f, 108f, 324f, 150f)
        close()
    }
    private val glow = RadialGradient(210f, 151f, 159f, 0x4048dcbd, 0x0048dcbd, Shader.TileMode.CLAMP)
    private val metal = LinearGradient(215f, 120f, 215f, 218f, intArrayOf(0xffa3cfcf.toInt(),
        0xff6ca3b8.toInt(), 0xff264961.toInt(), 0xff48657a.toInt()), null, Shader.TileMode.CLAMP)

    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        setMeasuredDimension(width, resolveSize(width * 3 / 4, h))
    }

    private fun ink(color: Int, stroke: Float = 0f): Paint = p.apply {
        shader = null
        this.color = color
        strokeWidth = stroke
        style = if (stroke == 0f) Paint.Style.FILL else Paint.Style.STROKE
    }

    override fun onDraw(c: Canvas) {
        val s = minOf(width / 400f, height / 300f)
        c.translate((width - 400 * s) / 2, (height - 300 * s) / 2)
        c.scale(s, s)
        c.drawCircle(210f, 151f, 159f, ink(MINT).apply { shader = glow })
        c.drawOval(6f, 209f, 394f, 246f, ink(0x53030c17))
        c.drawPath(body, ink(MINT).apply { shader = metal })
        c.drawPath(glass, ink(0xff112a39.toInt()))
        c.drawLine(224f, 107f, 220f, 149f, ink(0xff69929e.toInt(), 6f))
        c.drawLine(373f, 166f, 345f, 164f, ink(0xffdcfff9.toInt(), 5f))
        for (x in floatArrayOf(149f, 321f)) {
            c.drawCircle(x, 210f, 31f, ink(0xff0c1824.toInt()))
            c.drawCircle(x, 210f, 21f, ink(0xffa8c3cd.toInt(), 3f))
            c.drawCircle(x, 210f, 8f, ink(0xff44667d.toInt()))
        }
        c.drawRoundRect(18f, 66f, 116f, 253f, 19f, 19f, ink(INK))
        c.drawRoundRect(18f, 66f, 116f, 253f, 19f, 19f, ink(MINT, 4f))
        c.drawLine(54f, 80f, 80f, 80f, ink(0xff476476.toInt(), 4f))
        c.drawLine(51f, 241f, 83f, 241f, ink(MUTED, 3f))
        c.drawCircle(67f, 168f, 5f, ink(MINT))
        for (r in floatArrayOf(14f, 26f, 38f)) {
            c.drawArc(67f - r, 168f - r, 67f + r, 168f + r, 226f, 88f, false, ink(MINT, 5f))
        }
        for (i in 0..7) {
            val x = 131f + i * 15
            c.drawCircle(x, 46f + (i - 3) * (i - 3) * 2.1f, 3f, ink(MINT))
        }
    }
}
