package com.autobot.app

import android.content.Context

class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)

    var likeEvery: Int
        get() = sp.getInt("likeEvery", 2).coerceAtLeast(1)
        set(v) { sp.edit().putInt("likeEvery", v.coerceAtLeast(1)).apply() }

    var skipEvery: Int
        get() = sp.getInt("skipEvery", 6).coerceAtLeast(1)
        set(v) { sp.edit().putInt("skipEvery", v.coerceAtLeast(1)).apply() }

    var commentChance: Int
        get() = sp.getInt("commentChance", 55).coerceIn(0, 100)
        set(v) { sp.edit().putInt("commentChance", v.coerceIn(0, 100)).apply() }

    var targetPackage: String
        get() = sp.getString("targetPackage", "") ?: ""
        set(v) { sp.edit().putString("targetPackage", v).apply() }

    var customComments: String
        get() = sp.getString("customComments", "") ?: ""
        set(v) { sp.edit().putString("customComments", v).apply() }

    var calib: String
        get() = sp.getString("calib", "") ?: ""
        set(v) { sp.edit().putString("calib", v).apply() }

    var calibratedSend: String
        get() = sp.getString("calibratedSend", "") ?: ""
        set(v) { sp.edit().putString("calibratedSend", v).apply() }

    fun commentPool(): List<String> {
        val custom = customComments.lines().map { it.trim() }.filter { it.isNotEmpty() }
        return if (custom.isNotEmpty()) custom else Comments.DEFAULT
    }
}
