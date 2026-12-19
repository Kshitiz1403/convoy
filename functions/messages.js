/**
 * What Convoy pushes to a group's phones (the "group-{code}" topic). Plain functions, checked by
 * tools/test-functions.js; index.js reads the database and sends them.
 *
 * Data-only and high priority: the app builds the notification itself, even when it's closed. Versions that
 * don't know a type ignore it.
 */
const toGroup = (code, data, ttlMs) => ({
  topic: `group-${code}`,
  data,
  android: { priority: "high", ttl: ttlMs },
});

const HOUR = 60 * 60 * 1000;

/** Someone tapped Start ride: an invite. Null if [after] isn't a new start. */
function rideStarted(code, before, after) {
  if (!after || !after.startedAt || !after.by) return null;
  if (before && before.startedAt === after.startedAt) return null;
  return toGroup(code, {
    type: "ride_started",
    code,
    by: String(after.by),
    name: String(after.name || "A friend"),
    startedAt: String(after.startedAt),
  }, 2 * HOUR); // stale after 2 hours
}

/** "sent" for a new SOS, "cancelled" for one just taken back, null for anything else: halts, or no change. */
function sosChange(before, after) {
  if (!after || after.type !== "halt" || after.reason !== "SOS" || !after.uid || !after.ts) return null;
  if (!before) return after.cancelled === true ? null : "sent";
  return after.cancelled === true && before.cancelled !== true ? "cancelled" : null;
}

/**
 * An SOS, for the phones without a ride running (the others hear it from the database). [phone] is the number
 * they share with the group, if any, so a friend can call back straight from the notification.
 */
function sos(code, id, change, after, phone) {
  const data = {
    type: "sos",
    code,
    id,
    by: String(after.uid),
    name: String(after.name || "A friend"),
    ts: String(after.ts),
  };
  if (change === "cancelled") data.cancelled = "true";
  if (after.crash === true) data.crash = "true";
  if (typeof after.lat === "number" && typeof after.lng === "number") {
    data.lat = String(after.lat);
    data.lng = String(after.lng);
  }
  if (typeof phone === "string" && phone) data.phone = phone;
  return toGroup(code, data, 6 * HOUR); // a phone that was off still hears about it
}

module.exports = { rideStarted, sosChange, sos };
