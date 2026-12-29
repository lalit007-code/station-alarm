package app.stationalarm.ui

import android.content.Context
import android.graphics.PointF
import android.os.SystemClock
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout
import kotlin.math.hypot

/**
 * Holds the map. When a finger rests on the pin for a moment, it moves the pin and no longer the map.
 * The touches of both maps come through here, so dragging works the same on both.
 */
class MapFrame(context: Context, attrs: AttributeSet?) : FrameLayout(context, attrs) {
    /** The pin on the map. All places are those of its tip, in pixels. */
    interface Pin {
        /** Null if there is no pin that may be moved. */
        fun position(): PointF?
        fun onDrag(x: Float, y: Float)
        fun onDrop(x: Float, y: Float)

        /** It was not moved after all, and goes back. */
        fun onPutBack()
    }

    var pin: Pin? = null

    private val dp = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val onHeldLongEnough = Runnable { lift() }

    /** A finger rests on the pin, but not long enough yet. */
    private var isWaiting = false
    private var isHeld = false
    private var hasMoved = false

    /** Where the finger came down, and how far the tip of the held pin is from the finger. */
    private var downX = 0f
    private var downY = 0f
    private var toTipX = 0f
    private var toTipY = 0f

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (isHeld) {
            drag(event)
            return true
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                isWaiting = isOnPin(event)
                if (isWaiting) postDelayed(onHeldLongEnough, HOLD_MS)
            }
            MotionEvent.ACTION_MOVE -> if (isAway(event)) stopWaiting()
            else -> stopWaiting()
        }
        return super.dispatchTouchEvent(event) || isWaiting
    }

    private fun isOnPin(event: MotionEvent): Boolean {
        val tip = pin?.position() ?: return false
        return event.x in tip.x - 24 * dp..tip.x + 24 * dp && event.y in tip.y - 48 * dp..tip.y + 12 * dp
    }

    private fun isAway(event: MotionEvent) = hypot(event.x - downX, event.y - downY) > slop

    private fun stopWaiting() {
        isWaiting = false
        removeCallbacks(onHeldLongEnough)
    }

    private fun lift() {
        isWaiting = false
        val tip = pin?.position() ?: return
        // The map must forget this touch, or it would also move or report a long press.
        val now = SystemClock.uptimeMillis()
        val cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, downX, downY, 0)
        super.dispatchTouchEvent(cancel)
        cancel.recycle()

        isHeld = true
        hasMoved = false
        toTipX = tip.x - downX
        toTipY = -LIFT_DP * dp // Above the finger, where it can be seen.
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        pin?.onDrag(downX + toTipX, downY + toTipY)
    }

    private fun drag(event: MotionEvent) {
        if (isAway(event)) hasMoved = true
        val x = event.x + toTipX
        val y = event.y + toTipY
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> if (hasMoved) pin?.onDrag(x, y)
            MotionEvent.ACTION_UP -> letGo(x, y)
            // Another finger may have come down. Only the first one holds the pin.
            MotionEvent.ACTION_POINTER_UP -> if (event.actionIndex == 0) letGo(x, y)
            MotionEvent.ACTION_CANCEL -> {
                isHeld = false
                pin?.onPutBack()
            }
        }
    }

    private fun letGo(x: Float, y: Float) {
        isHeld = false
        if (hasMoved) pin?.onDrop(x, y) else pin?.onPutBack()
    }

    override fun onDetachedFromWindow() {
        stopWaiting()
        super.onDetachedFromWindow()
    }

    private companion object {
        /** Shorter than a long press, so that it comes before the one of the map. */
        const val HOLD_MS = 200L
        const val LIFT_DP = 40
    }
}
