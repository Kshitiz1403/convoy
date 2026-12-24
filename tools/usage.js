// Who uses what in Convoy, from the counts each phone sends (see Usage.kt). Only reads; needs the project owner's Google sign-in.
//   tools\usage.cmd          the last 30 days
//   tools\usage.cmd 7        the last 7
const { execSync } = require("child_process");
const fs = require("fs");
const path = require("path");

/** The daily limits set on the Google key, which everyone shares (README, "Cap daily use"). */
const LIMITS = { gSearch: 330, gPlace: 330, gPin: 330, gTime: 225 };
const num = (v) => Number(v) || 0;

/** days: {"2026-12-18": {uid: {name, version, counts}}} -> one entry per Convoy ID, whatever the names. */
function people(days) {
  const all = new Map();
  for (const day of Object.keys(days).sort()) {
    for (const [uid, d] of Object.entries(days[day] || {})) {
      const p = all.get(uid) || { uid, days: 0, total: {} };
      p.name = String(d.name || "?");
      p.version = String(d.version || "?");
      p.last = day;
      p.days++;
      for (const [k, v] of Object.entries(d.counts || {})) p.total[k] = num(p.total[k]) + num(v);
      all.set(uid, p);
    }
  }
  return [...all.values()];
}

/** The day with the most of [key] by everyone together. */
function busiest(days, key) {
  return Object.entries(days).map(([day, by]) => [day, Object.values(by || {}).reduce((n, d) => n + num((d.counts || {})[key]), 0)])
    .reduce((a, b) => (b[1] > a[1] ? b : a), ["", 0]);
}

function table(head, rows) {
  const text = [head, ...rows].map((r) => r.map(String));
  const width = head.map((_, i) => Math.max(...text.map((r) => r[i].length)));
  const line = (r) => r.map((c, i) => (i < 2 ? c.padEnd(width[i]) : c.padStart(width[i]))).join("  ").trimEnd();
  return [line(text[0]), width.map((w) => "-".repeat(w)).join("  "), ...text.slice(1).map(line)].join("\n");
}

function report(days) {
  const all = people(days);
  if (!all.length) return "No counts yet. Phones send them from Convoy 0.27.0, a moment after it's opened and no ride is running.";
  // Enough of each ID to tell everyone apart.
  let n = 6;
  while (n < 28 && new Set(all.map((p) => p.uid.slice(0, n))).size < all.length) n++;
  const rows = (sortBy, cells) => [...all].sort((a, b) => num(b.total[sortBy]) - num(a.total[sortBy]) || (a.uid < b.uid ? -1 : 1))
    .map((p) => [p.name, p.uid.slice(0, n), ...cells(p, (k) => num(p.total[k]))]);
  const google = Object.keys(LIMITS);
  const sums = google.map((k) => all.reduce((t, p) => t + num(p.total[k]), 0));
  const peaks = google.map((k) => busiest(days, k));
  return [
    "USING THE APP",
    table(["Name", "ID", "Version", "Last seen", "Days", "Opens", "Rides", "Hours", "Km", "Halts", "SOS", "Road calls"],
      rows("opens", (p, t) => [p.version, p.last, p.days, t("opens"), t("rides"), (t("rideMin") / 60).toFixed(1), t("rideKm"), t("halts"), t("sos"), t("calls")])),
    "",
    "FEATURES (the last three: rides begun with that switch on)",
    table(["Name", "ID", "Places set", "Navigate", "Past rides", "Fuel", "Odometer", "Phone calls", "Group switches", "Intercom halts", "Crash det.", "Intercom", "Save battery"],
      rows("opens", (p, t) => ["placesSet", "navigate", "pastRides", "fuel", "odometer", "phoneCalls", "groupSwitches", "intercomHalts", "ridesCrashOn", "ridesIntercomOn", "ridesSaverOn"].map(t))),
    "",
    "GOOGLE LOOKUPS (shared daily limits; OpenStreetMap ones are free and not counted)",
    table(["Name", "ID", "Searches", "Places picked", "Pin names", "Arrival times"], [
      ...rows("gTime", (p, t) => google.map((k, i) => t(k) + (sums[i] ? ` (${Math.round((100 * t(k)) / sums[i])}%)` : ""))),
      ["Everyone", "", ...sums],
      ["Busiest day", "", ...peaks.map(([day, most]) => (most ? `${most} on ${day.slice(5)}` : "-"))],
      ["Limit a day", "", ...google.map((k) => LIMITS[k])],
    ]),
  ].join("\n");
}

function signIn() {
  const own = path.join(process.env.USERPROFILE || process.env.HOME || "", "android-dev", "google-cloud-sdk", "bin", "gcloud.cmd");
  const gcloud = process.env.GCLOUD || (fs.existsSync(own) ? own : "gcloud");
  return execSync(`"${gcloud}" auth application-default print-access-token`, { stdio: ["ignore", "pipe", "ignore"] }).toString().trim();
}

async function main() {
  const count = Math.min(Math.max(parseInt(process.argv[2] || "30", 10) || 30, 1), 366);
  const root = path.join(__dirname, "..");
  const project = JSON.parse(fs.readFileSync(path.join(root, ".firebaserc"), "utf8")).projects.default;
  const local = process.env.FIREBASE_DATABASE_EMULATOR_HOST; // a database on this PC, for trying this out
  const base = local ? `http://${local}` : process.env.DATABASE_URL || `https://${project}-default-rtdb.asia-southeast1.firebasedatabase.app`;
  const ns = local ? "?ns=demo-convoy-default-rtdb" : "";
  const headers = { Authorization: `Bearer ${local ? "owner" : signIn()}`, ...(local ? {} : { "x-goog-user-project": project }) };
  const names = [];
  for (let i = count - 1; i >= -1; i--) { // tomorrow too: it may be that already where a phone is
    const d = new Date(Date.now() - i * 86400000);
    names.push(`${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")}`);
  }
  const days = {};
  // A day at a time, ten at once: never the whole history in one answer.
  for (let i = 0; i < names.length; i += 10) {
    await Promise.all(names.slice(i, i + 10).map(async (day) => {
      const r = await fetch(`${base}/usage/${day}.json${ns}`, { headers });
      if (!r.ok) throw new Error(`the database answered ${r.status} for ${day}`);
      const got = await r.json();
      if (got) days[day] = got;
    }));
  }
  console.log(`Convoy, ${names[0]} to ${names[names.length - 2]}\n\n${report(days)}`);
}

if (require.main === module) main().catch((e) => { console.error(`Couldn't get the counts: ${e.message}`); process.exit(1); });
module.exports = { people, report };
