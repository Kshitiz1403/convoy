// Checks what the Cloud Functions push, and to whom. Nothing is sent to a phone:
//   node tools/test-functions.js                 the messages themselves
//   firebase emulators:exec --only database,functions --project demo-convoy "node tools/test-functions.js live"
//                                                also writes to a database on this PC as the app would; the functions
//                                                run here too, and print each PUSH they would have sent
const assert = require("node:assert/strict");
const { rideStarted, sosChange, sos } = require("../functions/messages");

let failed = 0;
const check = (what, f) => {
  try {
    f();
    console.log(`ok     ${what}`);
  } catch (e) {
    failed++;
    console.log(`FAILED ${what}\n       ${e.message.split("\n").join("\n       ")}`);
  }
};

const event = (more = {}) => ({ type: "halt", reason: "SOS", uid: "asha", name: "Asha", lat: 18.5, lng: 73.8, ts: 1000, ...more });

check("an SOS goes to the group, at once, for six hours", () => {
  const m = sos("K7QX2M", "e1", "sent", event(), "+919876500001");
  assert.equal(m.topic, "group-K7QX2M");
  assert.deepEqual(m.data, { type: "sos", code: "K7QX2M", id: "e1", by: "asha", name: "Asha", ts: "1000", lat: "18.5", lng: "73.8", phone: "+919876500001" });
  assert.deepEqual(m.android, { priority: "high", ttl: 6 * 3600 * 1000 });
});
check("...also without a place or a number, and from crash detection", () => {
  const m = sos("K7QX2M", "e1", "sent", event({ lat: undefined, lng: undefined, crash: true }), null);
  assert.deepEqual(m.data, { type: "sos", code: "K7QX2M", id: "e1", by: "asha", name: "Asha", ts: "1000", crash: "true" });
});
check("pushes carry text only, which is all Google's service takes", () => {
  for (const v of Object.values(sos("K7QX2M", "e1", "cancelled", event({ crash: true }), "1").data)) assert.equal(typeof v, "string");
});
check("a new SOS counts, once", () => {
  assert.equal(sosChange(null, event()), "sent");
  assert.equal(sosChange(event(), event()), null);
  assert.equal(sosChange(event(), event({ name: "x" })), null);
});
check("taking it back counts, once", () => {
  assert.equal(sosChange(event(), event({ cancelled: true })), "cancelled");
  assert.equal(sosChange(event({ cancelled: true }), event({ cancelled: true })), null);
  assert.equal(sosChange(null, event({ cancelled: true })), null);
});
check("halts, other things and removed ones don't", () => {
  for (const reason of ["HALT", "FUEL", "BREAK", "ISSUE", undefined]) assert.equal(sosChange(null, event({ reason })), null);
  assert.equal(sosChange(event(), null), null);
  assert.equal(sosChange(null, event({ type: "other" })), null);
  assert.equal(sosChange(null, event({ uid: undefined })), null);
});
check("a ride's start is still an invite", () => {
  assert.equal(rideStarted("K7QX2M", null, null), null);
  assert.equal(rideStarted("K7QX2M", { startedAt: 5, by: "asha" }, { startedAt: 5, by: "asha" }), null);
  assert.deepEqual(rideStarted("K7QX2M", { startedAt: 4 }, { startedAt: 5, by: "asha", name: "Asha" }), {
    topic: "group-K7QX2M",
    data: { type: "ride_started", code: "K7QX2M", by: "asha", name: "Asha", startedAt: "5" },
    android: { priority: "high", ttl: 2 * 3600 * 1000 },
  });
});

async function live() {
  const host = process.env.FIREBASE_DATABASE_EMULATOR_HOST || "127.0.0.1:9000";
  const write = async (path, body) => {
    const r = await fetch(`http://${host}/groups/LIVE22/${path}.json?ns=demo-convoy-default-rtdb`, {
      method: "PUT", headers: { Authorization: "Bearer owner" }, body: JSON.stringify(body),
    });
    if (!r.ok) throw new Error(`${path}: ${r.status}`);
  };
  await write("riders/asha", { name: "Asha", phone: "+919876500001" });
  await write("ride", { startedAt: 5, by: "asha", name: "Asha" });
  await write("events/halt", event({ reason: "HALT" }));
  await write("events/sos", event());
  await new Promise((r) => setTimeout(r, 8000)); // long enough to be sure it has gone out
  await write("events/sos/cancelled", true);
  // Taken back at once: no SOS may go out after "cancelled".
  await write("events/quick", event());
  await write("events/quick/cancelled", true);
  await write("acks/sos/ravi", 2000);
  await new Promise((r) => setTimeout(r, 10000)); // the functions run in their own time
}

(async () => {
  if (process.argv[2] === "live") await live();
  console.log(failed ? `${failed} failed` : "all good");
  process.exit(failed ? 1 : 0);
})();
