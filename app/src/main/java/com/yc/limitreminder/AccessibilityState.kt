package com.yc.limitreminder

import android.content.Context
import android.provider.Settings
import android.util.Log
import com.google.android.accessibility.selecttospeak.SelectToSpeakService

object AccessibilityState {

    private const val TAG = "LimitReminder"

    private fun component(context: Context): String =
        "${context.packageName}/${SelectToSpeakService::class.java.name}"

    fun enabled(context: Context): Boolean {
        val list = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty()
        return list.split(':').any { it.equals(component(context), ignoreCase = true) }
    }

    fun enable(context: Context): Boolean {
        val resolver = context.contentResolver
        val current = Settings.Secure
            .getString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            .orEmpty()
        val ownPrefix = "${context.packageName}/"
        val services = current.split(':')
            .filter { it.isNotBlank() && !it.startsWith(ownPrefix, ignoreCase = true) }
            .toMutableList()
        services.add(component(context))
        return runCatching {
            Settings.Secure.putString(
                resolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                services.joinToString(":")
            )
            Settings.Secure.putString(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, "1")
            true
        }.onFailure { Log.i(TAG, "direct enable failed: ${it.message}") }.getOrDefault(false)
    }
}
