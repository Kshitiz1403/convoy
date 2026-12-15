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

    /** Draw each rider's path on the map. */
    var trails: Boolean
        get() = sp.getBoolean("trails", true)
        set(v) = sp.edit().putBoolean("trails", v).apply()

    /** Show when everyone reaches the destination ([EtaBook]): on unless the rider turns it off. */
    var arrivalTimes: Boolean
        get() = sp.getBoolean("arrivalTimes", true)
        set(v) = sp.edit().putBoolean("arrivalTimes", v).apply()

    /** Drag stops into order on the route page: off unless the rider turns it on, as arrows are easier with gloves. */
    var dragStops: Boolean
        get() = sp.getBoolean("dragStops", false)
        set(v) = sp.edit().putBoolean("dragStops", v).apply()

    /** Remind me to take a break after this many minutes on the road; 0: don't. */
    var breakEveryMin: Int
        get() = sp.getInt("breakEveryMin", BreakText.DEFAULT_MIN)
        set(v) = sp.edit().putInt("breakEveryMin", v).apply()

    /** Who had which version when that was last shown before a ride ([VersionCheck.signature]), and when. */
    var versionsShown: String?
        get() = sp.getString("versionsShown", null)
        set(v) = sp.edit().putString("versionsShown", v).apply()
    var versionsShownAt: Long
        get() = sp.getLong("versionsShownAt", 0)
        set(v) = sp.edit().putLong("versionsShownAt", v).apply()

    /** Crash detection (beta): off unless the rider turns it on. */
    var crashDetection: Boolean
        get() = sp.getBoolean("crashDetection", false)
        set(v) = sp.edit().putBoolean("crashDetection", v).apply()

    /** The hardest jolt (in g) crash detection saw on the last ride, for tuning its threshold. */
    var lastRideStrongestG: Float
        get() = sp.getFloat("lastRideStrongestG", 0f)
        set(v) = sp.edit().putFloat("lastRideStrongestG", v).apply()

    /** Turn the phone up for halts and other alarms ([Loudness]): on unless the rider turns it off. */
    var loudHalts: Boolean
        get() = sp.getBoolean("loudHalts", true)
        set(v) = sp.edit().putBoolean("loudHalts", v).apply()

    /** Calling a halt from a helmet intercom (beta): off unless the rider turns it on. */
    var intercomHalt: Boolean
        get() = sp.getBoolean("intercomHalt", false)
        set(v) = sp.edit().putBoolean("intercomHalt", v).apply()

    /** The latest presses Convoy noticed on the intercom and what it made of them, to show in Settings. */
    var intercomLatest: String
        get() = sp.getString("intercomLatest", "") ?: ""
        set(v) = sp.edit().putString("intercomLatest", v).apply()

    /** SOS texts (opt-in): share your number with the group, and text an SOS nobody's phone confirms. */
    var sosTexts: Boolean
        get() = sp.getBoolean("sosTexts", false)
        set(v) = sp.edit().putBoolean("sosTexts", v).apply()

    /** Your own number, shared with the group for SOS texts. */
    var phone: String
        get() = sp.getString("phone", "") ?: ""
        set(v) = sp.edit().putString("phone", v).apply()

    /** Extra numbers to text on an SOS that doesn't get through: a [SosContacts] JSON array, kept on this phone. */
    var sosContacts: String?
        get() = sp.getString("sosContacts", null)
        set(v) = sp.edit().putString("sosContacts", v).apply()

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
