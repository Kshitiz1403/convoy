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

    /** The panel during a ride, folded down to what's needed while moving: the way the rider last left it. */
    var panelFolded: Boolean
        get() = sp.getBoolean("panelFolded", false)
        set(v) = sp.edit().putBoolean("panelFolded", v).apply()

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

    /** Ask for the odometer at the start and end of each ride: off unless the rider turns it on. */
    var odometerOn: Boolean
        get() = sp.getBoolean("odometerOn", false)
        set(v) = sp.edit().putBoolean("odometerOn", v).apply()

    /** Metres ridden with Convoy on this phone, all rides together (the one in progress counts once it ends). */
    var riddenM: Double
        get() = sp.getLong("riddenM", 0).toDouble()
        set(v) = sp.edit().putLong("riddenM", v.toLong()).apply()

    /** The latest odometer reading. */
    var odometer: Odometer?
        get() = if (sp.contains("odoKm")) Odometer(sp.getInt("odoKm", 0), sp.getLong("odoAtM", 0).toDouble(), sp.getLong("odoAt", 0)) else null
        set(v) = sp.edit().apply {
            if (v == null) remove("odoKm").remove("odoAtM").remove("odoAt")
            else putInt("odoKm", v.readingKm).putLong("odoAtM", v.atRiddenM.toLong()).putLong("odoAt", v.at)
        }.apply()

    /**
     * Show how far the tank still goes, and warn: off unless the rider turns it on. Before 0.34.0 it was on, so whoever has
     * ever filled in their tank ([fuelByRange] is kept with it) keeps it.
     */
    var fuelOn: Boolean
        get() = sp.getBoolean("fuelOn", sp.contains("fuelByRange"))
        set(v) = sp.edit().putBoolean("fuelOn", v).apply()

    var fuel: Fuel?
        get() = if (sp.contains("fuelRangeKm")) {
            Fuel(sp.getFloat("fuelRangeKm", 0f).toDouble(), sp.getLong("fuelAtM", 0).toDouble(), sp.getLong("fuelAt", 0))
        } else null
        set(v) = sp.edit().apply {
            if (v == null) remove("fuelRangeKm").remove("fuelAtM").remove("fuelAt")
            else putFloat("fuelRangeKm", v.rangeKm.toFloat()).putLong("fuelAtM", v.atRiddenM.toLong()).putLong("fuelAt", v.at)
        }.apply()

    /** The bike's: km per litre, and how many litres a full tank is. 0: not known. */
    var kmPerLitre: Float
        get() = sp.getFloat("kmPerLitre", 0f)
        set(v) = sp.edit().putFloat("kmPerLitre", v).apply()
    var tankLitres: Float
        get() = sp.getFloat("tankLitres", 0f)
        set(v) = sp.edit().putFloat("tankLitres", v).apply()

    /** They last typed the range from the bike's display, rather than litres. */
    var fuelByRange: Boolean
        get() = sp.getBoolean("fuelByRange", false)
        set(v) = sp.edit().putBoolean("fuelByRange", v).apply()

    /** Bike care: what the rider fills in, and what they've put off until when. Kept on this phone. */
    var care: Map<CareItem, CareRecord>
        get() = Care.parse(sp.getString("care", null))
        set(v) = sp.edit().putString("care", Care.toJson(v)).apply()
    var careLater: Map<CareItem, Long>
        get() = CareItem.entries.filter { sp.contains("careLater_${it.key}") }.associateWith { sp.getLong("careLater_${it.key}", 0) }
        set(v) = sp.edit().apply {
            for (item in CareItem.entries) v[item]?.let { putLong("careLater_${item.key}", it) } ?: remove("careLater_${item.key}")
        }.apply()

    /** Saving power during a ride (beta, see [Power]): off unless the rider turns it on. */
    var savePower: Boolean
        get() = sp.getBoolean("savePower", false)
        set(v) = sp.edit().putBoolean("savePower", v).apply()

    /** What the latest ride off the charger used: "12% in 1 h 40 min". */
    var lastRideBattery: String?
        get() = sp.getString("lastRideBattery", null)
        set(v) = sp.edit().putString("lastRideBattery", v).apply()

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

    /** The link my family follows this ride on ([FamilyLink]), when it was made, and whether a ride has used it. */
    var familyKey: String?
        get() = sp.getString("familyKey", null)
        set(v) = sp.edit().putString("familyKey", v).putBoolean("familyUsed", false).apply()
    var familyKeyAt: Long
        get() = sp.getLong("familyKeyAt", 0)
        set(v) = sp.edit().putLong("familyKeyAt", v).apply()
    var familyUsed: Boolean
        get() = sp.getBoolean("familyUsed", false)
        set(v) = sp.edit().putBoolean("familyUsed", v).apply()

    /** Hold to talk ([Talk]): the button, and hearing friends. On unless the rider turns it off. */
    var talk: Boolean
        get() = sp.getBoolean("talk", true)
        set(v) = sp.edit().putBoolean("talk", v).apply()

    /** What I said ([Talk]) that's still on the server, by id, with when: it's taken off after a while. */
    var talkSent: Map<String, Long>
        get() = sp.getStringSet("talkSent", null).orEmpty().mapNotNull { e -> e.substringAfterLast(':').toLongOrNull()?.let { e.substringBeforeLast(':') to it } }.toMap()
        set(v) = sp.edit().putStringSet("talkSent", v.map { (id, at) -> "$id:$at" }.toSet()).apply()

    /** SOS calls I've dismissed (their ids): they don't come back when Convoy is opened again. */
    var sosSeen: Set<String>
        get() = sp.getStringSet("sosSeen", null).orEmpty().toSet()
        set(v) = sp.edit().putStringSet("sosSeen", v).apply()

    /** For a doctor, and who to ring at home. Shared with the group. */
    var medical: Medical
        get() = Medical.parse(sp.getString("medical", null))
        set(v) = sp.edit().putString("medical", v.toJson()).apply()

    /** SOS texts (opt-in): text my SOS to my contacts, and to friends whose phone doesn't get it. */
    var sosTexts: Boolean
        get() = sp.getBoolean("sosTexts", false)
        set(v) = sp.edit().putBoolean("sosTexts", v).apply()

    /** Your own number, shared with the group so they can call you and text you an SOS; empty: not shared. */
    var phone: String
        get() = sp.getString("phone", "") ?: ""
        set(v) = sp.edit().putString("phone", v).apply()

    /**
     * Before 0.28.0 the number was only shared while SOS texts were on, and stayed here when they were turned
     * off. Now it's shared whenever there is one, so a number taken back like that is forgotten, not shared again.
     */
    fun forgetUnsharedPhone() {
        if (sp.getBoolean("phoneIsShared", false)) return
        if (!sosTexts) phone = ""
        sp.edit().putBoolean("phoneIsShared", true).apply()
    }

    /** Numbers picked from the contacts for friends who haven't shared theirs: [FriendNumbers] JSON, kept on this phone. */
    var friendNumbers: String?
        get() = sp.getString("friendNumbers", null)
        set(v) = sp.edit().putString("friendNumbers", v).apply()

    /**
     * Who each of my SOS calls was texted to, until they've been told it's cancelled: kept, so that they are also when
     * Convoy was closed or the ride ended in between.
     */
    var sosTextedTo: Map<String, List<SosContact>>
        get() = SosContacts.parseTexted(sp.getString("sosTextedTo", null))
        set(v) = sp.edit().putString("sosTextedTo", SosContacts.textedToJson(v)).apply()

    /** Who else gets my SOS by text (family): a [SosContacts] JSON array, kept on this phone. */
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
