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
  await allowed("...with her bike's mileage", call("PATCH", G, "asha", ride("1_asha", "asha", { kmPerLitre: 37.5 })));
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
  // A trip is kept next to the name: with it if there's one, else with an empty one.
  const trip = { id: "1_ravi", name: "Ladakh", by: "Ravi", ts: NOW };
  const tag = (by) => ({ "1_asha/title/by": by, "1_asha/title/trip": trip, "1_asha/changedAt": NOW });
  await allowed("anyone in the group puts a ride in a trip", call("PATCH", `${G}/rides`, "ravi", tag("ravi")));
  await denied("not in someone else's name", call("PATCH", `${G}/rides`, "ravi", tag("asha")));
  await allowed("a new name leaves the trip", call("PATCH", `${G}/rides/1_asha`, "asha", { "title/text": "", "title/by": "asha", "title/ts": NOW, "changedAt": NOW }));
  check("   (the trip)", (await call("GET", `${G}/rides/1_asha/title/trip/name`, "asha")).json === "Ladakh");
  await denied("a trip can't make up a ride", call("PATCH", `${G}/rides`, "ravi", { "404_x/title": { text: "", by: "ravi", ts: 0, trip }, "404_x/changedAt": NOW }));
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

  // Another destination, or none: all in one go.
  const dest = (by) => ({ lat: 18.7, lng: 73.4, label: "Lonavala", by, byName: "Ravi", ts: NOW });
  await allowed("a destination by Asha", call("PUT", `${G}/dest`, "asha", dest("asha")));
  await allowed("a stop on the way there", call("PUT", `${G}/stops/s5`, "asha", stop("asha")));
  await allowed("...where she's been", call("PUT", `${G}/visits/s5/asha`, "asha", { at: 1, left: 2 }));
  await denied("a new trip in someone else's name changes nothing", call("PATCH", G, "ravi", { dest: dest("asha"), regroup: null, "stops/s5": null, "visits/s5": null }));
  check("   (the stop is still there)", (await call("GET", `${G}/stops/s5/label`, "ravi")).json === "Tea");
  await allowed("Ravi starts a new trip: his destination, and everything else gone", call("PATCH", G, "ravi", { dest: dest("ravi"), regroup: null, "stops/s5": null, "stops/s2": null, "visits/s5": null }));
  check("   (no stops, no visits)", (await call("GET", `${G}/stops`, "ravi")).json === null && (await call("GET", `${G}/visits`, "ravi")).json === null);
  check("   (his destination)", (await call("GET", `${G}/dest/by`, "asha")).json === "ravi");
  await allowed("anyone clears the route", call("PATCH", G, "asha", { dest: null, regroup: null, "visits/dest_1870000_7340000": null }));
  check("   (nothing left)", (await call("GET", `${G}/dest`, "ravi")).json === null);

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

  // A ride that family follows on a web page: whoever has the key reads it, without signing in. Only its rider writes.
  const KEY = "live/abcdefghijklmnopqrstuvwx";
  const soon = () => Date.now() + 12 * 3600 * 1000;
  const seen = (more = {}) => ({
    uid: "asha", name: "Asha", lat: 18.5, lng: 73.8, speed: 14.2, stillSince: 1, battery: 80, at: 1, until: soon(),
    dest: { label: "Lonavala", lat: 18.75, lng: 73.41 }, eta: 2, ...more,
  });
  await allowed("Asha makes a link for her family", call("PUT", KEY, "asha", { uid: "asha", name: "Asha", until: soon() }));
  await allowed("...and rides", call("PUT", KEY, "asha", seen()));
  check("family sees it without signing in", (await call("GET", KEY, null)).json?.lat === 18.5);
  await denied("nobody can list the links", call("GET", "live", null));
  await denied("...not even a rider", call("GET", "live", "asha"));
  check("a key that's wrong gives nothing", (await call("GET", "live/zzzzzzzzzzzzzzzzzzzzzzzz", null)).json === null);
  await denied("nobody writes without signing in", call("PUT", KEY, null, seen()));
  await denied("...or over someone else's", call("PUT", KEY, "ravi", seen({ uid: "ravi" })));
  await denied("...or in someone else's name", call("PUT", "live/bbbbbbbbbbbbbbbbbbbbbbbb", "ravi", seen()));
  await denied("...or takes it away", call("DELETE", KEY, "ravi"));
  await denied("a key that could be guessed isn't allowed", call("PUT", "live/asha", "asha", seen()));
  await denied("only what the page shows", call("PUT", KEY, "asha", seen({ group: "ABC234" })));
  await denied("...and numbers where they belong", call("PUT", KEY, "asha", seen({ lat: "<b>" })));
  await denied("it can't be kept open for days", call("PUT", KEY, "asha", seen({ until: Date.now() + 3 * 86400 * 1000 })));
  await allowed("the ride is over", call("PUT", KEY, "asha", { uid: "asha", name: "Asha", ended: 5, until: soon() }));
  check("   (and no longer where)", (await call("GET", KEY, null)).json?.lat === undefined);
  await allowed("a ride nobody ended", call("PUT", KEY, "asha", seen({ until: Date.now() - 1000 })));
  await denied("...can't be seen for good", call("GET", KEY, null));
  await allowed("Asha switches it off", call("DELETE", KEY, "asha"));
  check("   (gone)", (await call("GET", KEY, null)).json === null);

  // The group's lasting link: everyone who rides, each phone its own part. The code stays out of reach.
  const E = "abcdefghijklmnopqrstuvEE", F = `follow/${E}`;
  const family = (by, more = {}) => ({ key: E, by, byName: "Asha", ts: NOW, ...more });
  await allowed("   (Asha and Ravi are in the group)", call("PATCH", `${G}/riders/asha`, "asha", { name: "Asha" }));
  await denied("a link for a group you're not in", call("PUT", `followOf/${E}`, "stranger", "ABC234"));
  await denied("...or that doesn't exist", call("PUT", `followOf/${E}`, "asha", "NOPE22"));
  await denied("a link that isn't known can't be the group's", call("PUT", `${G}/family`, "asha", family("asha")));
  await allowed("Asha makes one for the group", call("PUT", `followOf/${E}`, "asha", "ABC234"));
  await allowed("...and tells the group", call("PUT", `${G}/family`, "asha", family("asha")));
  await denied("nobody can point it at another group", call("PUT", `followOf/${E}`, "asha", "ABC234"));
  await denied("nobody can read which group it is", call("GET", `followOf/${E}`, "asha"));
  await denied("...nor all of them", call("GET", "followOf", null));
  check("nobody has ridden yet", (await call("GET", F, null)).ok);
  await allowed("Asha's phone adds her", call("PUT", `${F}/riders/asha`, "asha", seen()));
  await allowed("...and Ravi's adds him", call("PUT", `${F}/riders/ravi`, "ravi", seen({ uid: "ravi", name: "Ravi" })));
  const all = (await call("GET", F, null)).json;
  check("family sees both without signing in", all?.riders?.asha?.lat === 18.5 && all?.riders?.ravi?.name === "Ravi");
  check("...and not the group code", !JSON.stringify(all).includes("ABC234"));
  await denied("...which gives them no way into the group", call("GET", G, null));
  await denied("nobody can list the links", call("GET", "follow", "asha"));
  await denied("nobody adds someone else", call("PUT", `${F}/riders/ravi`, "asha", seen({ uid: "ravi" })));
  await denied("...or themselves, from outside the group", call("PUT", `${F}/riders/stranger`, "stranger", seen({ uid: "stranger" })));
  await denied("only what the page shows", call("PUT", `${F}/riders/asha`, "asha", seen({ phone: "98765" })));
  await denied("...and nothing next to the riders", call("PUT", `${F}/note`, "asha", "x"));
  await denied("nobody from outside stops it", call("DELETE", `${G}/family`, "stranger"));
  await denied("...or empties it", call("DELETE", F, "stranger"));
  await allowed("anyone in the group stops it: first what it showed", call("DELETE", F, "ravi"));
  await allowed("...then the link", call("DELETE", `${G}/family`, "ravi"));
  await denied("nobody sees anything any more", call("GET", F, null));
  await denied("...and no phone adds to it", call("PUT", `${F}/riders/asha`, "asha", seen()));
  await denied("...nor does it come back by itself under another name", call("PUT", `${G}/family`, "stranger", family("stranger")));

  // Hold to talk: what someone said, until their own phone takes it off again.
  const said = (uid, more = {}) => ({ uid, name: "Asha", ts: NOW, sentAt: 1, ms: 7300, audio: "AAAA", ...more });
  await allowed("Asha says something", call("PUT", `${G}/talk/t1`, "asha", said("asha")));
  check("   (Ravi hears it)", (await call("GET", `${G}/talk/t1/audio`, "ravi")).json === "AAAA");
  await denied("nobody says it in someone else's name", call("PUT", `${G}/talk/t2`, "ravi", said("asha")));
  await denied("...or from outside the group", call("PUT", `${G}/talk/t2`, "stranger", said("stranger")));
  await denied("...or changes it", call("PUT", `${G}/talk/t1`, "asha", said("asha", { audio: "BBBB" })));
  await denied("...or takes someone else's off", call("DELETE", `${G}/talk/t1`, "ravi"));
  await denied("it's twenty seconds, not a podcast", call("PUT", `${G}/talk/t3`, "asha", said("asha", { audio: "A".repeat(200001) })));
  await denied("the time can't be made up", call("PUT", `${G}/talk/t3`, "asha", said("asha", { ts: 5 })));
  await denied("nothing next to it", call("PUT", `${G}/talk/t3`, "asha", said("asha", { lat: 1 })));
  await denied("nobody hears it without signing in", call("GET", `${G}/talk`, null));
  await allowed("Asha's phone takes it off", call("DELETE", `${G}/talk/t1`, "asha"));

  console.log(failed ? `${failed} failed` : "all good");
  process.exit(failed ? 1 : 0);
})();
