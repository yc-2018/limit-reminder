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

    fun enable(context: Context): Boolean {
        if (AccessibilityState.enabled(context)) return true
        if (AccessibilityState.enable(context)) return true
        return viaShizuku(context)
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
