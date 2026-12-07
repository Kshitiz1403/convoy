package app.convoy

import android.content.Context

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("convoy", Context.MODE_PRIVATE)

    var name: String
        get() = sp.getString("name", "") ?: ""
        set(v) = sp.edit().putString("name", v).apply()

    var groupCode: String?
        get() = sp.getString("group", null)
        set(v) = sp.edit().putString("group", v).apply()

    /** Whether a ride should be running; lets the service resume if Android restarts it. */
    var rideActive: Boolean
        get() = sp.getBoolean("rideActive", false)
        set(v) = sp.edit().putBoolean("rideActive", v).apply()

    var twoWheeler: Boolean
        get() = sp.getBoolean("twoWheeler", true)
        set(v) = sp.edit().putBoolean("twoWheeler", v).apply()

    var bubble: Boolean
        get() = sp.getBoolean("bubble", true)
        set(v) = sp.edit().putBoolean("bubble", v).apply()

    /** Preferred map: a [MapProvider] name. */
    var mapProvider: String
        get() = sp.getString("map", MapProvider.GOOGLE.name) ?: MapProvider.GOOGLE.name
        set(v) = sp.edit().putString("map", v).apply()

    /** Light/dark override: a [ThemeMode] name. */
    var theme: String
        get() = sp.getString("theme", ThemeMode.SYSTEM.name) ?: ThemeMode.SYSTEM.name
        set(v) = sp.edit().putString("theme", v).apply()

    var askedNotifications: Boolean
        get() = sp.getBoolean("askedNotifications", false)
        set(v) = sp.edit().putBoolean("askedNotifications", v).apply()

    var askedBattery: Boolean
        get() = sp.getBoolean("askedBattery", false)
        set(v) = sp.edit().putBoolean("askedBattery", v).apply()

    /** Places picked from search, for [SearchHistory]. */
    val searchHistory = object : SearchHistory.Store {
        override fun read() = sp.getString("searchHistory", null)
        override fun write(json: String) = sp.edit().putString("searchHistory", json).apply()
    }
}
