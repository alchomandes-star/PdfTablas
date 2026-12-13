package com.example.pdftablas

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences

/** Acceso centralizado a las preferencias de la app; conserva el archivo y las claves originales. */
class AppPreferences(private val preferences: SharedPreferences) {
    constructor(activity: Activity) : this(activity.getPreferences(Context.MODE_PRIVATE))

    var appTheme: AppTheme
        get() {
            val name = preferences.getString(KEY_THEME, null)
            // Sin tema guardado se respeta la elección anterior de claro u oscuro.
            return AppTheme.values().firstOrNull { it.name == name }
                ?: if (preferences.getBoolean(KEY_DARK_THEME, true)) AppTheme.DARK else AppTheme.LIGHT
        }
        set(value) = preferences.edit().putString(KEY_THEME, value.name).apply()

    var soundsEnabled: Boolean
        get() = preferences.getBoolean(KEY_SOUNDS, true)
        set(value) = preferences.edit().putBoolean(KEY_SOUNDS, value).apply()

    var oracleDesktopView: Boolean
        get() = preferences.getBoolean(KEY_ORACLE_DESKTOP_VIEW, false)
        set(value) = preferences.edit().putBoolean(KEY_ORACLE_DESKTOP_VIEW, value).apply()

    var searchColumns: Set<String>?
        get() = preferences.getStringSet(KEY_SEARCH_COLUMNS, null)?.toSet()
        set(value) {
            val editor = preferences.edit()
            if (value == null) editor.remove(KEY_SEARCH_COLUMNS)
            else editor.putStringSet(KEY_SEARCH_COLUMNS, value)
            editor.apply()
        }

    fun tabletZoom(shortagesMode: Boolean, default: Float): Float =
        preferences.getFloat(tabletZoomKey(shortagesMode), default).coerceIn(0.25f, 3f)

    fun saveTabletZoom(shortagesMode: Boolean, zoom: Float) {
        preferences.edit().putFloat(tabletZoomKey(shortagesMode), zoom).apply()
    }

    private fun tabletZoomKey(shortagesMode: Boolean) =
        if (shortagesMode) KEY_TABLET_ZOOM_SHORTAGES else KEY_TABLET_ZOOM_FIXED

    private companion object {
        const val KEY_DARK_THEME = "dark_theme"
        const val KEY_THEME = "app_theme"
        const val KEY_SOUNDS = "sounds_enabled"
        const val KEY_SEARCH_COLUMNS = "search_columns"
        const val KEY_ORACLE_DESKTOP_VIEW = "oracle_desktop_view"
        const val KEY_TABLET_ZOOM_SHORTAGES = "tablet_zoom_shortages_v3"
        const val KEY_TABLET_ZOOM_FIXED = "tablet_zoom_fixed_v3"
    }
}