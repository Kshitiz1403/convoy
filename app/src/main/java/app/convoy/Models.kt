package app.convoy

/** A group member as stored in the database. Position fields are null until their first GPS fix. */
data class Rider(
    val uid: String,
    val name: String,
    val lat: Double?,
    val lng: Double?,
    /** metres per second */
    val speed: Double,
    val battery: Int?,
    /** Time of their last GPS fix (epoch ms). */
    val ts: Long,
    /** Since when (epoch ms) they've stayed within ~50 m of one spot. */
    val stillSince: Long?,
    /** True while they have a ride running. */
    val riding: Boolean,
    /** Their own number, if they added it, so friends can call them and SOS texts can reach them. */
    val phone: String? = null,
    /** The Convoy they have; null for one from before 0.23.0. */
    val version: String? = null,
    /** When they last opened it (0.23.0 and later). */
    val seen: Long = 0,
    /** About how far their tank still goes, in km, if they filled that in (0.25.0 and later). */
    val fuelKm: Int? = null,
    /** They have Convoy in front of them right now; null for one from before 0.26.0, which doesn't say. */
    val looking: Boolean? = null,
    /** For a doctor, and who to ring at home, if they filled that in (0.29.0 and later). */
    val medical: Medical? = null,
    /** Hears what friends say with hold to talk: 0.31.0 or later, and not turned off. */
    val talk: Boolean = false,
)

data class Place(
    val lat: Double,
    val lng: Double,
    val label: String,
    val by: String? = null,
    val byName: String? = null,
    val ts: Long = 0,
    /** Stops only: which one it is, and where it comes among them (lowest first). */
    val id: String = "",
    val order: Double = 0.0,
)

data class Halt(
    val id: String,
    val uid: String,
    val name: String,
    val reason: Reason,
    val lat: Double?,
    val lng: Double?,
    val ts: Long,
    val cancelled: Boolean,
    /** An SOS sent by crash detection, not by the rider. */
    val crash: Boolean = false,
) {
    /** Card title when a friend sent it. */
    fun headline(): String = if (crash) "$name may have crashed" else reason.headline(name)

    /** What friends hear. Versions before 0.11.0 don't know about crashes and say the SOS line instead. */
    fun spoken(): String = if (crash) "Emergency! $name may have crashed." else reason.spoken(name)

    /** Card title when you sent it. */
    fun mine(): String = if (crash) "Crash detected: SOS sent" else reason.mine()
}

enum class Reason(val label: String, val emoji: String) {
    HALT("Halt", "🛑"),
    FUEL("Fuel", "⛽"),
    BREAK("Break", "☕"),
    ISSUE("Issue", "🔧"),
    SOS("SOS", "🆘");

    fun spoken(name: String): String = when (this) {
        HALT -> "Halt! $name is calling a halt."
        FUEL -> "Halt! $name needs fuel."
        BREAK -> "Halt! $name wants a break."
        ISSUE -> "Halt! $name has a problem."
        SOS -> "Emergency! $name needs help now."
    }

    /** Card title when a friend calls it. */
    fun headline(name: String): String = when (this) {
        HALT -> "$name called a halt"
        FUEL -> "$name needs fuel"
        BREAK -> "$name wants a break"
        ISSUE -> "$name has a problem"
        SOS -> "SOS from $name"
    }

    /** Card title when you called it. */
    fun mine(): String = when (this) {
        HALT -> "You called a halt"
        FUEL -> "You asked for a fuel stop"
        BREAK -> "You asked for a break"
        ISSUE -> "You reported a problem"
        SOS -> "You sent an SOS"
    }

    companion object {
        fun of(name: String?): Reason = entries.firstOrNull { it.name == name } ?: HALT
    }
}

/**
 * A heads-up while riding: everyone hears it, nobody has to stop. Unlike a [Reason], there's no alarm,
 * no "got it" and nothing to cancel.
 */
enum class RoadCall(val label: String, private val phrase: String) {
    SLOW("Slow down", "slow down"),
    WAIT("Wait up", "wait for me"),
    ROAD("Bad road", "bad road"),
    POLICE("Police", "police");

    /** "Ravi: police." The distance is added by the caller, from where it was sent. */
    fun spoken(name: String) = "$name: $phrase."

    companion object {
        fun of(name: String?): RoadCall? = entries.firstOrNull { it.name == name }
    }
}

/** A [RoadCall] someone sent. [sentAt] is when they tapped it (server clock), [ts] when it reached the server. */
data class Call(
    val id: String,
    val uid: String,
    val name: String,
    val kind: RoadCall,
    val lat: Double?,
    val lng: Double?,
    val ts: Long,
    val sentAt: Long,
)

/** The label of a spot nobody has named yet; the pin dialog looks its name up. */
const val DROPPED_PIN = "Dropped pin"

enum class PlaceKind(val key: String, val label: String, val spoken: String) {
    DEST("dest", "Destination", "destination"),
    REGROUP("regroup", "Regroup", "regroup point"),
    /** One of several on the way: see [Route]. */
    STOP("stops", "Stop", "stop"),
}

/** Tunables for the automatic alerts. */
object Thresholds {
    /** A rider whose last fix is older than this is shown as "no signal" and ignored by alerts. */
    const val STALE_MS = 2 * 60_000L
    /** Moving less than this from a spot counts as standing still (absorbs GPS drift). */
    const val STILL_RADIUS_M = 50f
    /** Alert when someone has been stopped this long while you're riding. */
    const val STOPPED_ALERT_MS = 3 * 60_000L
    /** Alert when someone who was near you gets this far away... */
    const val GAP_ALERT_M = 2_000.0
    /** ...and re-arm that alert once they're back within this distance. */
    const val GAP_REARM_M = 1_000.0
    /** Halts older than this drop off the screen. */
    const val HALT_VISIBLE_MS = 15 * 60_000L
    /** ...but an SOS stays, with or without a ride, until it's cancelled or dismissed. At most this long. */
    const val SOS_VISIBLE_MS = 6 * 60 * 60_000L
    /** Road calls are announced only this soon after they were tapped: "slow down" from a dead zone 10 minutes ago is noise. */
    const val CALL_FRESH_MS = 2 * 60_000L
    /** ...and shown on the map this long. */
    const val CALL_VISIBLE_MS = 60_000L
}
