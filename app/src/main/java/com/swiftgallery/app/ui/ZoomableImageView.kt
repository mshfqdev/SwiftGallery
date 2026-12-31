package com.swiftgallery.app.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.PointF
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.animation.DecelerateInterpolator
import androidx.appcompat.widget.AppCompatImageView
import kotlin.math.abs

/**
 * Precision matrix-based zoomable ImageView:
 * - True focal-point pinch zooming (stays locked to the midpoint between fingers).
 * - Smooth animated double-tap zoom centered at the tapped coordinate.
 * - Pointer handoff on ACTION_POINTER_UP prevents sudden panning jumps.
 * - Synchronous fit on setImageBitmap avoids 1-frame blank/jump flashes.
 * - Clean ViewPager2 swipe handoff when at base scale.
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
    private val minScaleFactor = 1f
    private val maxScaleFactor = 5.0f

    private var bitmapWidth = 0f
    private var bitmapHeight = 0f

    private val lastTouch = PointF()
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var isDragging = false

    private var prevFocusX = 0f
    private var prevFocusY = 0f
    private var zoomAnimator: ValueAnimator? = null

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                zoomAnimator?.cancel()
                prevFocusX = detector.focusX
                prevFocusY = detector.focusY
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val focusX = detector.focusX
                val focusY = detector.focusY

                val target = (currentScale * detector.scaleFactor)
                    .coerceIn(minScaleFactor, maxScaleFactor)
                val adjustedFactor = target / currentScale

                if (adjustedFactor != 1f) {
                    currentScale = target
                    drawMatrix.postScale(adjustedFactor, adjustedFactor, focusX, focusY)
                }

                // Follow midpoint drift so the exact point under the user's fingers stays locked
                val panX = focusX - prevFocusX
                val panY = focusY - prevFocusY
                if (panX != 0f || panY != 0f) {
                    drawMatrix.postTranslate(panX, panY)
                }

                prevFocusX = focusX
                prevFocusY = focusY

                fixTranslation()
                imageMatrix = drawMatrix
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
                if (currentScale > 1.08f) {
                    animateScaleTo(1f, width * 0.5f, height * 0.5f)
                } else {
                    animateScaleTo(2.5f, e.x, e.y)
                }
                return true
            }
        }
    )

    init {
        scaleType = ScaleType.MATRIX
    }

    override fun setImageBitmap(bm: Bitmap?) {
        zoomAnimator?.cancel()
        super.setImageBitmap(bm)
        if (bm != null) {
            bitmapWidth = bm.width.toFloat()
            bitmapHeight = bm.height.toFloat()
            if (width > 0 && height > 0) {
                resetToFit()
            } else {
                post { resetToFit() }
            }
        } else {
            bitmapWidth = 0f
            bitmapHeight = 0f
            currentScale = 1f
        }
    }

    /**
     * Swaps a low-res preview bitmap with the full-resolution bitmap while preserving
     * the user's current zoom & pan position (zero jump or flash).
     */
    fun upgradeBitmap(bm: Bitmap) {
        val oldW = bitmapWidth
        val oldH = bitmapHeight
        if (oldW <= 0f || oldH <= 0f || currentScale <= 1.02f) {
            setImageBitmap(bm)
            return
        }

        // Preserve visible center in normalized image coordinates
        drawMatrix.getValues(matrixValues)
        val oldScaleX = matrixValues[Matrix.MTRANS_X]
        val oldScaleY = matrixValues[Matrix.MTRANS_Y]
        val oldTotalScale = baseScale * currentScale
        val centerNormX = ((width * 0.5f) - oldScaleX) / (oldW * oldTotalScale)
        val centerNormY = ((height * 0.5f) - oldScaleY) / (oldH * oldTotalScale)
        val savedZoom = currentScale

        super.setImageBitmap(bm)
        bitmapWidth = bm.width.toFloat()
        bitmapHeight = bm.height.toFloat()

        val viewW = width.toFloat()
        val viewH = height.toFloat()
        if (viewW > 0f && viewH > 0f) {
            baseScale = minOf(viewW / bitmapWidth, viewH / bitmapHeight)
            currentScale = savedZoom
            val totalScale = baseScale * currentScale
            val tx = (viewW * 0.5f) - centerNormX * bitmapWidth * totalScale
            val ty = (viewH * 0.5f) - centerNormY * bitmapHeight * totalScale
            drawMatrix.reset()
            drawMatrix.postScale(totalScale, totalScale)
            drawMatrix.postTranslate(tx, ty)
            fixTranslation()
            imageMatrix = drawMatrix
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (bitmapWidth > 0f && bitmapHeight > 0f && currentScale <= 1.02f) {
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

    private fun animateScaleTo(targetScale: Float, focusX: Float, focusY: Float) {
        zoomAnimator?.cancel()
        val startScale = currentScale
        var lastScale = startScale
        zoomAnimator = ValueAnimator.ofFloat(startScale, targetScale).apply {
            duration = 200L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val value = anim.animatedValue as Float
                val factor = value / lastScale
                lastScale = value
                currentScale = value
                drawMatrix.postScale(factor, factor, focusX, focusY)
                fixTranslation()
                imageMatrix = drawMatrix
            }
            start()
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (bitmapWidth <= 0f || bitmapHeight <= 0f) {
            return gestureDetector.onTouchEvent(event)
        }

        gestureDetector.onTouchEvent(event)
        scaleDetector.onTouchEvent(event)

        // Block ViewPager2 swipe while zoomed in or actively pinching with 2+ fingers
        val shouldBlockPager =
            currentScale > 1.02f || scaleDetector.isInProgress || event.pointerCount > 1
        parent?.requestDisallowInterceptTouchEvent(shouldBlockPager)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = event.getPointerId(0)
                lastTouch.set(event.x, event.y)
                isDragging = true
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                // Multi-touch started; stop single-finger dragging to avoid jump
                isDragging = false
            }

            MotionEvent.ACTION_MOVE -> {
                if (isDragging && !scaleDetector.isInProgress &&
                    event.pointerCount == 1 && currentScale > 1.02f
                ) {
                    val idx = event.findPointerIndex(activePointerId)
                    if (idx >= 0) {
                        val x = event.getX(idx)
                        val y = event.getY(idx)
                        val dx = x - lastTouch.x
                        val dy = y - lastTouch.y
                        if (abs(dx) > 0f || abs(dy) > 0f) {
                            drawMatrix.postTranslate(dx, dy)
                            fixTranslation()
                            imageMatrix = drawMatrix
                        }
                        lastTouch.set(x, y)
                    }
                }
            }

            MotionEvent.ACTION_POINTER_UP -> {
                val pointerIndex = event.actionIndex
                val pointerId = event.getPointerId(pointerIndex)
                if (pointerId == activePointerId) {
                    val newIndex = if (pointerIndex == 0) 1 else 0
                    if (newIndex < event.pointerCount) {
                        activePointerId = event.getPointerId(newIndex)
                        lastTouch.set(event.getX(newIndex), event.getY(newIndex))
                    }
                }
                if (event.pointerCount <= 2) {
                    val remaining = if (pointerIndex == 0) 1 else 0
                    if (remaining < event.pointerCount) {
                        activePointerId = event.getPointerId(remaining)
                        lastTouch.set(event.getX(remaining), event.getY(remaining))
                        isDragging = true
                    }
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isDragging = false
                activePointerId = MotionEvent.INVALID_POINTER_ID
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
