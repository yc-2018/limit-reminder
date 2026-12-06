package com.yc.limitreminder

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.random.Random

class RestDialog(private val context: Context, private val wm: WindowManager) {

    var isShowing = false
        private set

    private var root: DialogRoot? = null
    private var shownAt = 0L

    fun show(title: String, message: String, buttons: List<Pair<String, () -> Unit>>) {
        dismiss()
        val card = card()
        card.addView(label(title, 20f, true))
        card.addView(label(message, 15f, false).apply { setPadding(0, dp(12), 0, dp(20)) })
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        buttons.forEach { (text, action) ->
            row.addView(
                Button(context).apply {
                    this.text = text
                    setOnClickListener { if (armed()) action() }
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
        }
        card.addView(row)
        attach(card)
    }

    fun showQuiz(title: String, onPass: () -> Unit, onQuit: () -> Unit) {
        dismiss()
        val a = Random.nextInt(3, 10)
        val b = Random.nextInt(3, 10)
        val c = Random.nextInt(2, 9)
        val answer = a * b - c
        val card = card()
        card.addView(label(title, 18f, true))
        card.addView(label("$a × $b − $c = ?", 26f, true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(16), 0, dp(16))
        })
        val options = buildOptions(answer)
        val grid = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        for (rowIndex in 0 until 4 step 2) {
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            for (i in rowIndex until rowIndex + 2) {
                val value = options[i]
                row.addView(
                    Button(context).apply {
                        text = value.toString()
                        setOnClickListener {
                            if (!armed()) return@setOnClickListener
                            if (value == answer) onPass() else showQuiz("答错了，再来一题", onPass, onQuit)
                        }
                    },
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                )
            }
            grid.addView(row)
        }
        card.addView(grid)
        card.addView(
            Button(context).apply {
                text = "算了，回桌面"
                setOnClickListener { if (armed()) onQuit() }
            },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        )
        attach(card)
    }

    fun dismiss() {
        val view = root ?: return
        root = null
        runCatching { wm.removeView(view) }
        isShowing = false
    }

    private fun armed(): Boolean = SystemClock.uptimeMillis() - shownAt >= ARM_MS

    private fun buildOptions(answer: Int): List<Int> {
        val values = linkedSetOf(answer)
        while (values.size < 4) {
            val candidate = answer + Random.nextInt(-12, 13)
            if (candidate > 0) values.add(candidate)
        }
        return values.shuffled()
    }

    private fun attach(card: View) {
        val container = DialogRoot(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(0x99000000.toInt())
            isClickable = true
            isFocusable = true
            addView(
                card,
                LinearLayout.LayoutParams(dp(300), LinearLayout.LayoutParams.WRAP_CONTENT)
            )
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            0,
            PixelFormat.TRANSLUCENT
        )
        root = container
        isShowing = true
        shownAt = SystemClock.uptimeMillis()
        runCatching { wm.addView(container, params) }
            .onFailure {
                root = null
                isShowing = false
                Log.e(TAG, "attach dialog failed", it)
            }
    }

    private fun card(): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            setColor(Color.WHITE)
            cornerRadius = dp(16).toFloat()
        }
        setPadding(dp(20), dp(20), dp(20), dp(16))
    }

    private fun label(text: String, size: Float, bold: Boolean): TextView = TextView(context).apply {
        this.text = text
        textSize = size
        setTextColor(0xFF222222.toInt())
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).toInt()

    companion object {
        private const val TAG = "LimitReminder"
        private const val ARM_MS = 400L
    }
}

private class DialogRoot(context: Context) : LinearLayout(context) {

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK) return true
        return super.dispatchKeyEvent(event)
    }
}
