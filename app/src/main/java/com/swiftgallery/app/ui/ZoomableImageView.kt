package com.swiftgallery.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.PointF
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import androidx.appcompat.widget.AppCompatImageView
import kotlin.math.abs

/**
 * Lightweight matrix-based zoomable ImageView with pinch-to-zoom, double-tap zoom,
 * smooth panning, and automatic ViewPager2 swipe handoff when at base scale.
 */
class ZoomableImageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : AppCompatImageView(context, attrs, defStyleAttr) {

    var onSingleTap: (() -> Unit)? = null

    private val drawMatrix = Matrix()
    private val matrixValues = FloatArray(9)

    private var baseScale = 1f
    private var currentScale = 1f
    private val maxScaleFactor = 4.5f

    private var bitmapWidth = 0f
    private var bitmapHeight = 0f

    private val lastTouch = PointF()
    private var isDragging = false

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val factor = detector.scaleFactor
                val target = (currentScale * factor).coerceIn(1f, maxScaleFactor)
                val adjustedFactor = target / currentScale
                if (adjustedFactor != 1f) {
                    currentScale = target
                    drawMatrix.postScale(adjustedFactor, adjustedFactor, detector.focusX, detector.focusY)
                    fixTranslation()
                    imageMatrix = drawMatrix
                }
                return true
            }
        }
    )

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                onSingleTap?.invoke()
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (currentScale > 1.05f) {
                    resetToFit()
                } else {
                    val target = 2.5f
                    val factor = target / currentScale
                    currentScale = target
                    drawMatrix.postScale(factor, factor, e.x, e.y)
                    fixTranslation()
                    imageMatrix = drawMatrix
                }
                return true
            }
        }
    )

    init {
        scaleType = ScaleType.MATRIX
    }

    override fun setImageBitmap(bm: Bitmap?) {
        super.setImageBitmap(bm)
        if (bm != null) {
            bitmapWidth = bm.width.toFloat()
            bitmapHeight = bm.height.toFloat()
            post { resetToFit() }
        } else {
            bitmapWidth = 0f
            bitmapHeight = 0f
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (bitmapWidth > 0f && bitmapHeight > 0f) {
            resetToFit()
        }
    }

    fun resetToFit() {
        val viewW = width.toFloat()
        val viewH = height.toFloat()
        if (viewW <= 0f || viewH <= 0f || bitmapWidth <= 0f || bitmapHeight <= 0f) return

        val scaleX = viewW / bitmapWidth
        val scaleY = viewH / bitmapHeight
        baseScale = minOf(scaleX, scaleY)
        currentScale = 1f

        val dx = (viewW - bitmapWidth * baseScale) * 0.5f
        val dy = (viewH - bitmapHeight * baseScale) * 0.5f

        drawMatrix.reset()
        drawMatrix.postScale(baseScale, baseScale)
        drawMatrix.postTranslate(dx, dy)
        imageMatrix = drawMatrix
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (bitmapWidth <= 0f || bitmapHeight <= 0f) {
            return gestureDetector.onTouchEvent(event)
        }

        gestureDetector.onTouchEvent(event)
        scaleDetector.onTouchEvent(event)

        // Allow ViewPager2 to intercept horizontal swipes when not zoomed in
        parent?.requestDisallowInterceptTouchEvent(currentScale > 1.02f || scaleDetector.isInProgress)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastTouch.set(event.x, event.y)
                isDragging = true
            }
            MotionEvent.ACTION_MOVE -> {
                if (isDragging && !scaleDetector.isInProgress && currentScale > 1.02f) {
                    val dx = event.x - lastTouch.x
                    val dy = event.y - lastTouch.y
                    if (abs(dx) > 0f || abs(dy) > 0f) {
                        drawMatrix.postTranslate(dx, dy)
                        fixTranslation()
                        imageMatrix = drawMatrix
                    }
                    lastTouch.set(event.x, event.y)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isDragging = false
            }
        }
        return true
    }

    private fun fixTranslation() {
        drawMatrix.getValues(matrixValues)
        val transX = matrixValues[Matrix.MTRANS_X]
        val transY = matrixValues[Matrix.MTRANS_Y]

        val contentW = bitmapWidth * baseScale * currentScale
        val contentH = bitmapHeight * baseScale * currentScale
        val viewW = width.toFloat()
        val viewH = height.toFloat()

        val dx = when {
            contentW <= viewW -> (viewW - contentW) * 0.5f - transX
            transX > 0f -> -transX
            transX + contentW < viewW -> viewW - (transX + contentW)
            else -> 0f
        }

        val dy = when {
            contentH <= viewH -> (viewH - contentH) * 0.5f - transY
            transY > 0f -> -transY
            transY + contentH < viewH -> viewH - (transY + contentH)
            else -> 0f
        }

        if (dx != 0f || dy != 0f) {
            drawMatrix.postTranslate(dx, dy)
        }
    }
}
