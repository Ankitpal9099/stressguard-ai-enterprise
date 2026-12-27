import test from "node:test";
import assert from "node:assert/strict";
import { BandConnection, bluetoothAvailable, CHARACTERISTIC, describeBandError, SERVICE } from "../js/ble.js";

const reading = (bpm, ...gapsMs) => {
  const bytes = [0x10, bpm];
  for (const g of gapsMs) {
    const units = Math.round((g * 1024) / 1000);
    bytes.push(units & 0xff, units >> 8);
  }
  return new DataView(Uint8Array.from(bytes).buffer);
};

/** A band that behaves like the browser's objects, and a way to make it speak, drop and come back. */
function fakeBand({ failConnectTimes = 0, requestError = null, noService = false } = {}) {
  const characteristic = Object.assign(new EventTarget(), {
    value: null, notifying: false,
    startNotifications: async () => { characteristic.notifying = true; },
    stopNotifications: async () => { characteristic.notifying = false; },
  });
  const device = Object.assign(new EventTarget(), { name: "Band 1234", id: "secret-address" });
  let failures = failConnectTimes;
  const log = [];
  device.gatt = {
    connected: false,
    connect: async () => {
      log.push("connect");
      if (failures > 0) { failures -= 1; throw Object.assign(new Error("no"), { name: "NetworkError" }); }
      device.gatt.connected = true;
      return {
        getPrimaryService: async (name) => {
          if (noService) throw Object.assign(new Error("none"), { name: "NotFoundError" });
          assert.equal(name, SERVICE);
          return { getCharacteristic: async (c) => { assert.equal(c, CHARACTERISTIC); return characteristic; } };
        },
      };
    },
    disconnect: () => { log.push("disconnect"); device.gatt.connected = false; },
  };
  const requested = [];
  const bluetooth = {
    requestDevice: async (options) => { requested.push(options); if (requestError) throw requestError; return device; },
  };
  return {
    bluetooth, device, characteristic, requested, log,
    speak(view) { characteristic.value = view; characteristic.dispatchEvent(new Event("characteristicvaluechanged")); },
    drop() { device.gatt.connected = false; device.dispatchEvent(new Event("gattserverdisconnected")); },
  };
}

function fakeWakeLock({ refuse = false } = {}) {
  const locks = [];
  return {
    locks,
    request: async (type) => {
      assert.equal(type, "screen");
      if (refuse) throw Object.assign(new Error("no"), { name: "NotAllowedError" });
      const lock = Object.assign(new EventTarget(), { released: false, release: async () => { lock.released = true; lock.dispatchEvent(new Event("release")); } });
      locks.push(lock);
      return lock;
    },
  };
}

/** Timers that only run when the test says so. */
function manualTimers() {
  const pending = new Map();
  let next = 1;
  return {
    // Like the browser's own setTimeout: it throws "Illegal invocation" when it is called as a method of another object.
    setTimer: function setTimer(fn, ms) { if (this !== undefined && this !== globalThis) throw new TypeError("Illegal invocation"); pending.set(next, { fn, ms }); return next++; },
    clearTimer: function clearTimer(id) { if (this !== undefined && this !== globalThis) throw new TypeError("Illegal invocation"); return pending.delete(id); },
    pending,
    async runNext() { const [id, t] = pending.entries().next().value; pending.delete(id); await t.fn(); return t.ms; },
  };
}

function connection(band, { wake = fakeWakeLock(), doc = null, timers = manualTimers() } = {}) {
  const samples = [];
  const states = [];
  const conn = new BandConnection({
    bluetooth: band.bluetooth, wakeLock: wake, doc, setTimer: timers.setTimer, clearTimer: timers.clearTimer,
    onSample: (s) => samples.push(s), onState: (s, d) => states.push([s, d]),
  });
  return { conn, samples, states, timers, wake };
}

// ------------------------------------------------------------------------------------------------ connecting

test("it asks the browser for a band with the standard heart-rate service, and nothing else", async () => {
  const band = fakeBand();
  const { conn } = connection(band);
  await conn.connect();
  assert.deepEqual(band.requested, [{ filters: [{ services: ["heart_rate"] }] }]);
  assert.equal(band.characteristic.notifying, true);
});

test("readings arrive parsed, and the states go choosing, connecting, live", async () => {
  const band = fakeBand();
  const { conn, samples, states } = connection(band);
  await conn.connect();
  band.speak(reading(71, 850, 870));
  assert.equal(samples.length, 1);
  assert.equal(samples[0].bpm, 71);
  assert.deepEqual(samples[0].rr.map(Math.round), [850, 870]);
  assert.deepEqual(states.map((s) => s[0]), ["choosing", "connecting", "live"]);
});

test("a message that is not a heart-rate reading is ignored", async () => {
  const band = fakeBand();
  const { conn, samples } = connection(band);
  await conn.connect();
  band.speak(new DataView(new ArrayBuffer(1)));
  assert.equal(samples.length, 0);
});

test("the screen is kept on while it runs", async () => {
  const band = fakeBand();
  const { conn, wake } = connection(band);
  await conn.connect();
  assert.equal(conn.wake, "on");
  assert.equal(wake.locks.length, 1);
});

test("if the browser refuses to keep the screen on, the band still works and the page says so", async () => {
  const band = fakeBand();
  const { conn, states } = connection(band, { wake: fakeWakeLock({ refuse: true }) });
  await conn.connect();
  assert.equal(conn.wake, "refused");
  assert.equal(states.at(-1)[0], "live");
});

test("without a wake-lock feature the page is told it must keep the screen on itself", async () => {
  const band = fakeBand();
  const states = [];
  const conn = new BandConnection({ bluetooth: band.bluetooth, wakeLock: null, onSample() {}, onState: (s) => states.push(s) });
  await conn.connect();
  assert.equal(conn.wake, "unsupported");
});

test("when the person closes the chooser nothing is connected and the error is passed on", async () => {
  const cancelled = Object.assign(new Error("cancelled"), { name: "NotFoundError" });
  const band = fakeBand({ requestError: cancelled });
  const { conn, states, wake } = connection(band);
  await assert.rejects(conn.connect(), (e) => e === cancelled);
  assert.equal(states.at(-1)[0], "idle");
  assert.equal(wake.locks.length, 0);
});

test("a band without the heart-rate service is not left half connected", async () => {
  const band = fakeBand({ noService: true });
  const { conn, states } = connection(band);
  await assert.rejects(conn.connect());
  assert.equal(states.at(-1)[0], "idle");
  assert.equal(conn.wanted, false);
});

// ------------------------------------------------------------------------------------------------ dropping and coming back

test("a dropped connection is retried with growing waits and readings resume", async () => {
  const band = fakeBand();
  const { conn, samples, states, timers } = connection(band);
  await conn.connect();
  band.drop();
  assert.equal(states.at(-1)[0], "reconnecting");
  assert.equal(timers.pending.size, 1);
  const waited = await timers.runNext();
  assert.equal(waited, 2000);
  assert.equal(states.at(-1)[0], "live");
  band.speak(reading(66));
  assert.equal(samples.length, 1);
  assert.equal(band.characteristic.notifying, true);
});

test("the waits between tries grow and stop growing", async () => {
  const band = fakeBand();
  const { conn, timers } = connection(band);
  await conn.connect();
  band.device.gatt.connect = async () => { throw Object.assign(new Error("x"), { name: "NetworkError" }); };
  band.drop();
  const waits = [];
  for (let i = 0; i < 6; i += 1) waits.push(await timers.runNext());
  assert.deepEqual(waits, [2000, 4000, 8000, 15000, 15000, 15000]);
});

test("after 12 failed tries the connection is called lost and no timer is left", async () => {
  const band = fakeBand();
  const { conn, states, timers } = connection(band);
  await conn.connect();
  band.device.gatt.connect = async () => { throw Object.assign(new Error("x"), { name: "NetworkError" }); };
  band.drop();
  for (let i = 0; i < 12; i += 1) await timers.runNext();
  assert.equal(states.at(-1)[0], "lost");
  assert.equal(timers.pending.size, 0);
  assert.equal(conn.wanted, false);
});

// ------------------------------------------------------------------------------------------------ stopping

test("stopping releases the band and the screen, and a later drop does not reconnect", async () => {
  const band = fakeBand();
  const { conn, states, wake, timers } = connection(band);
  await conn.connect();
  await conn.disconnect();
  assert.equal(band.characteristic.notifying, false);
  assert.equal(band.device.gatt.connected, false);
  assert.equal(wake.locks[0].released, true);
  assert.equal(conn.wake, "off");
  assert.equal(states.at(-1)[0], "stopped");
  band.drop();
  assert.equal(timers.pending.size, 0);
  assert.equal(states.at(-1)[0], "stopped");
});

test("a late drop message after stopping starts nothing", async () => {
  const band = fakeBand();
  const { conn, states, timers } = connection(band);
  await conn.connect();
  await conn.disconnect();
  const before = states.length;
  conn.handleDrop(); // the browser can still deliver one last event
  assert.equal(timers.pending.size, 0);
  assert.equal(states.length, before);
});

test("stopping while a reconnect is waiting cancels it", async () => {
  const band = fakeBand();
  const { conn, timers } = connection(band);
  await conn.connect();
  band.drop();
  assert.equal(timers.pending.size, 1);
  await conn.disconnect();
  assert.equal(timers.pending.size, 0);
});

test("no more readings are passed on after stopping", async () => {
  const band = fakeBand();
  const { conn, samples } = connection(band);
  await conn.connect();
  await conn.disconnect();
  band.speak(reading(70));
  assert.equal(samples.length, 0);
});

test("the screen is taken again when the page comes back to the front", async () => {
  const band = fakeBand();
  const doc = Object.assign(new EventTarget(), { visibilityState: "visible" });
  const { conn, wake } = connection(band, { doc });
  await conn.connect();
  await wake.locks[0].release(); // the phone released it when the page was hidden
  assert.equal(conn.lock, null);
  doc.dispatchEvent(new Event("visibilitychange"));
  await new Promise((r) => setTimeout(r, 0));
  assert.equal(wake.locks.length, 2);
  assert.equal(conn.wake, "on");
});

// ------------------------------------------------------------------------------------------------ support and wording

test("Bluetooth support is detected, not assumed", () => {
  assert.equal(bluetoothAvailable({ bluetooth: { requestDevice() {} } }), true);
  assert.equal(bluetoothAvailable({}), false);
  assert.equal(bluetoothAvailable(null), false);
});

test("every browser error has plain words, and the unknown ones are not blamed on the person", () => {
  for (const name of ["NotFoundError", "NotAllowedError", "SecurityError", "NetworkError", "NotSupportedError", "SomethingElse"]) {
    const d = describeBandError({ name });
    assert.ok(d.title.length > 5 && d.text.length > 20, name);
    assert.doesNotMatch(d.title + d.text, /Error\b|exception|undefined/i, name);
  }
  assert.match(describeBandError({ name: "SecurityError" }).text, /https/);
  assert.match(describeBandError(null).title, /could not be used/);
});

test("the band's own name and address are never handed on", async () => {
  const band = fakeBand();
  const seen = [];
  const conn = new BandConnection({ bluetooth: band.bluetooth, onSample: (s) => seen.push(JSON.stringify(s)), onState: (s, d) => seen.push(JSON.stringify([s, d])), wakeLock: null });
  await conn.connect();
  band.speak(reading(70, 800));
  assert.doesNotMatch(seen.join(), /Band 1234|secret-address/);
});
