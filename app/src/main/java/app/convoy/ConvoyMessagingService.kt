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
            myGroup = Ride.prefs.groupCode,
            iAmRiding = Ride.rideActive.value,
            now = Ride.now(),
        )
        Diag.log("ride invite from ${invite.name}: ${if (show) "shown" else "skipped"}")
        if (show) Notifs.showInvite(this, invite)
    }

    private fun onSos(push: SosPush) {
        val myId = FirebaseAuth.getInstance().currentUser?.uid
        val h = push.halt
        val show = SosPushes.shouldShow(push, myId, Ride.prefs.groupCode, Ride.rideActive.value, Ride.now())
        Diag.log("SOS pushed${if (h.cancelled) ", cancelled" else ""}: ${if (show) "shown" else "skipped"}")
        if (!show || myId == null) return
        if (h.cancelled) return Notifs.showSosCancelled(this, h)
        val number = push.phone?.let(FriendNumbers::dialable)
            ?: FriendNumbers.parse(Ride.prefs.friendNumbers)[h.uid]?.let { FriendNumbers.dialable(it.number) }
        // "Got it" only if this phone can make itself heard: whoever sent it counts on that.
        if (Notifs.showSos(this, h, number)) Ride.ackPushed(push.code, h.id, myId)
    }
    // No onNewToken: pushes go to a topic per group, so there's no per-phone token to keep track of.
}
