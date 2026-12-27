// The connection to a Bluetooth heart-rate band, through the browser's Web Bluetooth. It only listens: it never writes to the band.
//
// Everything the browser offers is handed in (`bluetooth`, `wakeLock`, the timer), so the same code runs with a fake band in the
// tests. Web Bluetooth exists in Chrome and Edge (Android and computers), not in Safari or Firefox. It must be started by a tap
// (the browser refuses otherwise) and it only works on a page served over HTTPS.
//
// The band's own name and address are used for the connection only. They are not stored and not sent to the server.

import { parseHeartRate } from "./band.js";

export const SERVICE = "heart_rate";
export const CHARACTERISTIC = "heart_rate_measurement";
const RETRY_MS = [2000, 4000, 8000, 15000];
const MAX_ATTEMPTS = 12;

export function bluetoothAvailable(nav = globalThis.navigator) {
  return Boolean(nav && nav.bluetooth && typeof nav.bluetooth.requestDevice === "function");
}

/** Plain-English text for what the browser said when it could not use the band. */
export function describeBandError(e) {
  const name = e && e.name;
  if (name === "NotFoundError") return { title: "No band was chosen", text: "Nothing was connected. Switch the band on, wear it (wet a chest strap where it touches the skin), close other apps that use it, and try again." };
  if (name === "NotAllowedError") return { title: "Bluetooth was not allowed", text: "Allow Bluetooth for this site (Chrome: the lock icon next to the address, then permissions) and make sure Bluetooth is switched on in the phone." };
  if (name === "SecurityError") return { title: "The browser blocked Bluetooth here", text: "Web Bluetooth needs a secure page (https) and a tap on the button." };
  if (name === "NetworkError") return { title: "The band could not be reached", text: "It may be switched off, out of range or already connected to another app. Close the other app and try again." };
  if (name === "NotSupportedError") return { title: "This band does not offer the standard heart-rate service", text: "Only bands that follow the standard Bluetooth heart-rate profile work here." };
  return { title: "The band could not be used", text: "Something went wrong while connecting. Try again; if it keeps happening, switch the band off and on." };
}

/**
 * States: idle -> choosing -> connecting -> live; live -> reconnecting -> live | lost; any -> stopped (by the person).
 * onState(state, detail) is called on every change. onSample(sample) gets every parsed reading.
 */
export class BandConnection {
  constructor({ bluetooth, wakeLock = null, doc = null, onSample, onState = () => {}, setTimer = setTimeout, clearTimer = clearTimeout }) {
    this.bluetooth = bluetooth;
    this.wakeLockApi = wakeLock;
    this.doc = doc;
    this.onSample = onSample;
    this.onState = onState;
    // The browser's setTimeout throws "Illegal invocation" when it is called as a method of another object, so wrap it.
    this.setTimer = (fn, ms) => setTimer(fn, ms);
    this.clearTimer = (id) => clearTimer(id);
    this.state = "idle";
    this.wake = wakeLock ? "off" : "unsupported"; // off | on | unsupported | refused
    this.device = null;
    this.characteristic = null;
    this.lock = null;
    this.timer = null;
    this.wanted = false;
    this.handleValue = (ev) => {
      const sample = parseHeartRate(ev.target.value);
      if (sample) this.onSample(sample);
    };
    this.handleDrop = () => this.#lost();
    this.handleVisible = () => {
      if (this.wanted && this.doc && this.doc.visibilityState === "visible" && this.wake !== "unsupported" && !this.lock) this.#holdScreen();
    };
  }

  #set(state, detail = null) {
    this.state = state;
    this.onState(state, detail);
  }

  /** Must be called from a tap. Resolves when the band delivers readings; rejects with the browser's error otherwise. */
  async connect() {
    this.wanted = true;
    this.#set("choosing");
    try {
      this.device = await this.bluetooth.requestDevice({ filters: [{ services: [SERVICE] }] });
    } catch (e) {
      this.wanted = false;
      this.#set("idle", e);
      throw e;
    }
    this.device.addEventListener("gattserverdisconnected", this.handleDrop);
    this.#set("connecting");
    try {
      await this.#attach();
    } catch (e) {
      this.wanted = false;
      this.device.removeEventListener("gattserverdisconnected", this.handleDrop);
      this.#set("idle", e);
      throw e;
    }
    if (this.doc) this.doc.addEventListener("visibilitychange", this.handleVisible);
    await this.#holdScreen();
    this.#set("live");
  }

  async #attach() {
    const server = await this.device.gatt.connect();
    const service = await server.getPrimaryService(SERVICE);
    this.characteristic = await service.getCharacteristic(CHARACTERISTIC);
    this.characteristic.addEventListener("characteristicvaluechanged", this.handleValue);
    await this.characteristic.startNotifications();
  }

  async #holdScreen() {
    if (!this.wakeLockApi) return;
    try {
      this.lock = await this.wakeLockApi.request("screen");
      this.wake = "on";
      if (this.lock && typeof this.lock.addEventListener === "function") {
        this.lock.addEventListener("release", () => { this.lock = null; if (this.wanted && this.wake === "on") this.wake = "off"; });
      }
    } catch {
      this.wake = "refused";
    }
  }

  #lost() {
    if (!this.wanted) return;
    if (this.characteristic) this.characteristic.removeEventListener("characteristicvaluechanged", this.handleValue);
    this.#set("reconnecting", { attempt: 0 });
    this.#retry(0);
  }

  #retry(attempt) {
    if (!this.wanted) return;
    if (attempt >= MAX_ATTEMPTS) {
      this.wanted = false;
      this.#set("lost");
      return;
    }
    this.timer = this.setTimer(async () => {
      this.timer = null;
      if (!this.wanted) return;
      try {
        await this.#attach();
        this.#set("live");
      } catch {
        this.#set("reconnecting", { attempt: attempt + 1 });
        this.#retry(attempt + 1);
      }
    }, RETRY_MS[Math.min(attempt, RETRY_MS.length - 1)]);
  }

  /** The person stops it. Releases the band and the screen lock. */
  async disconnect() {
    this.wanted = false;
    if (this.timer) {
      this.clearTimer(this.timer);
      this.timer = null;
    }
    if (this.doc) this.doc.removeEventListener("visibilitychange", this.handleVisible);
    try {
      if (this.characteristic) {
        this.characteristic.removeEventListener("characteristicvaluechanged", this.handleValue);
        await this.characteristic.stopNotifications();
      }
    } catch { /* the band may already be gone */ }
    if (this.device) {
      this.device.removeEventListener("gattserverdisconnected", this.handleDrop);
      if (this.device.gatt && this.device.gatt.connected) this.device.gatt.disconnect();
    }
    try {
      if (this.lock) await this.lock.release();
    } catch { /* already released */ }
    this.lock = null;
    if (this.wake === "on") this.wake = "off";
    this.characteristic = null;
    this.#set("stopped");
  }
}
