package com.igbot.mobile

import android.content.Context

class Settings(context: Context) {
    val prefs = context.getSharedPreferences("igbot", Context.MODE_PRIVATE)
    val server get() = prefs.getString("server", "").orEmpty()
    val threshold get() = prefs.getInt("threshold", 10)
    val enabled get() = prefs.getBoolean("enabled", true)
    val reminder get() = ReminderPolicy.State(prefs.getLong("nextAt", 0), prefs.getInt("step", 0))
    fun reminder(state: ReminderPolicy.State) {
        prefs.edit().putLong("nextAt", state.nextAt).putInt("step", state.step).commit()
    }
    /** Accounts already announced as needing a person, so each is announced once per time. */
    var alerted: Set<String>
        get() = prefs.getStringSet("alerted", emptySet()).orEmpty().toSet()
        set(value) { prefs.edit().putStringSet("alerted", value).commit() }
    fun save(server: String, threshold: Int, enabled: Boolean) {
        val changed = this.server != server || this.threshold != threshold || this.enabled != enabled
        prefs.edit().putString("server", server).putInt("threshold", threshold).putBoolean("enabled", enabled).commit()
        if (changed) reminder(ReminderPolicy.State())
    }
}
