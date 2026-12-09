package com.oledbitmap.maker

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint

/** 1-bit image. px[y * w + x] == true  ->  pixel is LIT on the OLED. */
class MonoBitmap(val w: Int, val h: Int, val px: BooleanArray) {
    fun get(x: Int, y: Int): Boolean = x in 0 until w && y in 0 until h && px[y * w + x]
}

class RenderSettings {
    var text: String = ""
    var width: Int = 128
    var height: Int = 64
    var textSize: Float = 16f
    var bold: Boolean = false
    var italic: Boolean = false
    var align: Int = 1          // 0 left, 1 center, 2 right
    var vAlign: Int = 1         // 0 top, 1 middle, 2 bottom
    var lineSpacing: Float = 1.0f
    var letterSpacing: Float = 0f
    var threshold: Int = 128
    var invert: Boolean = false
    var antiAlias: Boolean = true
    var autoFit: Boolean = false
    var offsetX: Int = 0
    var offsetY: Int = 0
    var flipH: Boolean = false
    var flipV: Boolean = false
    var rotation: Int = 0       // 0 / 90 / 180 / 270
    var dither: Boolean = false
    var border: Boolean = false
    var base: Typeface = Typeface.DEFAULT
    var image: Bitmap? = null
}

object Renderer {

    fun render(s: RenderSettings, overlay: ByteArray?): MonoBitmap {
        val swap = s.rotation == 90 || s.rotation == 270
        val rw = if (swap) s.height else s.width
        val rh = if (swap) s.width else s.height

        val bmp = Bitmap.createBitmap(rw, rh, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.BLACK)

        val img = s.image
        if (img != null) drawImage(canvas, img, rw, rh)
        if (s.text.isNotEmpty()) drawText(canvas, s, rw, rh)

        val pixels = IntArray(rw * rh)
        bmp.getPixels(pixels, 0, rw, 0, 0, rw, rh)
        bmp.recycle()

        var lit = toMono(pixels, rw, rh, s.threshold, s.dither)
        if (s.invert) for (i in lit.indices) lit[i] = !lit[i]

        var w = rw
        var h = rh
        when (s.rotation) {
            90 -> {
                lit = rotate90(lit, w, h)
                val t = w; w = h; h = t
            }
            180 -> lit = rotate180(lit, w, h)
            270 -> {
                lit = rotate270(lit, w, h)
                val t = w; w = h; h = t
            }
        }

        if (s.flipH) for (y in 0 until h) for (x in 0 until w / 2) {
            val a = y * w + x
            val b = y * w + (w - 1 - x)
            val t = lit[a]; lit[a] = lit[b]; lit[b] = t
        }
        if (s.flipV) for (y in 0 until h / 2) for (x in 0 until w) {
            val a = y * w + x
            val b = (h - 1 - y) * w + x
            val t = lit[a]; lit[a] = lit[b]; lit[b] = t
        }

        if (s.offsetX != 0 || s.offsetY != 0) {
            val d = BooleanArray(w * h)
            for (y in 0 until h) for (x in 0 until w) {
                val sx = x - s.offsetX
                val sy = y - s.offsetY
                if (sx in 0 until w && sy in 0 until h) d[y * w + x] = lit[sy * w + sx]
            }
            lit = d
        }

        if (s.border) {
            for (x in 0 until w) { lit[x] = true; lit[(h - 1) * w + x] = true }
            for (y in 0 until h) { lit[y * w] = true; lit[y * w + w - 1] = true }
        }

        if (overlay != null && overlay.size == w * h) {
            for (i in lit.indices) {
                when (overlay[i].toInt()) {
                    1 -> lit[i] = true
                    2 -> lit[i] = false
                }
            }
        }
        return MonoBitmap(w, h, lit)
    }

    // ---------------------------------------------------------------- drawing

    private fun drawImage(canvas: Canvas, src: Bitmap, rw: Int, rh: Int) {
        val scale = minOf(rw.toFloat() / src.width, rh.toFloat() / src.height)
        val dw = src.width * scale
        val dh = src.height * scale
        // Halve repeatedly first so a big photo is averaged instead of aliased.
        var cur = src
        while (cur.width > dw * 2 && cur.height > dh * 2) {
            cur = Bitmap.createScaledBitmap(cur, cur.width / 2, cur.height / 2, true)
        }
        val left = (rw - dw) / 2f
        val top = (rh - dh) / 2f
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(cur, null, RectF(left, top, left + dw, top + dh), paint)
    }

    private fun drawText(canvas: Canvas, s: RenderSettings, rw: Int, rh: Int) {
        val style = when {
            s.bold && s.italic -> Typeface.BOLD_ITALIC
            s.bold -> Typeface.BOLD
            s.italic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        val paint = TextPaint()
        paint.color = Color.WHITE
        paint.isAntiAlias = s.antiAlias
        paint.typeface = Typeface.create(s.base, style)
        if (s.letterSpacing != 0f) paint.letterSpacing = s.letterSpacing

        val alignment = when (s.align) {
            0 -> Layout.Alignment.ALIGN_NORMAL
            2 -> Layout.Alignment.ALIGN_OPPOSITE
            else -> Layout.Alignment.ALIGN_CENTER
        }

        fun build(size: Float): StaticLayout {
            paint.textSize = size
            return StaticLayout.Builder.obtain(s.text, 0, s.text.length, paint, rw)
                .setAlignment(alignment)
                .setLineSpacing(0f, s.lineSpacing)
                .setIncludePad(false)
                .build()
        }

        fun fits(l: StaticLayout): Boolean {
            var maxW = 0f
            for (i in 0 until l.lineCount) maxW = maxOf(maxW, l.getLineWidth(i))
            return l.height <= rh && maxW <= rw + 0.5f
        }

        var size = if (s.autoFit) 80f else s.textSize
        var layout = build(size)
        if (s.autoFit) {
            while (size > 4f && !fits(layout)) {
                size -= 1f
                layout = build(size)
            }
        }

        val top = when (s.vAlign) {
            0 -> 0
            2 -> rh - layout.height
            else -> (rh - layout.height) / 2
        }
        canvas.save()
        canvas.translate(0f, top.toFloat())
        layout.draw(canvas)
        canvas.restore()
    }

    // --------------------------------------------------------- 1-bit convert

    private fun toMono(px: IntArray, w: Int, h: Int, threshold: Int, dither: Boolean): BooleanArray {
        val out = BooleanArray(w * h)
        val lum = FloatArray(w * h)
        for (i in px.indices) {
            val c = px[i]
            lum[i] = 0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)
        }
        if (!dither) {
            for (i in lum.indices) out[i] = lum[i] >= threshold
            return out
        }
        // Floyd–Steinberg
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            val old = lum[i]
            val nw = if (old >= threshold) 255f else 0f
            out[i] = nw > 0f
            val err = old - nw
            if (x + 1 < w) lum[i + 1] += err * 7f / 16f
            if (y + 1 < h) {
                if (x > 0) lum[i + w - 1] += err * 3f / 16f
                lum[i + w] += err * 5f / 16f
                if (x + 1 < w) lum[i + w + 1] += err * 1f / 16f
            }
        }
        return out
    }

    // -------------------------------------------------------------- rotation
    // src is w x h. 90/270 results are h x w.

    private fun rotate90(src: BooleanArray, w: Int, h: Int): BooleanArray {
        val d = BooleanArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            if (src[y * w + x]) d[x * h + (h - 1 - y)] = true
        }
        return d
    }

    private fun rotate270(src: BooleanArray, w: Int, h: Int): BooleanArray {
        val d = BooleanArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            if (src[y * w + x]) d[(w - 1 - x) * h + y] = true
        }
        return d
    }

    private fun rotate180(src: BooleanArray, w: Int, h: Int): BooleanArray {
        val d = BooleanArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            if (src[y * w + x]) d[(h - 1 - y) * w + (w - 1 - x)] = true
        }
        return d
    }
}
