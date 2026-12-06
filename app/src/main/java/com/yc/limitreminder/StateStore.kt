package com.yc.limitreminder

import android.content.Context

class StateStore(context: Context) {

    private val sp = context.getSharedPreferences("limit", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = sp.getBoolean("enabled", true)
        set(value) = sp.edit().putBoolean("enabled", value).apply()

    var limitMinutes: Int
        get() = sp.getInt("limit_minutes", 60)
        set(value) = sp.edit().putInt("limit_minutes", value).apply()

    var resetMinutes: Int
        get() = sp.getInt("reset_minutes", 5)
        set(value) = sp.edit().putInt("reset_minutes", value).apply()

    var accumulatedMs: Long
        get() = sp.getLong("accumulated", 0L)
        set(value) = sp.edit().putLong("accumulated", value).apply()

    var leftAt: Long
        get() = sp.getLong("left_at", 0L)
        set(value) = sp.edit().putLong("left_at", value).apply()

    var cooldownUntil: Long
        get() = sp.getLong("cooldown_until", 0L)
        set(value) = sp.edit().putLong("cooldown_until", value).apply()

    var debugDump: Boolean
        get() = sp.getBoolean("debug_dump", false)
        set(value) = sp.edit().putBoolean("debug_dump", value).apply()
}
