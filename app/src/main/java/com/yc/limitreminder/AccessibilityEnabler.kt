package com.yc.limitreminder

import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import android.util.Log
import com.google.android.accessibility.selecttospeak.SelectToSpeakService
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku
import java.io.FileInputStream

object AccessibilityEnabler {

    private const val TAG = "LimitReminder"

    @Volatile
    private var watchdogProcess: Any? = null

    // 以 shell(uid 2000) 身份运行的守护循环：进程/无障碍被杀后几秒内自动写回，实现自愈。
    // 用 § 占位、最后替换成 $，避免 Kotlin 字符串模板误解析。
    private val WATCH_SCRIPT = """
exec >/dev/null 2>&1
LOCK=/data/local/tmp/lr_watch.pid
HB=/data/local/tmp/lr_watch.hb
if [ -f "§LOCK" ] && kill -0 "§(cat "§LOCK" 2>/dev/null)" 2>/dev/null; then exit 0; fi
echo "§§" > "§LOCK"
CMP=com.yc.limitreminder/com.google.android.accessibility.selecttospeak.SelectToSpeakService
while true; do
  date +%s > "§HB"
  cur=§(settings get secure enabled_accessibility_services)
  if [ "§cur" = "null" ] || [ -z "§cur" ]; then
    settings put secure enabled_accessibility_services "§CMP"
    settings put secure accessibility_enabled 1
  else
    case ":§cur:" in
      *:com.yc.limitreminder/*) : ;;
      *) settings put secure enabled_accessibility_services "§cur:§CMP"; settings put secure accessibility_enabled 1 ;;
    esac
  fi
  sleep 4
done
""".trimIndent().replace("§", "$")

    fun enable(context: Context): Boolean {
        if (AccessibilityState.enabled(context)) return true
        if (AccessibilityState.enable(context)) return true
        return viaShizuku(context)
    }

    fun startWatchdog() {
        if (!Shizuku.pingBinder()) return
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) return
        if (watchdogProcess != null) return
        runCatching {
            val binder = Shizuku.getBinder() ?: return
            val service = IShizukuService.Stub.asInterface(binder)
            // setsid + 后台运行：让守护脱离 App 进程，App 被 force-stop 也不受影响
            val wrapped = "setsid sh -c '" + WATCH_SCRIPT + "' </dev/null >/dev/null 2>&1 &"
            watchdogProcess = service.newProcess(arrayOf("sh", "-c", wrapped), null, null)
            Log.i(TAG, "watchdog spawned")
        }.onFailure { Log.i(TAG, "watchdog spawn failed: ${it.message}") }
    }

    fun stopWatchdog() {
        watchdogProcess = null
        if (!Shizuku.pingBinder()) return
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) return
        runCatching {
            val binder = Shizuku.getBinder() ?: return
            val service = IShizukuService.Stub.asInterface(binder)
            service.newProcess(
                arrayOf(
                    "sh", "-c",
                    "if [ -f /data/local/tmp/lr_watch.pid ]; then kill \$(cat /data/local/tmp/lr_watch.pid) 2>/dev/null; rm -f /data/local/tmp/lr_watch.pid; fi"
                ), null, null
            )
        }.onFailure { Log.i(TAG, "watchdog stop failed: ${it.message}") }
    }

    private fun viaShizuku(context: Context): Boolean {
        if (!Shizuku.pingBinder()) return false
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) return false
        val component = "${context.packageName}/${SelectToSpeakService::class.java.name}"
        val current = Settings.Secure
            .getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            .orEmpty()
        val ownPrefix = "${context.packageName}/"
        val services = current.split(':')
            .filter { it.isNotBlank() && !it.startsWith(ownPrefix, ignoreCase = true) }
            .toMutableList()
        services.add(component)
        return runCatching {
            exec(arrayOf("settings", "put", "secure", "enabled_accessibility_services", services.joinToString(":")))
            exec(arrayOf("settings", "put", "secure", "accessibility_enabled", "1"))
            true
        }.onFailure { Log.i(TAG, "shizuku enable failed: ${it.message}") }.getOrDefault(false)
    }

    private fun exec(command: Array<String>) {
        val binder = Shizuku.getBinder() ?: throw IllegalStateException("Shizuku binder 不可用")
        val service = IShizukuService.Stub.asInterface(binder)
        val process = service.newProcess(command, null, null)
        val error = process.errorStream?.let { descriptor ->
            runCatching { FileInputStream(descriptor.fileDescriptor).bufferedReader().readText() }.getOrDefault("")
        }.orEmpty()
        val code = process.waitFor()
        if (code != 0) throw IllegalStateException("${command.first()} 退出码 $code ${error.trim()}")
    }
}
