/**
 * Convoy's only server code. When the first rider taps Start ride, the app writes
 * groups/{code}/ride; this pushes "Kshitiz started a ride" to everyone in the group (the
 * "group-{code}" topic), so their phones show an invite with a Join button even if Convoy
 * is closed. The app ignores its own start and invites for groups it has left.
 */
const { onValueWritten } = require("firebase-functions/v2/database");
const { setGlobalOptions, logger } = require("firebase-functions/v2");
const { initializeApp } = require("firebase-admin/app");


initializeApp();

// Same region as the Realtime Database (Singapore). One instance is plenty for a few riders.
setGlobalOptions({ region: "asia-southeast1", maxInstances: 1 });

exports.rideStarted = onValueWritten("/groups/{code}/ride", async (event) => {
  const after = event.data.after.val();
  const before = event.data.before.val();
  if (!after || !after.startedAt || !after.by) return;
  if (before && before.startedAt === after.startedAt) return; // not a new start

  const code = event.params.code;
  // Loaded here, not at the top: keeps cold starts and deploy-time analysis fast.
  const { getMessaging } = require("firebase-admin/messaging");
  await getMessaging().send({
    topic: `group-${code}`,
    // Data-only and high priority: the app builds the notification itself, even when closed.
    data: {
      type: "ride_started",
      code,
      by: String(after.by),
      name: String(after.name || "A friend"),
      startedAt: String(after.startedAt),
    },
    android: { priority: "high", ttl: 2 * 60 * 60 * 1000 }, // stale after 2 hours
  });
  logger.info("ride invite sent", { code, by: after.by });
});
