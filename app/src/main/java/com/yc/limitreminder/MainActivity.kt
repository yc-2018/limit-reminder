package com.yc.limitreminder

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import rikka.shizuku.Shizuku

class MainActivity : Activity() {

    companion object {
        private const val SHIZUKU_REQUEST_CODE = 1001
        private const val MIN_MINUTES = 5
        private const val MAX_MINUTES = 1440
    }

    private lateinit var status: TextView
    private lateinit var warning: TextView
    private lateinit var toggle: Button
    private lateinit var limitInput: EditText
    private lateinit var resetInput: EditText
    private val store by lazy { StateStore(this) }

    private val permissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, _ ->
        if (requestCode == SHIZUKU_REQUEST_CODE) {
            if (shizukuGranted()) enableAsync() else toast("未授予 Shizuku 权限")
            refresh()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (24 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            setOnTouchListener { view, _ ->
                view.clearFocus()
                false
            }
        }

        status = TextView(this)
        warning = TextView(this).apply {
            setTextColor(Color.parseColor("#D32F2F"))
            visibility = View.GONE
        }
        toggle = Button(this).apply {
            setOnClickListener {
                store.enabled = !store.enabled
                refresh()
            }
        }
        val viaShizuku = Button(this).apply {
            text = "一键开启无障碍"
            setOnClickListener {
                when {
                    AccessibilityState.enabled(this@MainActivity) -> toast("无障碍已开启")
                    !Shizuku.pingBinder() -> toast("无法直接写入，请启动 Shizuku 或手动开启")
                    !shizukuGranted() -> Shizuku.requestPermission(SHIZUKU_REQUEST_CODE)
                    else -> enableAsync()
                }
            }
        }
        val openSettings = Button(this).apply {
            text = "打开无障碍设置（手动开启）"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
        val battery = Button(this).apply {
            text = "打开省电设置（设为无限制）"
            setOnClickListener {
                startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", packageName, null)
                    )
                )
            }
        }
        val dump = Button(this).apply {
            text = "导出当前页面结构"
            setOnClickListener {
                val service = LimitService.instance
                if (service == null) {
                    toast("无障碍服务未开启")
                } else {
                    service.dumpNow()
                    toast("已导出到应用外部文件目录")
                }
            }
        }

        root.addView(status)
        root.addView(warning)
        limitInput = minuteInput(store.limitMinutes) { applyLimit(it) }
        resetInput = minuteInput(store.resetMinutes) { applyReset(it) }
        root.addView(labeledRow("刷视频上限（分钟）", limitInput))
        root.addView(labeledRow("离开多久清零（分钟）", resetInput))
        root.addView(viaShizuku)
        root.addView(openSettings)
        root.addView(battery)
        root.addView(toggle)
        root.addView(dump)
        root.addView(TextView(this).apply {
            text = "清空后台后失效时，重新打开本应用会自动恢复无障碍；省电策略请设为「无限制」"
            textSize = 12f
            setTextColor(Color.parseColor("#888888"))
        })
        setContentView(root)

        Shizuku.addRequestPermissionResultListener(permissionListener)
        KeepAliveService.start(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1002)
        }

        applyExtras(intent)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        applyExtras(intent)
        refresh()
    }

    private fun applyExtras(intent: Intent?) {
        if (intent?.hasExtra("enabled") == true) {
            store.enabled = intent.getBooleanExtra("enabled", true)
        }
        if (intent?.hasExtra("debug_dump") == true) {
            store.debugDump = intent.getBooleanExtra("debug_dump", false)
        }
        if (intent?.hasExtra("accumulated_ms") == true) {
            store.accumulatedMs = intent.getLongExtra("accumulated_ms", 0L)
        }
        if (intent?.getBooleanExtra("dump", false) == true) LimitService.instance?.dumpNow()
    }

    override fun onResume() {
        super.onResume()
        if (!AccessibilityState.enabled(this)) enableAsync() else refresh()
    }

    private fun enableAsync() {
        Thread {
            val ok = AccessibilityEnabler.enable(this)
            runOnUiThread {
                toast(if (ok) "已自动开启无障碍" else "自动开启失败，请手动开启")
                refresh()
            }
        }.start()
    }

    override fun onPause() {
        super.onPause()
        if (::limitInput.isInitialized) {
            applyLimit(limitInput.text.toString())
            applyReset(resetInput.text.toString())
        }
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(permissionListener)
        super.onDestroy()
    }

    private fun refresh() {
        val a11yOn = AccessibilityState.enabled(this)
        val running = LimitService.instance != null
        val notifyOn = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val keepAlive = KeepAliveService.running
        status.text = buildString {
            append(if (running) "无障碍服务：已开启" else "无障碍服务：未开启")
            append("\n通知权限：").append(if (notifyOn) "已授权" else "未授权")
            append("\n后台保活：").append(if (keepAlive) "运行中" else "未运行")
            append("\nShizuku：").append(shizukuState())
            append("\n拦截：").append(if (store.enabled) "已启用" else "已暂停")
            append("\n上限：").append(store.limitMinutes).append(" 分钟")
            append("\n清零：离开超过 ").append(store.resetMinutes).append(" 分钟")
            append("\n累计：").append(store.accumulatedMs / 60000L).append(" 分钟")
        }
        val problems = buildList {
            if (!a11yOn) add("无障碍服务未开启：抖音里不会有读数和拦截")
            if (!notifyOn) add("通知权限未授权：后台容易被系统冻结")
            if (!keepAlive) add("后台保活未运行：清空后台后会失效")
        }
        warning.text = problems.joinToString("\n")
        warning.visibility = if (problems.isEmpty()) View.GONE else View.VISIBLE
        toggle.text = if (store.enabled) "暂停拦截" else "启用拦截"
    }

    private fun labeledRow(label: String, input: EditText): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = android.view.Gravity.CENTER_VERTICAL
        addView(TextView(this@MainActivity).apply { text = label })
        addView(input)
    }

    private fun minuteInput(initial: Int, onCommit: (String) -> Unit): EditText = EditText(this).apply {
        inputType = InputType.TYPE_CLASS_NUMBER
        imeOptions = EditorInfo.IME_ACTION_DONE
        hint = "最少 $MIN_MINUTES"
        setText(initial.toString())
        setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) onCommit(text.toString())
        }
        setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                onCommit(text.toString())
                true
            } else {
                false
            }
        }
    }

    private fun applyLimit(raw: String) =
        applyMinutes(raw, "上限") { store.limitMinutes = it }

    private fun applyReset(raw: String) =
        applyMinutes(raw, "清零时间") { store.resetMinutes = it }

    private fun applyMinutes(raw: String, label: String, save: (Int) -> Unit) {
        val minutes = raw.trim().toIntOrNull()
        if (minutes == null || minutes < MIN_MINUTES) {
            toast("${label}最少 $MIN_MINUTES 分钟")
            syncInputs()
            return
        }
        save(minutes.coerceAtMost(MAX_MINUTES))
        syncInputs()
        refresh()
    }

    private fun syncInputs() {
        limitInput.setText(store.limitMinutes.toString())
        resetInput.setText(store.resetMinutes.toString())
    }

    private fun shizukuState(): String = when {
        !Shizuku.pingBinder() -> "未运行"
        shizukuGranted() -> "已授权"
        else -> "未授权"
    }

    private fun shizukuGranted(): Boolean =
        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}
