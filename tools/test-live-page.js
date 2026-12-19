// Checks what hosting/live.html tells a rider's family, without a browser or the database:
//   node tools/test-live-page.js
const assert = require("node:assert/strict");
const fs = require("fs");
const path = require("path");
const vm = require("vm");

const html = fs.readFileSync(path.join(__dirname, "../hosting/live.html"), "utf8");
const script = html.match(/<script>\r?\n([\s\S]*?)<\/script>/)[1];

/** The page with a given address, in a pretend browser. [answer]: what the database says, as [status, JSON]. */
function open(hash, answer = [200, null]) {
  const elements = {};
  const element = () => ({
    textContent: "", className: "", style: {}, setAttribute() {}, append(...c) { this.children.push(...c); }, children: [], classList: { on: new Set(), toggle(c, v) { v ? this.on.add(c) : this.on.delete(c); }, add(c) { this.on.add(c); }, remove(c) { this.on.delete(c); }, contains(c) { return this.on.has(c); } },
    replaceChildren(...c) { this.children = c; },
  });
  const asked = [], streams = [];
  const page = {
    location: { hash }, window: {}, console, URL, Math, Date, JSON, Number, Boolean, setInterval() {}, setTimeout() { return 1; }, clearTimeout() {},
    document: { title: "", body: element(), hidden: false, getElementById: (id) => (elements[id] ??= element()), createElement: element, addEventListener() {} },
    fetch: async (url) => { asked.push(url); return { status: answer[0], ok: answer[0] < 300, json: async () => answer[1] }; },
    EventSource: class { constructor(url) { this.on = {}; streams.push(this); this.url = url; } addEventListener(k, f) { this.on[k] = f; } close() { this.closed = true; } },
  };
  page.EventSource.CLOSED = 2;
  vm.createContext(page);
  vm.runInContext(`${script}\n;globalThis.words = words; globalThis.groupWords = groupWords;`, page);
  return { page, elements, asked, streams, says: () => [elements.title.textContent, elements.sub.textContent, ...(elements.facts?.children ?? []).map((c) => c.textContent)] };
}

let failed = 0;
const check = async (what, f) => {
  try { await f(); console.log(`ok     ${what}`); } catch (e) { failed++; console.log(`FAILED ${what}\n       ${e.message.split("\n").join("\n       ")}`); }
};
const settle = () => new Promise((r) => setTimeout(r, 5));

const KEY = "#abcdefghijklmnopqrstuvwx";
const MIN = 60000;
const NOW = new Date(2026, 11, 19, 17, 0).getTime();
const ride = (more = {}) => ({ uid: "u", name: "Asha", lat: 18.5, lng: 73.8, speed: 14, stillSince: NOW - 5000, battery: 80, at: NOW - 4000, until: NOW + 1e7, ...more });
const { words } = open(KEY).page;
const text = (r, now = NOW) => { const w = words(r, now); return [w.title, w.sub, ...w.facts.map((f) => f.text)].join(" | "); };

(async () => {
  await check("riding", () => assert.equal(text(ride()), "Asha is riding | 50 km/h · updated just now"));
  await check("with a destination and when they get there", () => {
    const t = text(ride({ dest: { label: "Lonavala", lat: 18.75, lng: 73.41 }, eta: new Date(2026, 11, 19, 18, 12).getTime() }));
    assert.match(t, /On the way to Lonavala: 50 km to go in a straight line, there around 6:12.PM/i);
  });
  await check("...but no arrival time that's past", () => assert.doesNotMatch(text(ride({ dest: { label: "X", lat: 18.75, lng: 73.41 }, eta: NOW - 1 })), /there around/));
  await check("...nor one days away, worked out from somewhere else", () => assert.doesNotMatch(text(ride({ dest: { label: "X", lat: 18.75, lng: 73.41 }, eta: NOW + 8 * 24 * 60 * MIN })), /there around/));
  await check("at the destination", () => assert.match(text(ride({ dest: { label: "Lonavala", lat: 18.5, lng: 73.8 } })), /\| At Lonavala$/));
  await check("a traffic light isn't a stop", () => assert.match(text(ride({ speed: 0, stillSince: NOW - MIN })), /^Asha is riding \| Standing still/));
  await check("stopped for a while", () => assert.match(text(ride({ speed: 0, stillSince: NOW - 12 * MIN - 4000 })), /^Asha has stopped \| For 12 min · updated just now/));
  await check("no news: says what it usually is, and nothing about riding on", () => {
    const t = text(ride({ at: NOW - 9 * MIN, stillSince: NOW - 9 * MIN - 1000 }));
    assert.match(t, /^Asha is riding \| Last seen 9 min ago \| No news for 9 min\. That's usually just a stretch without network/);
  });
  await check("a low battery, as that would end the updates", () => {
    assert.match(text(ride({ battery: 9 })), /phone is at 9%/);
    assert.doesNotMatch(text(ride({ battery: 40 })), /phone is at/);
  });
  await check("before the ride, and after", () => {
    assert.match(text({ name: "Asha", until: 1 }), /^Asha hasn't set off yet/);
    assert.match(text({ name: "Asha", ended: NOW, until: 1 }), /^Asha's ride is over \| It ended at 5:00.PM\.$/i);
  });

  await check("asks for that ride only, without the key in the page's own address", async () => {
    const p = open(KEY, [200, ride({ at: Date.now() })]);
    await settle();
    assert.equal(p.asked.length, 1);
    assert.match(p.asked[0], /^https:\/\/convoy-57bb8-default-rtdb\.[a-z0-9.-]+\/live\/abcdefghijklmnopqrstuvwx\.json$/);
    assert.equal(p.says()[0], "Asha is riding");
    assert.equal(p.streams.length, 1);
  });
  await check("follows along", async () => {
    const p = open(KEY, [200, ride({ at: Date.now() })]);
    await settle();
    p.streams[0].on.put({ data: JSON.stringify({ path: "/", data: ride({ at: Date.now() }) }) });
    p.streams[0].on.put({ data: JSON.stringify({ path: "/", data: ride({ name: "Asha", speed: 20, at: Date.now() }) }) });
    assert.match(p.says()[1], /^72 km\/h/);
    p.streams[0].on.put({ data: JSON.stringify({ path: "/speed", data: 10 }) });
    assert.match(p.says()[1], /^36 km\/h/);
    p.streams[0].on.put({ data: JSON.stringify({ path: "/", data: { name: "Asha", ended: Date.now(), until: 1 } }) });
    assert.equal(p.says()[0], "Asha's ride is over");
    assert.ok(p.streams[0].closed);
  });
  await check("switched off while watching", async () => {
    const p = open(KEY, [200, ride({ at: Date.now() })]);
    await settle();
    p.streams[0].on.put({ data: JSON.stringify({ path: "/", data: null }) });
    assert.equal(p.says()[0], "This link has ended");
  });
  await check("an ended or unknown link says so, and doesn't keep asking", async () => {
    for (const answer of [[401, {}], [200, null]]) {
      const p = open(KEY, answer);
      await settle();
      assert.equal(p.says()[0], "This link has ended");
      assert.equal(p.streams.length, 0);
    }
  });
  await check("half a link, or none, isn't looked up", async () => {
    for (const hash of ["", "#", "#abc", "#../groups/K7QX2M", "#abcdefghijklmnopqrst/../x"]) {
      const p = open(hash);
      await settle();
      assert.equal(p.asked.length, 0, hash);
      assert.equal(p.says()[0], "This link isn't complete");
    }
  });
  await check("no internet", async () => {
    const p = open(KEY, [500, null]);
    await settle();
    assert.equal(p.says()[0], "Can't reach Convoy");
  });
  await check("an SOS stands out, with 112", async () => {
    const p = open(KEY, [200, ride({ at: Date.now(), sos: NOW })]);
    await settle();
    assert.ok(!p.elements.sos.classList.contains("hidden"));
    assert.match(p.elements.sosText.textContent, /^Asha sent an SOS at 5:00.PM$/i);
  });
  // --- the group's link ---

  const GKEY = "#g-abcdefghijklmnopqrstuvwx";
  const { groupWords } = open(GKEY).page;
  const gtext = (riders, now = NOW) => { const w = groupWords(riders, now); return [w.title, w.sub, ...w.facts.map((f) => (f.rider ? `${f.rider.name}: ` : "") + f.text)].join(" | "); };
  const to = { dest: { label: "Lonavala", lat: 18.75, lng: 73.41 } };
  await check("a group: everyone who's out, by name", () => assert.equal(
    gtext({ b: ride({ name: "Ravi", ...to }), a: ride({ name: "Asha", speed: 0, stillSince: NOW - 12 * MIN - 4000, ...to }), c: { name: "Meera", ended: NOW - 5, until: 1 } }),
    "Asha and Ravi are riding | On the way to Lonavala | Asha: Stopped. For 12 min · updated just now | Ravi: 50 km/h · updated just now",
  ));
  await check("...alone, it's like the link for one ride", () => assert.match(gtext({ a: ride(to) }), /^Asha is riding \| 50 km\/h · updated just now \| On the way to Lonavala/));
  await check("...one who lost the network is still out, one from yesterday isn't", () => {
    assert.match(gtext({ a: ride(), b: ride({ name: "Ravi", at: NOW - 40 * MIN }) }), /Ravi: Last seen 40 min ago$/);
    assert.match(gtext({ a: ride(), b: ride({ name: "Ravi", at: NOW - 20 * 60 * MIN }) }), /^Asha is riding/);
  });
  await check("between rides: says so, and to keep the link", () => {
    assert.match(gtext({}), /^Nobody is riding right now \| Keep this link/);
    assert.match(gtext({ a: { name: "Asha", ended: NOW - 60 * MIN, until: 1 } }), /The last ride ended at 4:00.pm\. Keep this link/i);
    assert.match(gtext({ a: { name: "Asha", ended: NOW - 48 * 60 * MIN, until: 1 } }), /ended at 5:00.pm on Thursday/i);
  });
  await check("asks for the group's part, and follows along", async () => {
    const p = open(GKEY, [200, null]);
    await settle();
    assert.match(p.asked[0], /\/follow\/abcdefghijklmnopqrstuvwx\.json$/);
    assert.equal(p.says()[0], "Nobody is riding right now");
    const put = (path, data) => p.streams[0].on.put({ data: JSON.stringify({ path, data }) });
    put("/", null);
    put("/riders/a", ride({ at: Date.now() }));
    assert.equal(p.says()[0], "Asha is riding");
    put("/riders/b", ride({ name: "Ravi", at: Date.now() }));
    assert.equal(p.says()[0], "Asha and Ravi are riding");
    put("/riders/a", { name: "Asha", ended: Date.now(), until: 1 });
    assert.equal(p.says()[0], "Ravi is riding");
    put("/riders/b", { name: "Ravi", ended: Date.now(), until: 1 });
    assert.equal(p.says()[0], "Nobody is riding right now");
    assert.ok(!p.streams[0].closed, "the next ride shows up by itself");
  });
  await check("stopped by the group", async () => {
    const p = open(GKEY, [401, {}]);
    await settle();
    assert.equal(p.says()[0], "This link has been stopped");
  });

  await check("names are shown as text, never run", () => assert.ok(!/innerHTML\s*=(?!\s*svg;)/.test(script)));

  console.log(failed ? `${failed} failed` : "all good");
  process.exit(failed ? 1 : 0);
})();
