package app.convoy

/** Something the ride service should do. Produced by [AlertEngine], carried out by [RideService]. */
sealed interface AlertAction {
    /** Loud: alarm tone and vibration, then speech, plus a notification. */
    data class Alarm(val spoken: String, val urgent: Boolean, val title: String, val text: String) : AlertAction

    /** Soft: a short chime, then speech, plus a notification. */
    data class Chime(val spoken: String, val title: String, val text: String) : AlertAction

    /** Speech only, optionally with a short buzz (feedback on something you did). */
    data class Say(val spoken: String, val vibrate: Boolean) : AlertAction

    /** Tell the group this phone received a halt. */
    data class Ack(val haltId: String) : AlertAction
}

/**
 * Decides when to alert the rider, given the group's state. Pure logic with no Android or
 * Firebase, so it's unit-tested; the service feeds it updates and performs what it returns.
 *
 * Each method remembers what it has already announced, so feeding the same state twice
 * produces nothing the second time.
 */
class AlertEngine(
    /** When this ride started, on the server clock. */
    private val startedAt: Long,
    /** Halt ids already reacted to; shared across rides so a restarted service doesn't repeat alerts. */
    private val handledHalts: MutableSet<String> = mutableSetOf(),
) {
    companion object {
        /** Halts sent shortly before the ride started still alert (e.g. you started late). */
        const val GRACE_MS = 2 * 60_000L
    }

    private val gapArmed = mutableMapOf<String, Boolean>()
    private val stopAnnounced = mutableMapOf<String, Long>()
    private val placeSeen = mutableMapOf<PlaceKind, Long>()
    private val acksAnnounced = mutableSetOf<String>()
    private val cancelAnnounced = mutableSetOf<String>()

    fun onHalts(halts: List<Halt>, myId: String?, me: Fix?, connected: Boolean): List<AlertAction> = buildList {
        for (h in halts.sortedBy { it.ts }) {
            val recent = h.ts >= startedAt - GRACE_MS
            if (handledHalts.add(h.id)) {
                if (!recent || h.cancelled) continue
                if (h.uid == myId) {
                    val queued = if (connected) "" else " No signal: it will go out when you're back online."
                    add(AlertAction.Say("${h.reason.label} call sent.$queued", vibrate = true))
                    continue
                }
                add(AlertAction.Ack(h.id))
                add(
                    AlertAction.Alarm(
                        spoken = "${h.spoken()} ${Geo.spoken(me, h.lat, h.lng)}".trim(),
                        urgent = h.reason == Reason.SOS,
                        title = if (h.crash) "${h.reason.emoji} ${h.headline()}" else "${h.reason.emoji} ${h.name}: ${h.reason.label}",
                        text = Geo.describe(me, h.lat, h.lng) ?: "Tap to open Convoy",
                    )
                )
            } else if (h.cancelled && recent && h.uid != myId && cancelAnnounced.add(h.id)) {
                add(AlertAction.Say("${h.name} cancelled the ${h.reason.label.lowercase()} call.", vibrate = true))
            }
        }
    }

    private val callsHandled = mutableSetOf<String>()

    /**
     * Road calls: a chime and the call, with how far away it was sent ("Ravi: police. 800 meters ahead
     * of you."). One that arrives late (sent from a dead zone a while ago) is dropped rather than
     * announced as if it were happening now.
     */
    fun onCalls(calls: List<Call>, myId: String?, me: Fix?, connected: Boolean, now: Long): List<AlertAction> = buildList {
        for (c in calls.sortedBy { it.ts }) {
            if (!callsHandled.add(c.id)) continue
            if (c.sentAt < startedAt || now - c.sentAt > Thresholds.CALL_FRESH_MS) continue
            if (c.uid == myId) {
                val queued = if (connected) "" else " No signal: it goes out if you're back online soon."
                add(AlertAction.Say("${c.kind.label} sent.$queued", vibrate = true))
                continue
            }
            add(
                AlertAction.Chime(
                    spoken = "${c.kind.spoken(c.name)} ${Geo.spoken(me, c.lat, c.lng)}".trim(),
                    title = "${c.name}: ${c.kind.label}",
                    text = Geo.describe(me, c.lat, c.lng) ?: "Tap to open Convoy",
                )
            )
        }
    }

    /** Tells the rider who called a halt as each friend's phone receives it. */
    fun onAcks(
        halts: List<Halt>,
        acks: Map<String, Map<String, Long>>,
        riders: Map<String, Rider>,
        myId: String?,
    ): List<AlertAction> = buildList {
        if (myId == null) return@buildList
        for (h in halts) {
            if (h.uid != myId || h.ts < startedAt - GRACE_MS) continue
            for (uid in acks[h.id]?.keys.orEmpty()) {
                if (uid == myId || !acksAnnounced.add("${h.id}/$uid")) continue
                add(AlertAction.Say("${riders[uid]?.name ?: "Someone"} got it.", vibrate = false))
            }
        }
    }

    /** A new destination or regroup point set by someone else during the ride. */
    fun onPlace(kind: PlaceKind, p: Place?, myId: String?, me: Fix?): List<AlertAction> {
        if (p == null) {
            placeSeen.remove(kind)
            return emptyList()
        }
        val previous = placeSeen.put(kind, p.ts)
        if (previous == p.ts || p.ts < startedAt || p.by == myId) return emptyList()
        val by = p.byName ?: "the group"
        return listOf(
            AlertAction.Chime(
                spoken = "New ${kind.spoken} from $by: ${p.label}. ${Geo.spoken(me, p.lat, p.lng)}".trim(),
                title = "New ${kind.spoken}: ${p.label}",
                text = "Set by $by. Open Convoy to navigate.",
            )
        )
    }

    /** Runs every few seconds: has anyone stopped for a while, or drifted far away? */
    fun checkRiders(riders: Map<String, Rider>, myId: String?, me: Fix?, now: Long): List<AlertAction> = buildList {
        if (me == null) return@buildList
        val iAmMoving = (me.speed ?: 0f) > 5f && now - me.time < 30_000
        for (r in riders.values) {
            if (r.uid == myId || !r.riding || r.lat == null || r.lng == null) continue
            if (now - r.ts > Thresholds.STALE_MS) continue
            val d = Geo.distanceM(me.lat, me.lng, r.lat, r.lng)

            // Only alert about a gap after they've been close, so a friend still on the way
            // to the meeting point doesn't set it off.
            if (d < Thresholds.GAP_REARM_M) {
                gapArmed[r.uid] = true
            } else if (d > Thresholds.GAP_ALERT_M && gapArmed[r.uid] == true) {
                gapArmed[r.uid] = false
                add(
                    AlertAction.Chime(
                        spoken = "${r.name} is ${Geo.spoken(me, r.lat, r.lng)}",
                        title = "${r.name} is far from you",
                        text = Geo.describe(me, r.lat, r.lng) ?: "",
                    )
                )
            }

            // Stopped while I'm still riding: maybe a breakdown or a fall. Once per stop.
            val since = r.stillSince
            if (since != null && iAmMoving && now - since > Thresholds.STOPPED_ALERT_MS &&
                stopAnnounced[r.uid] != since
            ) {
                stopAnnounced[r.uid] = since
                val mins = (now - since) / 60_000
                add(
                    AlertAction.Alarm(
                        spoken = "${r.name} has been stopped for $mins minutes, ${Geo.spoken(me, r.lat, r.lng)}",
                        urgent = false,
                        title = "${r.name} has stopped",
                        text = "$mins min · ${Geo.describe(me, r.lat, r.lng) ?: ""}",
                    )
                )
            }
        }
    }
}
