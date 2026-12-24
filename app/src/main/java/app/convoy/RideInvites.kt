package app.convoy

/**
 * "Kshitiz started a ride · Join". When you tap Start ride and nobody else is riding, the app
 * writes groups/{code}/ride; a Cloud Function (functions/index.js) pushes that to everyone in the
 * group, even with Convoy closed, and their phone shows an invite with a Join button.
 *
 * The decisions are pure functions here so they're unit-tested; the plumbing is in Ride,
 * RideService, ConvoyMessagingService and MainActivity.
 */
object RideInvites {
    const val TOPIC_PREFIX = "group-"
    const val TYPE_RIDE_STARTED = "ride_started"

    /** An invite that arrives later than this (phone was off, no signal) is stale: don't show it. */
    const val MAX_AGE_MS = 2 * 60 * 60_000L

    fun topic(code: String) = TOPIC_PREFIX + code

    /**
     * Should starting my ride invite the others? Only if nobody else is already riding: if they
     * are, they're out already, and a second invite would just be noise.
     */
    fun shouldAnnounce(riders: Map<String, Rider>, myId: String?, now: Long): Boolean =
        riders.values.none { it.uid != myId && it.riding && now - it.ts < Thresholds.STALE_MS }

    /** Should this phone show an invite that just arrived? */
    fun shouldShow(invite: Invite, myId: String?, myGroups: Collection<String>, iAmRiding: Boolean, now: Long): Boolean =
        invite.by != myId &&             // my own start comes back to me too
            invite.code in myGroups &&   // or I've left that group since
            !iAmRiding &&                // already out
            now - invite.startedAt < MAX_AGE_MS

    /** Parses the push message the Cloud Function sends; null if it isn't a ride invite. */
    fun parse(data: Map<String, String>): Invite? {
        if (data["type"] != TYPE_RIDE_STARTED) return null
        return Invite(
            code = data["code"] ?: return null,
            by = data["by"] ?: return null,
            name = data["name"]?.ifBlank { null } ?: "A friend",
            startedAt = data["startedAt"]?.toLongOrNull() ?: return null,
        )
    }
}

data class Invite(val code: String, val by: String, val name: String, val startedAt: Long)
