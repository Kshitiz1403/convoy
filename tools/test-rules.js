// Checks database.rules.json against a database running on this PC (nothing touches the real one):
//   firebase emulators:exec --only database --project demo-convoy "node tools/test-rules.js"
const HOST = process.env.FIREBASE_DATABASE_EMULATOR_HOST || "127.0.0.1:9000";
const NS = "demo-convoy-default-rtdb";
const NOW = { ".sv": "timestamp" };

/** The emulator accepts unsigned sign-ins; the real database doesn't. */
const token = (uid) => {
  const part = (o) => Buffer.from(JSON.stringify(o)).toString("base64url");
  return `${part({ alg: "none" })}.${part({ sub: uid, user_id: uid, iat: 1, firebase: { sign_in_provider: "anonymous" } })}.`;
};
const call = async (method, path, uid, body) => {
  const auth = uid ? `&auth=${token(uid)}` : "";
  const r = await fetch(`http://${HOST}/${path}.json?ns=${NS}${auth}`, { method, body: body === undefined ? undefined : JSON.stringify(body) });
  return { ok: r.ok, status: r.status, json: await r.json().catch(() => null) };
};

let failed = 0;
const check = (what, pass) => {
  if (!pass) failed++;
  console.log(`${pass ? "ok    " : "FAILED"} ${what}`);
};
const allowed = async (what, p) => check(what, (await p).ok);
const denied = async (what, p) => check(what, (await p).status === 401);

const G = "groups/ABC234";
/** A ride as the app sends it: field by field, with its trail, in one go. */
const ride = (id, uid, more = {}) => {
  const fields = { uid, name: "Asha", startedAt: 1, endedAt: 2, distanceM: 15400, shape: "_p~iF", changedAt: NOW, ...more };
  return {
    ...Object.fromEntries(Object.entries(fields).map(([k, v]) => [`rides/${id}/${k}`, v])),
    [`trails/${id}`]: { uid, path: "_p~iF~ps|U" },
  };
};
const title = (text, by) => ({ "title": { text, by, ts: NOW }, "changedAt": NOW });

(async () => {
  await allowed("a group is created", call("PUT", `${G}/meta`, "asha", { createdAt: NOW, createdBy: "asha" }));

  await allowed("Asha saves her ride and trail", call("PATCH", G, "asha", ride("1_asha", "asha")));
  await allowed("...again, after a lost answer", call("PATCH", G, "asha", ride("1_asha", "asha")));
  await allowed("Ravi saves his", call("PATCH", G, "ravi", ride("3_ravi", "ravi", { name: "Ravi" })));
  await denied("nobody saves a ride in someone else's name", call("PATCH", G, "ravi", ride("9_x", "asha")));
  await denied("nobody overwrites someone else's ride", call("PATCH", G, "ravi", ride("1_asha", "ravi")));
  await denied("...or their trail", call("PUT", `${G}/trails/1_asha`, "ravi", { uid: "ravi", path: "x" }));
  await denied("...or their numbers", call("PUT", `${G}/rides/1_asha/distanceM`, "ravi", 1));
  await denied("nothing without signing in", call("PATCH", G, null, ride("5_asha", "asha")));
  await denied("no rides for a group that doesn't exist", call("PATCH", "groups/NOPE22", "asha", ride("1_asha", "asha")));
  await denied("a ride needs its numbers", call("PUT", `${G}/rides/7_asha`, "asha", { uid: "asha", name: "Asha", changedAt: NOW }));
  await denied("a trail has a size limit", call("PUT", `${G}/trails/8_asha`, "asha", { uid: "asha", path: "x".repeat(1000001) }));

  await allowed("anyone in the group renames a ride", call("PATCH", `${G}/rides/1_asha`, "ravi", title("Monsoon run", "ravi")));
  await allowed("...back to Convoy's own name", call("PATCH", `${G}/rides/1_asha`, "asha", title("", "asha")));
  await denied("not in someone else's name", call("PATCH", `${G}/rides/1_asha`, "ravi", title("x", "asha")));
  await denied("not to an endless name", call("PATCH", `${G}/rides/1_asha`, "ravi", title("x".repeat(61), "ravi")));
  await denied("not a ride that isn't there", call("PATCH", `${G}/rides/404_x`, "ravi", title("x", "ravi")));
  await denied("the change time can't be made up", call("PUT", `${G}/rides/1_asha/changedAt`, "ravi", 99));
  await allowed("saving again keeps the new name", call("PATCH", `${G}/rides/1_asha`, "ravi", title("Monsoon run", "ravi")));
  await allowed("   (saving)", call("PATCH", G, "asha", ride("1_asha", "asha")));
  check("   (the name)", (await call("GET", `${G}/rides/1_asha/title/text`, "asha")).json === "Monsoon run");

  const odo = (more) => ({ ...more, changedAt: NOW });
  await allowed("Asha adds her odometer readings to a saved ride", call("PATCH", `${G}/rides/1_asha`, "asha", odo({ odoStart: 24318, odoEnd: 24401 })));
  await allowed("...changes one and takes the other away", call("PATCH", `${G}/rides/1_asha`, "asha", odo({ odoStart: 24320, odoEnd: null })));
  check("   (the readings)", (await call("GET", `${G}/rides/1_asha/odoStart`, "asha")).json === 24320);
  check("   (the name is still there)", (await call("GET", `${G}/rides/1_asha/title/text`, "asha")).json === "Monsoon run");
  await denied("nobody changes someone else's", call("PATCH", `${G}/rides/1_asha`, "ravi", odo({ odoStart: 1 })));
  await allowed("a ride is saved with one", call("PATCH", G, "ravi", ride("4_ravi", "ravi", { name: "Ravi", odoStart: 7000 })));

  await denied("nobody deletes a ride, not even their own", call("DELETE", `${G}/rides/1_asha`, "asha"));
  await denied("...or a trail", call("DELETE", `${G}/trails/1_asha`, "asha"));
  await denied("...or the name of someone else's", call("DELETE", `${G}/rides/1_asha/title`, "ravi"));

  const since = await call("GET", `${G}/rides`, "meera");
  check("a friend with the code sees all rides", Object.keys(since.json || {}).length === 3);
  check("...and a trail", (await call("GET", `${G}/trails/3_ravi/path`, "meera")).json === "_p~iF~ps|U");
  await denied("nobody can list the groups", call("GET", "groups", "meera"));
  await denied("rides can't be read without signing in", call("GET", `${G}/rides`, null));

  const stop = (by, more = {}) => ({ lat: 18.5, lng: 73.8, label: "Tea", by, byName: "Asha", ts: NOW, order: 1, ...more });
  await allowed("Asha adds a stop", call("PUT", `${G}/stops/s1`, "asha", stop("asha")));
  await allowed("...and another", call("PUT", `${G}/stops/s2`, "asha", stop("asha", { order: 2 })));
  await denied("nobody adds one in someone else's name", call("PUT", `${G}/stops/s3`, "ravi", stop("asha")));
  await denied("...or changes where it is", call("PUT", `${G}/stops/s1`, "ravi", stop("ravi", { lat: 0 })));
  await denied("......not even that alone", call("PUT", `${G}/stops/s1/lat`, "ravi", 0));
  await denied("a stop needs a place", call("PUT", `${G}/stops/s3`, "asha", { label: "Tea", by: "asha", order: 1 }));
  await denied("...and a group", call("PUT", "groups/NOPE22/stops/s1", "asha", stop("asha")));
  await denied("...and signing in", call("PUT", `${G}/stops/s3`, null, stop("asha")));
  await allowed("anyone puts the stops in another order", call("PATCH", G, "ravi", { "stops/s1/order": 2, "stops/s2/order": 1 }));
  check("   (the order)", (await call("GET", `${G}/stops/s1/order`, "asha")).json === 2);
  await denied("not one that's gone", call("PATCH", G, "ravi", { "stops/s1/order": 1, "stops/gone/order": 2 }));
  await denied("not to something that isn't a number", call("PUT", `${G}/stops/s1/order`, "ravi", "first"));

  await allowed("Ravi gets to a stop", call("PUT", `${G}/visits/s1/ravi`, "ravi", { at: 1000 }));
  await allowed("...and leaves", call("PUT", `${G}/visits/s1/ravi`, "ravi", { at: 1000, left: 2000 }));
  await allowed("Asha skips it", call("PUT", `${G}/visits/s1/asha`, "asha", { left: 1500 }));
  await allowed("...or not", call("DELETE", `${G}/visits/s1/asha`, "asha"));
  await denied("not for someone else", call("PUT", `${G}/visits/s1/ravi`, "asha", { left: 1 }));
  await denied("only times", call("PUT", `${G}/visits/s1/asha`, "asha", { at: "noon" }));
  await denied("...and nothing else", call("PUT", `${G}/visits/s1/asha`, "asha", { at: 1, note: "x" }));
  await allowed("anyone removes a stop, with its visits", call("PATCH", G, "asha", { "stops/s1": null, "visits/s1": null }));
  check("   (both gone)", (await call("GET", `${G}/visits/s1`, "asha")).json === null && (await call("GET", `${G}/stops/s1`, "asha")).json === null);
  await allowed("...also one a friend removed just before", call("PATCH", G, "ravi", { "stops/s1": null, "visits/s1": null }));

  // What was there before still works.
  await allowed("a position", call("PUT", `${G}/riders/ravi`, "ravi", { name: "Ravi", riding: true }));
  await denied("...not someone else's", call("PUT", `${G}/riders/asha`, "ravi", { name: "Ravi" }));
  await allowed("a halt", call("PUT", `${G}/events/e1`, "ravi", { uid: "ravi", ts: NOW }));
  await allowed("a destination", call("PUT", `${G}/dest`, "ravi", { by: "ravi", lat: 1, lng: 1 }));
  await allowed("...removed", call("DELETE", `${G}/dest`, "asha"));

  // Who uses what: written by each phone for itself, read by none.
  const U = "usage/2026-12-18";
  const used = (more = {}) => ({ name: "Asha", version: "0.27.0", at: NOW, counts: { opens: 3, gSearch: 12 }, ...more });
  await allowed("Asha's phone sends her counts", call("PUT", `${U}/asha`, "asha", used()));
  await allowed("...and the day's new total later", call("PUT", `${U}/asha`, "asha", used({ counts: { opens: 4, gSearch: 12 } })));
  await allowed("...without being in a group", call("PUT", `${U}/nobody`, "nobody", used()));
  await denied("nobody sends someone else's", call("PUT", `${U}/asha`, "ravi", used()));
  await denied("nothing without signing in", call("PUT", `${U}/asha`, null, used()));
  await denied("nobody reads a friend's", call("GET", `${U}/asha`, "ravi"));
  await denied("...or everyone's", call("GET", "usage", "asha"));
  await denied("...or takes theirs away", call("DELETE", `${U}/asha`, "asha"));
  await denied("only numbers", call("PUT", `${U}/asha`, "asha", used({ counts: { gSearch: "petrol pump" } })));
  await denied("...with a sensible size", call("PUT", `${U}/asha`, "asha", used({ counts: { opens: 1e9 } })));
  await denied("...and nothing next to them", call("PUT", `${U}/asha`, "asha", used({ lat: 18.5 })));
  await denied("only under a day", call("PUT", "usage/everything/asha", "asha", used()));

  console.log(failed ? `${failed} failed` : "all good");
  process.exit(failed ? 1 : 0);
})();
