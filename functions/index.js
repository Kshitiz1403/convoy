/**
 * Convoy's only server code: pushes to phones whose Convoy isn't running. What the pushes say is in messages.js.
 *
 * - rideStarted: when the first rider taps Start ride, the app writes groups/{code}/ride; everyone in the group
 *   gets an invite with a Join button. The app ignores its own start and invites for groups it has left.
 * - sosSent: an SOS (and taking it back) reaches friends without a ride running too. Other halts don't: they're
 *   for whoever is on the road.
 */
const { onValueWritten } = require("firebase-functions/v2/database");
const { setGlobalOptions, logger } = require("firebase-functions/v2");
const { initializeApp } = require("firebase-admin/app");
const messages = require("./messages");

initializeApp();

/** On the PC (firebase emulators), for testing. */
const local = process.env.FUNCTIONS_EMULATOR === "true";

// Same region as the Realtime Database (Singapore); the emulators only know the default one. One instance is
// plenty for a few riders.
setGlobalOptions({ region: local ? "us-central1" : "asia-southeast1", maxInstances: 1 });

async function push(message) {
  // Nothing may reach real phones from there: it says what it would have sent instead.
  if (local) {
    console.log(`PUSH ${JSON.stringify(message)}`);
    return;
  }
  // Loaded here, not at the top: keeps cold starts and deploy-time analysis fast.
  const { getMessaging } = require("firebase-admin/messaging");
  await getMessaging().send(message);
}

exports.rideStarted = onValueWritten("/groups/{code}/ride", async (event) => {
  const { code } = event.params;
  const message = messages.rideStarted(code, event.data.before.val(), event.data.after.val());
  if (!message) return;
  await push(message);
  logger.info("ride invite sent", { code, by: message.data.by });
});

exports.sosSent = onValueWritten("/groups/{code}/events/{id}", async (event) => {
  const { code, id } = event.params;
  const after = event.data.after.val();
  const change = messages.sosChange(event.data.before.val(), after);
  if (!change) return;
  // Sent and taken back right away, or both from a patch without signal: these run side by side, so friends could hear
  // the siren after "cancelled". The one for the SOS looks again before it goes out.
  if (change === "sent") {
    const gone = await event.data.after.ref.child("cancelled").get().then((s) => s.val() === true).catch(() => false);
    if (gone) return;
  }
  // Worth having, not worth failing for.
  const phone = await event.data.after.ref.root.child(`groups/${code}/riders/${after.uid}/phone`).get()
    .then((s) => s.val()).catch(() => null);
  await push(messages.sos(code, id, change, after, phone));
  logger.info("SOS pushed", { code, change, by: after.uid }); // never the number or the place
});
