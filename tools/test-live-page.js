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
  const shown = (id) => elements[id] && !elements[id].classList.contains("hidden");
  const big = () => (shown("big") ? `${elements.number.textContent} ${elements.unit.textContent}` : null);
  // What the page says, in the order it says it: the big thing, the heading, the lines, and the notices.
  const says = () => [big(), elements.title.textContent, ...(elements.lines?.children ?? []).map((c) => c.textContent),
    ...(elements.notices?.children ?? []).map((n) => n.children.map((c) => c.textContent).join(" "))].filter((t) => t !== null);
  return { page, elements, asked, streams, says };
}

let failed = 0;
const check = async (what, f) => {
  try { await f(); console.log(`ok     ${what}`); } catch (e) { failed++; console.log(`FAILED ${what}\n       ${e.message.split("\n").join("\n       ")}`); }
};
const settle = () => new Promise((r) => setTimeout(r, 5));

const KEY = "#abcdefghijklmnopqrstuvwx";
const MIN = 60000;
const NOW = new Date(2026, 11, 19, 17, 0).getTime();
/** As of now, for the tests that watch the page follow along: the page goes by the clock. */
const fresh = (more = {}) => ride({ at: Date.now(), stillSince: Date.now() - 5000, ...more });
const ride = (more = {}) => ({ uid: "u", name: "Asha", lat: 18.5, lng: 73.8, speed: 14, stillSince: NOW - 5000, battery: 80, at: NOW - 4000, until: NOW + 1e7, ...more });
const { words } = open(KEY).page;
/** One rider's page as one line: "50 km/h | Asha is riding | Updated just now." */
const flat = (w) => [w.big && w.big.join(" "), w.title, ...(w.lines || []), ...(w.notices || []).map((n) => n.join(" ")),
  ...(w.who || []).map((p) => `${p.name}: ${p.about}${p.value ? " " + p.value : ""}`)].filter(Boolean).join(" | ");
const text = (r, now = NOW) => flat(words(r, now));

(async () => {
  await check("riding: how fast is the big thing", () => assert.equal(text(ride()), "50 km/h | Asha is riding | Updated just now."));
  await check("with a destination and a time: when they get there is", () => {
    const t = text(ride({ dest: { label: "Lonavala", lat: 18.75, lng: 73.41 }, eta: new Date(2026, 11, 19, 18, 12).getTime() }));
    assert.match(t, /^6:12 PM \| is around when Asha reaches Lonavala \| 50 km to go in a straight line\. \| 50 km\/h, updated just now\.$/i);
  });
  await check("...without a time, how far it is", () => assert.equal(text(ride({ dest: { label: "X", lat: 18.75, lng: 73.41 }, eta: NOW - 1 })),
    "50 km | Asha is on the way to X | In a straight line. | 50 km/h, updated just now."));
  await check("...nor one days away, worked out from somewhere else", () => assert.match(text(ride({ dest: { label: "X", lat: 18.75, lng: 73.41 }, eta: NOW + 8 * 24 * 60 * MIN })), /^50 km \|/));
  await check("...a long address, short", () => assert.match(text(ride({ dest: { label: "Karla Caves, Ekvira Devi Road, Karla, Lonavala", lat: 18.75, lng: 73.41 } })), /on the way to Karla Caves \|/));
  await check("at the destination", () => assert.equal(text(ride({ dest: { label: "Lonavala", lat: 18.5, lng: 73.8 } })), "Asha is at Lonavala | 50 km/h, updated just now."));
  await check("a traffic light isn't a stop", () => assert.equal(text(ride({ speed: 0, stillSince: NOW - MIN })), "Asha is standing still | Updated just now."));
  await check("stopped for a while: how long is the big thing", () => assert.equal(text(ride({ speed: 0, stillSince: NOW - 12 * MIN - 4000 })), "12 min | Asha has stopped | Updated just now."));
  await check("...and where they were going", () => assert.match(text(ride({ speed: 0, stillSince: NOW - 12 * MIN - 4000, dest: { label: "Lonavala", lat: 18.75, lng: 73.41 } })),
    /^12 min \| Asha has stopped \| On the way to Lonavala, 50 km to go in a straight line\. \| Updated just now\.$/));
  await check("no news: says what it usually is, and nothing about riding on", () => {
    const t = text(ride({ at: NOW - 9 * MIN, stillSince: NOW - 9 * MIN - 1000 }));
    assert.equal(t, "Asha is riding | Last seen 9 min ago. | No news for 9 min That's usually just a stretch without network. It carries on by itself.");
  });
  await check("a low battery, as that would end the updates", () => {
    assert.match(text(ride({ battery: 9 })), /Asha's phone is at 9% This may stop before the ride does\.$/);
    assert.doesNotMatch(text(ride({ battery: 40 })), /phone is at/);
  });
  await check("before the ride, and after", () => {
    assert.match(text({ name: "Asha", until: 1 }), /^Asha hasn't set off yet/);
    assert.match(text({ name: "Asha", ended: NOW, until: 1 }), /^Asha's ride is over \| It ended at 5:00.PM\.$/i);
  });

  await check("asks for that ride only, without the key in the page's own address", async () => {
    const p = open(KEY, [200, fresh()]);
    await settle();
    assert.equal(p.asked.length, 1);
    assert.match(p.asked[0], /^https:\/\/convoy-57bb8-default-rtdb\.[a-z0-9.-]+\/live\/abcdefghijklmnopqrstuvwx\.json$/);
    assert.equal(p.says()[1], "Asha is riding");
    assert.equal(p.streams.length, 1);
  });
  await check("follows along", async () => {
    const p = open(KEY, [200, fresh()]);
    await settle();
    p.streams[0].on.put({ data: JSON.stringify({ path: "/", data: fresh() }) });
    p.streams[0].on.put({ data: JSON.stringify({ path: "/", data: fresh({ speed: 20 }) }) });
    assert.equal(p.says()[0], "72 km/h");
    p.streams[0].on.put({ data: JSON.stringify({ path: "/speed", data: 10 }) });
    assert.equal(p.says()[0], "36 km/h");
    p.streams[0].on.put({ data: JSON.stringify({ path: "/", data: { name: "Asha", ended: Date.now(), until: 1 } }) });
    assert.deepEqual(p.says().slice(0, 1), ["Asha's ride is over"]);
    assert.ok(p.streams[0].closed);
  });
  await check("switched off while watching", async () => {
    const p = open(KEY, [200, fresh()]);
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
  await check("an SOS turns the page red, with 112 first", async () => {
    const p = open(KEY, [200, fresh({ sos: NOW })]);
    await settle();
    assert.ok(p.page.document.body.classList.contains("sos"));
    assert.equal(p.elements.alarmTitle.textContent, "Asha sent an SOS");
    assert.match(p.elements.alarmText.textContent, /^At 5:00.PM\. Their friends have been alerted\.$/i);
    assert.ok(!p.elements.callNow.classList.contains("hidden"));
    assert.deepEqual(p.says(), ["50 km/h", "Updated just now."], "how they're doing, as a line");
  });
  await check("...and not without one", async () => {
    const p = open(KEY, [200, fresh()]);
    await settle();
    assert.ok(!p.page.document.body.classList.contains("sos"));
    assert.ok(p.elements.callNow.classList.contains("hidden"));
  });
  // --- the group's link ---

  const GKEY = "#g-abcdefghijklmnopqrstuvwx";
  const { groupWords } = open(GKEY).page;
  const gtext = (riders, now = NOW) => flat(groupWords(riders, now));
  const to = { dest: { label: "Lonavala", lat: 18.75, lng: 73.41 } };
  await check("a group: everyone who's out, by name", () => assert.equal(
    gtext({ b: ride({ name: "Ravi", ...to }), a: ride({ name: "Asha", speed: 0, stillSince: NOW - 12 * MIN - 4000, ...to }), c: { name: "Meera", ended: NOW - 5, until: 1 } }),
    "2 riding | On the way to Lonavala | Tap a name to follow them on the map. | Asha: Stopped, updated just now 12 min | Ravi: Updated just now 50 km/h",
  ));
  await check("...not all to the same place: their names", () => assert.match(gtext({ a: ride(), b: ride({ name: "Ravi", ...to }) }), /^2 riding \| Asha and Ravi \|/));
  await check("...alone, it's like the link for one ride", () => assert.match(gtext({ a: ride(to) }), /^50 km \| Asha is on the way to Lonavala/));
  await check("...one who lost the network is still out, one from yesterday isn't", () => {
    assert.match(gtext({ a: ride(), b: ride({ name: "Ravi", at: NOW - 40 * MIN }) }), /Ravi: Last seen 40 min ago$/);
    assert.match(gtext({ a: ride(), b: ride({ name: "Ravi", at: NOW - 20 * 60 * MIN }) }), /^50 km\/h \| Asha is riding/);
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
    put("/riders/a", fresh());
    assert.equal(p.says()[1], "Asha is riding");
    put("/riders/b", fresh({ name: "Ravi" }));
    assert.deepEqual(p.says().slice(0, 2), ["2 riding", "Asha and Ravi"]);
    assert.equal(p.elements.who.children.length, 2);
    put("/riders/a", { name: "Asha", ended: Date.now(), until: 1 });
    assert.equal(p.says()[1], "Ravi is riding");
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
