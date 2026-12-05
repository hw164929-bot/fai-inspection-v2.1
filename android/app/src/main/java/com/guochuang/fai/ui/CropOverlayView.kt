package com.guochuang.fai.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.max
import kotlin.math.min

class CropOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val borderPaint = Paint().apply {
        color = Color.parseColor("#22C55E")
        style = Paint.Style.STROKE
        strokeWidth = 5f
    }
    private val fillPaint = Paint().apply {
        color = Color.parseColor("#3322C55E")
        style = Paint.Style.FILL
    }

    private var startX = 0f
    private var startY = 0f
    private var rect: RectF? = null

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                startX = event.x.coerceIn(0f, width.toFloat())
                startY = event.y.coerceIn(0f, height.toFloat())
                rect = RectF(startX, startY, startX, startY)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val cx = event.x.coerceIn(0f, width.toFloat())
                val cy = event.y.coerceIn(0f, height.toFloat())
                rect = RectF(min(startX, cx), min(startY, cy), max(startX, cx), max(startY, cy))
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        rect?.let {
            canvas.drawRect(it, fillPaint)
            canvas.drawRect(it, borderPaint)
        }
    }

    fun clearSelection() {
        rect = null
        invalidate()
    }

    fun getNormalizedRect(): RectF? {
        val r = rect ?: return null
        if (width <= 0 || height <= 0 || r.width() < 20f || r.height() < 20f) return null
        return RectF(r.left / width, r.top / height, r.right / width, r.bottom / height)
    }
}
