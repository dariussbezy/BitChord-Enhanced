package com.bitchord.app.data

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.bitchord.app.R

/** The icon on the home screen: each is a door of its own to the same app, and one is open. */
enum class AppIcon(val key: String, val word: String, private val door: String, val back: Int, val mark: Int) {
    Default("default", "Default", "MainActivity", R.drawable.ic_launcher_background, R.drawable.ic_launcher_foreground),
    Mono("monochrome", "Mono", "IconMono", R.drawable.ic_mono_background, R.drawable.ic_mono_foreground),
    Midnight("glassDark", "Midnight", "IconMidnight", R.drawable.ic_midnight_background, R.drawable.ic_midnight_foreground),
    Graphite("glassClear", "Graphite", "IconGraphite", R.drawable.ic_graphite_background, R.drawable.ic_graphite_foreground);

    private fun name(context: Context) = ComponentName(context, "com.bitchord.app.$door")

    companion object {
        var chosen: AppIcon get() = Prefs.string("app_icon").let { key -> entries.firstOrNull { it.key == key } ?: Default }; set(value) = Prefs.put("app_icon", value.key)

        /** Android closes an app whose door is shut, so the change waits until nobody is looking at it. */
        fun settle(context: Context) = runCatching {
            val manager = context.packageManager; val now = chosen
            fun open(one: AppIcon) = when (manager.getComponentEnabledSetting(one.name(context))) { PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true; PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> one == Default; else -> false }
            fun put(one: AppIcon, on: Boolean) { if (open(one) != on) manager.setComponentEnabledSetting(one.name(context), if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP) }
            put(now, true)
            entries.filter { it != now }.forEach { put(it, false) }
        }
    }
}
