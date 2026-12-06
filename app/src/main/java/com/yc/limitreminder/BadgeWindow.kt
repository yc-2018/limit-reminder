package com.yc.limitreminder

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView

class BadgeWindow(private val context: Context, private val wm: WindowManager) {

    private val view = TextView(context).apply {
        setTextColor(Color.WHITE)
        textSize = 13f
        setPadding(dp(10), dp(5), dp(10), dp(5))
        background = GradientDrawable().apply {
            setColor(0x99000000.toInt())
            cornerRadius = dp(14).toFloat()
        }
    }

    private var attached = false

    fun show(text: String) {
        view.text = text
        if (attached) return
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(12)
            y = dp(48)
        }
        wm.addView(view, params)
        attached = true
    }

    fun hide() {
        if (!attached) return
        attached = false
        runCatching { wm.removeView(view) }
    }

    private fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).toInt()
}
