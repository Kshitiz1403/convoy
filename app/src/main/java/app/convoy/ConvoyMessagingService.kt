package app.convoy

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

/**
 * Receives pushes from the Cloud Function, even when Convoy isn't running (Android starts the app
 * for it): a ride invite ("Asha started a ride", with Join), or a friend's SOS.
 */
class ConvoyMessagingService : FirebaseMessagingService() {
    override fun onMessageReceived(message: RemoteMessage) {
        SosPushes.parse(message.data)?.let { return onSos(it) }
        val invite = RideInvites.parse(message.data) ?: return
        val show = RideInvites.shouldShow(
            invite,
            myId = FirebaseAuth.getInstance().currentUser?.uid,
            myGroups = Ride.prefs.groups.map { it.code },
            iAmRiding = Ride.rideActive.value,
            now = Ride.now(),
        )
        Diag.log("ride invite from ${invite.name}: ${if (show) "shown" else "skipped"}")
        if (show) Notifs.showInvite(this, invite, group(invite.code, invite.name))
    }

    /** What to call the group a push is from. Null if I'm only in that one. */
    private fun group(code: String, sender: String): String? = Ride.prefs.groups.takeIf { it.size > 1 }?.firstOrNull { it.code == code }?.let { Groups.from(it, sender) }

    private fun onSos(push: SosPush) {
        val myId = FirebaseAuth.getInstance().currentUser?.uid
        val h = push.halt
        val riding = Ride.rideActive.value
        val show = SosPushes.shouldShow(push, myId, Ride.prefs.groups.map { it.code }, Ride.prefs.groupCode.takeIf { riding }, Ride.now())
        Diag.log("SOS pushed${if (h.cancelled) ", cancelled" else ""}: ${if (show) "shown" else "skipped"}")
        if (!show || myId == null) return
        // Riding with another group: said in the helmet, like everything else on a ride.
        val say = if (riding) ({ Ride.sosElsewhere.tryEmit(h); Unit }) else null
        if (h.cancelled) {
            say?.invoke()
            return Notifs.showSosCancelled(this, h)
        }
        val number = push.phone?.let(FriendNumbers::dialable)
            ?: FriendNumbers.parse(Ride.prefs.friendNumbers)[h.uid]?.let { FriendNumbers.dialable(it.number) }
        // "Got it" only if this phone can make itself heard: whoever sent it counts on that.
        if (Notifs.showSos(this, h, number, push.code, group(push.code, h.name), say)) Ride.ackPushed(push.code, h.id, myId)
    }
    // No onNewToken: pushes go to a topic per group, so there's no per-phone token to keep track of.
}
