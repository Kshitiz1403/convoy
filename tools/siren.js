// Makes app/src/main/res/raw/sos.wav, what a phone without a ride running plays for a friend's SOS:
//   node tools/siren.js
// Our own sound rather than the phone's alarm: some of those ring until someone stops them, others for a second.
const fs = require("fs");
const path = require("path");

const RATE = 11025;
const SECONDS = 30;
const samples = Buffer.alloc(RATE * SECONDS);
let phase = 0;
for (let i = 0; i < samples.length; i++) {
  const t = (i / RATE) % 2; // three rising whoops, then a breath
  const in3 = t < 1.5 ? (t % 0.5) / 0.5 : null;
  let v = 0;
  if (in3 !== null) {
    phase += (2 * Math.PI * (650 + 950 * in3)) / RATE;
    // Some overtones: a phone's small speaker, through a wall, at night.
    v = Math.tanh(2.5 * (Math.sin(phase) + 0.4 * Math.sin(2 * phase))) * Math.min(1, in3 * 25, (1 - in3) * 25);
  }
  samples[i] = Math.round(128 + 120 * v); // 8 bits, unsigned
}
const head = Buffer.alloc(44);
head.write("RIFF", 0);
head.writeUInt32LE(36 + samples.length, 4);
head.write("WAVEfmt ", 8);
head.writeUInt32LE(16, 16);
head.writeUInt16LE(1, 20); // PCM
head.writeUInt16LE(1, 22); // mono
head.writeUInt32LE(RATE, 24);
head.writeUInt32LE(RATE, 28);
head.writeUInt16LE(1, 32);
head.writeUInt16LE(8, 34);
head.write("data", 36);
head.writeUInt32LE(samples.length, 40);
const out = path.join(__dirname, "../app/src/main/res/raw/sos.wav");
fs.writeFileSync(out, Buffer.concat([head, samples]));
console.log(`${out}: ${SECONDS} s, ${Math.round((44 + samples.length) / 1024)} kB`);
