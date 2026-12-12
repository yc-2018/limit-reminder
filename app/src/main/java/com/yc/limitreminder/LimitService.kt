package com.yc.limitreminder

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

open class LimitService : AccessibilityService() {

    companion object {
        private const val TAG = "LimitReminder"
        private const val COOLDOWN_MS = 5 * 60 * 1000L
        private const val TICK_MS = 1000L
        private const val MASK_WIDTH_RATIO = 0.7f
        private const val MASK_BOTTOM_INSET_DP = 80f
        private const val FULLSCREEN_RATIO = 0.92f
        private const val FG_CHANNEL_ID = "limit_fg"
        private const val FG_NOTIFICATION_ID = 2001
        private const val MASK_FLAGS = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

        @Volatile
        var instance: LimitService? = null
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private lateinit var store: StateStore
    private lateinit var mask: OverlayMask
    private lateinit var badge: BadgeWindow
    private lateinit var dialog: RestDialog
    private lateinit var maskParams: WindowManager.LayoutParams

    private var maskAttached = false
    private var maskTouchable = false
    private var feedActive = false
    private var commentOpen = false
    private var lastTickElapsed = 0L
    private var dumpTick = 0
    private var tickCount = 0
    private var lastScan: DouyinPages.Scan? = null
    private var pendingSwipe: OverlayMask.Gesture? = null
    private var forwarding = false

    private val ticker = object : Runnable {
        override fun run() {
            runCatching { tick() }
                .onFailure { Log.e(TAG, "tick failed", it) }
            handler.postDelayed(this, TICK_MS)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        store = StateStore(this)
        mask = OverlayMask(this)
        badge = BadgeWindow(this, wm)
        dialog = RestDialog(this, wm)
        mask.onGesture = { handleGesture(it) }
        mask.shouldPassThrough = { x, y -> isPointInComment(x, y) }
        lastTickElapsed = SystemClock.elapsedRealtime()
        startForegroundGuard()
        handler.post(ticker)
        refreshPageState()
        Log.i(TAG, "service connected, enabled=${store.enabled}")
        Thread { AccessibilityEnabler.startWatchdog() }.start()
    }

    // 把无障碍服务本身做成前台服务（同李跳跳），让 MIUI 一键清理跳过本应用进程
    private fun startForegroundGuard() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                FG_CHANNEL_ID,
                "计时守护",
                NotificationManager.IMPORTANCE_MIN
            ).apply {
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_SECRET
                setSound(null, null)
                enableVibration(false)
            }
            nm.createNotificationChannel(channel)
        }
        val notification = Notification.Builder(this, FG_CHANNEL_ID)
            .setContentTitle("限制提醒")
            .setContentText("抖音计时与拦截运行中")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true)
            .setShowWhen(false)
            .build()
        startForeground(FG_NOTIFICATION_ID, notification)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val type = event?.eventType ?: return
        if (type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) return
        runCatching {
            ensureTicker()
            if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && store.debugDump) dumpNow()
            refreshPageState()
        }.onFailure { Log.e(TAG, "event handling failed", it) }
    }

    override fun onInterrupt() {
        Log.i(TAG, "interrupted")
    }

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        hideMask()
        badge.hide()
        dialog.dismiss()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        instance = null
        Log.i(TAG, "service destroyed")
        super.onDestroy()
    }

    private fun ensureTicker() {
        if (SystemClock.elapsedRealtime() - lastTickElapsed <= TICK_MS * 5) return
        handler.removeCallbacks(ticker)
        handler.post(ticker)
    }

    private fun tick() {
        val nowElapsed = SystemClock.elapsedRealtime()
        val delta = (nowElapsed - lastTickElapsed).coerceAtMost(TICK_MS * 2)
        lastTickElapsed = nowElapsed
        val now = System.currentTimeMillis()

        if (store.cooldownUntil > 0L && now >= store.cooldownUntil) {
            store.cooldownUntil = 0L
            store.accumulatedMs = 0L
            Log.i(TAG, "cooldown finished, timer reset")
        }

        if (feedActive) {
            if (now >= store.cooldownUntil) store.accumulatedMs += delta
        } else if (store.leftAt > 0L && now - store.leftAt > bufferMs() && store.accumulatedMs != 0L) {
            store.accumulatedMs = 0L
            Log.i(TAG, "left feed over ${store.resetMinutes}min, timer reset")
        }

        refreshPageState()

        tickCount++
        if (tickCount % 30 == 0) Log.i(TAG, "tick alive, feed=$feedActive")
        if (store.debugDump) {
            dumpTick++
            if (dumpTick % 3 == 0) dumpNow()
        }
    }

    private fun refreshPageState() {
        if (!store.enabled) {
            if (feedActive) {
                feedActive = false
                store.leftAt = System.currentTimeMillis()
            }
            commentOpen = false
            hideMask()
            badge.hide()
            return
        }

        if (dialog.isShowing) return

        val now = System.currentTimeMillis()
        val root = rootInActiveWindow
        val appWindow = douyinAppWindow()
        var target = false
        var comments = false
        var scan: DouyinPages.Scan? = null
        if (root != null && root.packageName?.toString() == DouyinPages.PKG &&
            appWindow != null && isPortrait() && isFullscreen(appWindow)
        ) {
            scan = DouyinPages.scan(root)
            comments = scan.commentOpen
            target = !scan.search && !scan.profile && (comments || scan.feed)
        }
        lastScan = scan
        commentOpen = comments

        if (target != feedActive) {
            feedActive = target
            if (target) {
                if (store.leftAt > 0L && now - store.leftAt > bufferMs()) {
                    store.accumulatedMs = 0L
                    Log.i(TAG, "returned after ${store.resetMinutes}min, timer reset")
                }
                store.leftAt = 0L
                Log.i(TAG, "enter feed page, accumulated=${store.accumulatedMs}")
            } else {
                store.leftAt = now
                Log.i(TAG, "leave feed page, accumulated=${store.accumulatedMs}")
            }
        }

        if (feedActive) {
            showMask()
            badge.show(badgeText(now))
        } else {
            hideMask()
            badge.hide()
        }
    }

    private fun douyinAppWindow(): AccessibilityWindowInfo? =
        windows?.firstOrNull {
            it.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                it.root?.packageName?.toString() == DouyinPages.PKG
        }

    private fun isPortrait(): Boolean =
        resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT

    private fun isFullscreen(window: AccessibilityWindowInfo): Boolean {
        val display = displaySize()
        val bounds = Rect()
        window.getBoundsInScreen(bounds)
        return bounds.width() >= display.x * FULLSCREEN_RATIO &&
            bounds.height() >= display.y * FULLSCREEN_RATIO
    }

    private fun displaySize(): Point =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            Point(bounds.width(), bounds.height())
        } else {
            val point = Point()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealSize(point)
            point
        }

    private fun showMask() {
        val display = displaySize()
        val width = (display.x * MASK_WIDTH_RATIO).roundToInt()
        val offset = (display.x - width) / 2
        val height = display.y - (MASK_BOTTOM_INSET_DP * resources.displayMetrics.density).roundToInt()
        if (!maskAttached) {
            maskParams = WindowManager.LayoutParams(
                width,
                height,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                MASK_FLAGS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = offset
            }
            wm.addView(mask, maskParams)
            maskAttached = true
            maskTouchable = true
        } else if (maskParams.width != width || maskParams.height != height || maskParams.x != offset) {
            maskParams.width = width
            maskParams.height = height
            maskParams.x = offset
            runCatching { wm.updateViewLayout(mask, maskParams) }
        }
        syncMaskTouchable()
    }

    private fun syncMaskTouchable() {
        setMaskTouchable(blocking(System.currentTimeMillis()) && !commentOpen && !dialog.isShowing && !forwarding)
    }

    private fun hideMask() {
        if (!maskAttached) return
        maskAttached = false
        maskTouchable = false
        runCatching { wm.removeView(mask) }
    }

    private fun setMaskTouchable(touchable: Boolean) {
        if (!maskAttached || maskTouchable == touchable) return
        maskTouchable = touchable
        maskParams.flags = if (touchable) {
            MASK_FLAGS
        } else {
            MASK_FLAGS or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        runCatching { wm.updateViewLayout(mask, maskParams) }
    }

    private fun handleGesture(gesture: OverlayMask.Gesture) {
        if (dialog.isShowing) return
        val blocking = blocking(System.currentTimeMillis())
        if (gesture.passThrough || gesture.kind != OverlayMask.Kind.VERTICAL_SWIPE || !blocking) {
            forward(gesture)
            return
        }
        pendingSwipe = gesture
        Log.i(TAG, "blocked vertical swipe, accumulated=${store.accumulatedMs}")
        onBlockedSwipe()
    }

    private fun blocking(now: Long): Boolean =
        now < store.cooldownUntil || store.accumulatedMs >= limitMs()

    private fun forward(gesture: OverlayMask.Gesture) {
        if (!maskAttached) return
        forwarding = true
        setMaskTouchable(false)
        val duration = when (gesture.kind) {
            OverlayMask.Kind.TAP -> gesture.duration.coerceIn(30L, 300L)
            OverlayMask.Kind.LONG_PRESS -> gesture.duration.coerceIn(500L, 1500L)
            else -> gesture.duration.coerceIn(50L, 800L)
        }
        handler.postDelayed({
            var restored = false
            val restore: () -> Unit = {
                if (!restored) {
                    restored = true
                    handler.postDelayed({
                        forwarding = false
                        syncMaskTouchable()
                    }, 80L)
                }
            }
            if (dialog.isShowing) {
                restore()
                return@postDelayed
            }
            val description = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(gesture.path, 0L, duration))
                .build()
            val dispatched = dispatchGesture(description, object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    Log.i(TAG, "gesture completed")
                    restore()
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    Log.i(TAG, "gesture cancelled")
                    restore()
                }
            }, null)
            Log.i(TAG, "dispatch gesture=${gesture.kind} duration=$duration dispatched=$dispatched touchable=$maskTouchable")
            handler.postDelayed({ restore() }, duration + 500L)
        }, 40L)
    }

    private fun onBlockedSwipe() {
        if (dialog.isShowing) return
        if (System.currentTimeMillis() < store.cooldownUntil) showCooldownDialog() else showLimitDialog()
    }

    private fun limitMs(): Long = store.limitMinutes * 60_000L

    private fun bufferMs(): Long = store.resetMinutes * 60_000L

    private fun showLimitDialog() {
        setMaskTouchable(false)
        val minutes = store.limitMinutes
        dialog.show(
            if (minutes == 60) "已经刷一小时视频，休息一下" else "已经刷 $minutes 分钟视频，休息一下",
            "已刷满 $minutes 分钟。回桌面休息 5 分钟，或者答对一道题继续刷",
            listOf(
                "回桌面" to {
                    pendingSwipe = null
                    startCooldown()
                    dialog.dismiss()
                    goHome()
                },
                "继续刷" to {
                    dialog.showQuiz(
                        title = "答对才能继续刷",
                        onPass = {
                            dialog.dismiss()
                            Log.i(TAG, "quiz passed, replay swipe, accumulated=${store.accumulatedMs}")
                            replayPendingSwipe()
                        },
                        onQuit = {
                            pendingSwipe = null
                            startCooldown()
                            dialog.dismiss()
                            goHome()
                        }
                    )
                }
            )
        )
    }

    private fun replayPendingSwipe() {
        val gesture = pendingSwipe ?: return
        pendingSwipe = null
        forward(gesture)
    }

    private fun startCooldown() {
        store.cooldownUntil = System.currentTimeMillis() + COOLDOWN_MS
    }

    private fun showCooldownDialog() {
        setMaskTouchable(false)
        val remain = store.cooldownUntil - System.currentTimeMillis()
        dialog.show(
            "休息一下",
            "刚刷满 ${store.limitMinutes} 分钟，冷却还剩 ${formatDuration(remain)}。回桌面休息，或者答对一道题继续刷",
            listOf(
                "回桌面" to {
                    pendingSwipe = null
                    dialog.dismiss()
                    goHome()
                },
                "继续刷" to {
                    dialog.showQuiz(
                        title = "答对才能继续刷",
                        onPass = {
                            dialog.dismiss()
                            store.cooldownUntil = 0L
                            Log.i(TAG, "quiz passed, cooldown cleared, accumulated=${store.accumulatedMs}")
                            replayPendingSwipe()
                        },
                        onQuit = {
                            pendingSwipe = null
                            dialog.dismiss()
                            goHome()
                        }
                    )
                }
            )
        )
    }

    private fun goHome() {
        performGlobalAction(GLOBAL_ACTION_HOME)
        Log.i(TAG, "go home")
    }

    private fun isPointInComment(x: Float, y: Float): Boolean {
        val rects = lastScan?.commentRects ?: return false
        return rects.any { it.contains(x.toInt(), y.toInt()) }
    }

    private fun badgeText(now: Long): String =
        if (now < store.cooldownUntil) {
            "休息中 ${formatDuration(store.cooldownUntil - now)}"
        } else {
            "已刷 ${formatDuration(store.accumulatedMs)}"
        }

    private fun formatDuration(ms: Long): String {
        val total = (ms / 1000L).coerceAtLeast(0L)
        val hours = total / 3600
        val minutes = (total % 3600) / 60
        val seconds = total % 60
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    fun dumpNow() {
        val root = rootInActiveWindow
        if (root == null) {
            Log.i(TAG, "dump skipped: no active window")
            return
        }
        val display = displaySize()
        val sb = StringBuilder()
        sb.append("<!-- display=${display.x}x${display.y}")
            .append(" orientation=${resources.configuration.orientation} -->\n")
        windows?.forEach { window ->
            val bounds = Rect()
            window.getBoundsInScreen(bounds)
            sb.append("<!-- window type=${window.type}")
                .append(" active=${window.isActive}")
                .append(" focused=${window.isFocused}")
                .append(" bounds=$bounds")
                .append(" pkg=${window.root?.packageName} -->\n")
        }
        sb.append(DouyinPages.dumpTree(root))
        val dir = getExternalFilesDir(null) ?: filesDir
        val stamp = SimpleDateFormat("HHmmss", Locale.US).format(Date())
        val file = File(dir, "dump_$stamp.txt")
        file.writeText(sb.toString())
        Log.i(TAG, "dump written ${file.absolutePath}")
    }
}
