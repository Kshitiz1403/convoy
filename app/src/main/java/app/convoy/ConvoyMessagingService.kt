package app.convoy

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

/**
 * Receives pushes from the Cloud Function, even when Convoy isn't running (Android starts the app
 * for it). The only message today is a ride invite: "Kshitiz started a ride · Join".
 */
class ConvoyMessagingService : FirebaseMessagingService() {
    override fun onMessageReceived(message: RemoteMessage) {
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
    // No onNewToken: invites go to a topic per group, so there's no per-phone token to keep track of.
}
