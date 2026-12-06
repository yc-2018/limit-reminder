package com.yc.limitreminder

import android.content.Context
import android.graphics.Path
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs
import kotlin.math.hypot

class OverlayMask(context: Context) : View(context) {

    enum class Kind { TAP, LONG_PRESS, VERTICAL_SWIPE, OTHER_SWIPE }

    class Gesture(
        val kind: Kind,
        val path: Path,
        val duration: Long,
        val passThrough: Boolean
    )

    var onGesture: ((Gesture) -> Unit)? = null
    var shouldPassThrough: ((Float, Float) -> Boolean)? = null

    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val swipeThreshold = slop * 6f
    private val path = Path()
    private var tracking = false
    private var pass = false
    private var startX = 0f
    private var startY = 0f
    private var startTime = 0L

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = event.rawX
                startY = event.rawY
                startTime = event.eventTime
                pass = shouldPassThrough?.invoke(startX, startY) == true
                tracking = true
                path.reset()
                path.moveTo(startX, startY)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (tracking) path.lineTo(event.rawX, event.rawY)
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (!tracking) return true
                tracking = false
                val dx = event.rawX - startX
                val dy = event.rawY - startY
                val dist = hypot(dx, dy)
                val duration = (event.eventTime - startTime).coerceAtLeast(1L)
                if (dist < 1f) path.lineTo(startX + 1f, startY + 1f) else path.lineTo(event.rawX, event.rawY)
                val kind = when {
                    dist < slop && duration >= LONG_PRESS_MS -> Kind.LONG_PRESS
                    dist < slop -> Kind.TAP
                    abs(dy) > abs(dx) && abs(dy) > swipeThreshold -> Kind.VERTICAL_SWIPE
                    else -> Kind.OTHER_SWIPE
                }
                onGesture?.invoke(Gesture(kind, Path(path), duration, pass))
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                tracking = false
                return true
            }
        }
        return true
    }

    companion object {
        private const val LONG_PRESS_MS = 500L
    }
}
