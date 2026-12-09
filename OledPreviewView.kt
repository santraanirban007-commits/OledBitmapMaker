package com.oledbitmap.maker

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.floor

/** Draws the 1-bit result like a real OLED (pixel grid, panel colours) and supports finger drawing. */
class OledPreviewView(context: Context) : View(context) {

    var mono: MonoBitmap? = null
        set(value) {
            field = value
            rebuild()
            requestLayout()
            invalidate()
        }

    /** 0 white, 1 blue, 2 yellow, 3 green, 4 yellow (top 16 rows) + blue (rest) */
    var colorMode: Int = 0
        set(value) {
            field = value
            rebuild()
            invalidate()
        }

    var showGrid: Boolean = true
        set(value) {
            field = value
            invalidate()
        }

    /** 0 off, 1 draw, 2 erase */
    var penMode: Int = 0

    var onPen: ((Int, Int, Boolean) -> Unit)? = null

    private var img: Bitmap? = null
    private val paint = Paint().apply {
        isFilterBitmap = false
        isAntiAlias = false
    }
    private val gridPaint = Paint().apply {
        color = 0x40000000
        strokeWidth = 1f
    }
    private var cell = 1
    private var offX = 0
    private var lastX = -1
    private var lastY = -1

    private fun colorOf(on: Boolean, y: Int): Int {
        if (!on) return BG
        return when (colorMode) {
            1 -> BLUE
            2 -> YELLOW
            3 -> GREEN
            4 -> if (y < 16) YELLOW else BLUE
            else -> WHITE
        }
    }

    private fun rebuild() {
        img?.recycle()
        val m = mono
        if (m == null || m.w <= 0 || m.h <= 0) {
            img = null
            return
        }
        val arr = IntArray(m.w * m.h)
        for (y in 0 until m.h) for (x in 0 until m.w) {
            arr[y * m.w + x] = colorOf(m.px[y * m.w + x], y)
        }
        val b = Bitmap.createBitmap(m.w, m.h, Bitmap.Config.ARGB_8888)
        b.setPixels(arr, 0, m.w, 0, 0, m.w, m.h)
        img = b
    }

    /** Change one pixel without re-rendering everything (used by the pen). */
    fun poke(x: Int, y: Int, on: Boolean) {
        val m = mono ?: return
        if (x !in 0 until m.w || y !in 0 until m.h) return
        m.px[y * m.w + x] = on
        img?.setPixel(x, y, colorOf(on, y))
        invalidate()
    }

    fun snapshot(scale: Int): Bitmap? {
        val b = img ?: return null
        return Bitmap.createScaledBitmap(b, b.width * scale, b.height * scale, false)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val m = mono
        if (m == null || m.w <= 0 || m.h <= 0) {
            setMeasuredDimension(width, 10)
            return
        }
        val maxH = (resources.displayMetrics.heightPixels * 0.40f).toInt()
        cell = maxOf(1, minOf(width / m.w, maxH / m.h))
        offX = maxOf(0, (width - cell * m.w) / 2)
        setMeasuredDimension(width, cell * m.h)
    }

    override fun onDraw(canvas: Canvas) {
        val b = img ?: return
        val m = mono ?: return
        canvas.drawBitmap(b, null, Rect(offX, 0, offX + cell * m.w, cell * m.h), paint)
        if (showGrid && cell >= 4) {
            val bottom = (cell * m.h).toFloat()
            val right = (offX + cell * m.w).toFloat()
            for (x in 0..m.w) {
                val px = (offX + x * cell).toFloat()
                canvas.drawLine(px, 0f, px, bottom, gridPaint)
            }
            for (y in 0..m.h) {
                val py = (y * cell).toFloat()
                canvas.drawLine(offX.toFloat(), py, right, py, gridPaint)
            }
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (penMode == 0 || mono == null) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val px = floor((e.x - offX) / cell).toInt()
                val py = floor(e.y / cell).toInt()
                if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                    lastX = px
                    lastY = py
                }
                line(lastX, lastY, px, py)
                lastX = px
                lastY = py
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                lastX = -1
                lastY = -1
            }
        }
        return true
    }

    private fun line(x0: Int, y0: Int, x1: Int, y1: Int) {
        val steps = maxOf(abs(x1 - x0), abs(y1 - y0))
        val on = penMode == 1
        if (steps == 0) {
            onPen?.invoke(x0, y0, on)
            return
        }
        for (i in 0..steps) {
            val x = x0 + (x1 - x0) * i / steps
            val y = y0 + (y1 - y0) * i / steps
            onPen?.invoke(x, y, on)
        }
    }

    companion object {
        private val BG = 0xFF050505.toInt()
        private val WHITE = 0xFFEFF4FF.toInt()
        private val BLUE = 0xFF4AA8FF.toInt()
        private val YELLOW = 0xFFFFD84A.toInt()
        private val GREEN = 0xFF5CFF7A.toInt()
    }
}
