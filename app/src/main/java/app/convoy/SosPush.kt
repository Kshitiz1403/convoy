package app.convoy

/**
 * A friend's SOS on a phone without a ride running. A ride hears about it from the database ([AlertEngine]);
 * without one Convoy is usually closed, so a Cloud Function (functions/index.js) pushes it, and the phone shows a
 * notification that sounds like an alarm ([Notifs.showSos]).
 *
 * The decisions are pure functions here so they're unit-tested; the plumbing is in ConvoyMessagingService.
 */
data class SosPush(
    val code: String,
    val halt: Halt,
    /** The number they share with the group, to call them back on. */
    val phone: String?,
)

object SosPushes {
    const val TYPE = "sos"

    /** Parses the push message the Cloud Function sends; null if it isn't an SOS. */
    fun parse(data: Map<String, String>): SosPush? {
        if (data["type"] != TYPE) return null
        val halt = Halt(
            id = data["id"]?.ifBlank { null } ?: return null,
            uid = data["by"] ?: return null,
            name = data["name"]?.ifBlank { null } ?: "A friend",
            reason = Reason.SOS,
            lat = data["lat"]?.toDoubleOrNull(),
            lng = data["lng"]?.toDoubleOrNull(),
            ts = data["ts"]?.toLongOrNull() ?: return null,
            cancelled = data["cancelled"] == "true",
            crash = data["crash"] == "true",
        )
        return SosPush(data["code"] ?: return null, halt, data["phone"])
    }

    /** Is it for this phone? Also asked for one that's been cancelled, so nobody sets out for nothing. */
    fun shouldShow(push: SosPush, myId: String?, myGroup: String?, iAmRiding: Boolean, now: Long): Boolean =
        push.halt.uid != myId &&         // my own comes back to me too
            push.code == myGroup &&      // left that group since
            !iAmRiding &&                // the ride has sounded the alarm already
            now - push.halt.ts < Thresholds.SOS_VISIBLE_MS
}
