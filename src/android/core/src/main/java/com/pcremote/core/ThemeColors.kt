package com.pcremote.core

import android.content.Context
import android.graphics.Color
import android.os.Build
import android.util.TypedValue

/**
 * The system theme's accent, for the apps' few coloured parts: from the wallpaper (Material You)
 * where the system picks one. The apps are dark, so it's the dark theme's primary; [onAccent] is
 * what's drawn on it.
 */
class ThemeColors(context: Context) {
    val accent: Int
    val onAccent: Int

    init {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            accent = context.getColor(android.R.color.system_accent1_200)
            onAccent = context.getColor(android.R.color.system_accent1_800)
        } else {
            val value = TypedValue()
            context.theme.resolveAttribute(android.R.attr.colorAccent, value, true)
            accent = value.data
            onAccent = Color.WHITE
        }
    }
}
