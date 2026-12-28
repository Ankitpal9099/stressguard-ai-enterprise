// The client for the StressGuard backend (https://.../api/v1). Plain fetch, no libraries.
//
// What it does for the screen:
//   - sends the access token as "Authorization: Bearer ..." (never in the address, never in a cookie, never logged)
//   - when a call answers 401 it renews the token ONCE (the refresh token works only once; two calls at the same moment
//     share one renewal) and repeats the call; if the renewal fails, the session is ended
//   - turns every failure into an ApiError with the server's code and request id
//   - gives up after a time limit, so a sleeping server does not freeze the screen
//
// Tokens live in sessionStorage: they are gone when the tab is closed. That is a trade-off (a script running on this page
// could read them), which is why the page allows only its own scripts (see the security headers in vercel.json).

export class ApiError extends Error {
  constructor({ status = 0, code = null, detail = null, requestId = null, errors = null, retryAfter = null, network = false, timeout = false }) {
    super(detail || code || (network ? "network" : timeout ? "timeout" : "error " + status));
    this.name = "ApiError";
    this.status = status;
    this.code = code;
    this.detail = detail;
    this.requestId = requestId;
    this.errors = errors;
    this.retryAfter = retryAfter;
    this.network = network;
    this.timeout = timeout;
  }
}

const SESSION_KEY = "stressguard.session";

export function memoryStorage() {
  const m = new Map();
  return { getItem: (k) => (m.has(k) ? m.get(k) : null), setItem: (k, v) => void m.set(k, String(v)), removeItem: (k) => void m.delete(k) };
}

export function createApi({ apiBase, healthUrl, fetchImpl, storage, timeoutMs = 60000, onSessionEnded = () => {}, onReachability = () => {} }) {
  const doFetch = fetchImpl || ((...args) => globalThis.fetch(...args));
  const store = storage || memoryStorage();
  let refreshing = null;

  const readSession = () => {
    try {
      const raw = store.getItem(SESSION_KEY);
      const s = raw ? JSON.parse(raw) : null;
      return s && typeof s.accessToken === "string" && typeof s.refreshToken === "string" ? s : null;
    } catch {
      return null;
    }
  };
  const writeSession = (s) => store.setItem(SESSION_KEY, JSON.stringify({ accessToken: s.accessToken, refreshToken: s.refreshToken }));
  const endSession = (why) => {
    store.removeItem(SESSION_KEY);
    onSessionEnded(why);
  };

  async function raw(method, url, { body, token, timeout = timeoutMs, asBlob = false } = {}) {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), timeout);
    const headers = { Accept: "application/json" };
    if (body !== undefined) headers["Content-Type"] = "application/json";
    if (token) headers.Authorization = "Bearer " + token;
    let res;
    try {
      res = await doFetch(url, {
        method, headers, body: body === undefined ? undefined : JSON.stringify(body),
        signal: controller.signal, credentials: "omit", cache: "no-store", redirect: "error", referrerPolicy: "no-referrer",
      });
    } catch (e) {
      onReachability(false); // no answer at all: the server is down, asleep, or the browser blocked the call
      throw new ApiError(e && e.name === "AbortError" ? { timeout: true } : { network: true });
    } finally {
      clearTimeout(timer);
    }
    onReachability(true); // any answer, even an error status, proves the server is there
    const requestId = res.headers.get("X-Request-Id");
    const retryHeader = res.headers.get("Retry-After");
    const retryAfter = retryHeader && /^\d+$/.test(retryHeader) ? Number(retryHeader) : null;
    let data = null;
    const type = res.headers.get("Content-Type") || "";
    if (asBlob && res.ok) {
      // a file to save (the download of the person's own data): kept as it is, never parsed or shown
      try {
        data = await res.blob();
      } catch {
        throw new ApiError({ status: res.status, code: "DOWNLOAD_INTERRUPTED", requestId });
      }
    } else if (res.status !== 204 && type.includes("json")) {
      try {
        data = await res.json();
      } catch {
        data = null;
      }
    }
    if (!res.ok) {
      throw new ApiError({
        status: res.status, code: data && typeof data.code === "string" ? data.code : null,
        detail: data && typeof data.detail === "string" ? data.detail : null,
        requestId: (data && data.requestId) || requestId, errors: data && Array.isArray(data.errors) ? data.errors : null, retryAfter,
      });
    }
    return { status: res.status, data, requestId, disposition: res.headers.get("Content-Disposition") };
  }

  function query(params) {
    const q = new URLSearchParams();
    for (const [k, v] of Object.entries(params || {})) if (v !== undefined && v !== null && v !== "") q.set(k, String(v));
    const s = q.toString();
    return s ? "?" + s : "";
  }

  async function renew() {
    if (refreshing) return refreshing;
    const session = readSession();
    if (!session) throw new ApiError({ status: 401, code: "UNAUTHORIZED" });
    refreshing = (async () => {
      try {
        const { data } = await raw("POST", apiBase + "/auth/refresh", { body: { refreshToken: session.refreshToken } });
        writeSession(data);
        return data.accessToken;
      } catch (e) {
        if (e instanceof ApiError && (e.status === 401 || e.status === 400)) endSession("expired");
        throw e;
      } finally {
        refreshing = null;
      }
    })();
    return refreshing;
  }

  /** A call that needs a signed-in person. */
  async function authedFull(method, path, { body, params, timeout, asBlob } = {}) {
    const session = readSession();
    if (!session) throw new ApiError({ status: 401, code: "UNAUTHORIZED" });
    const url = apiBase + path + query(params);
    try {
      return await raw(method, url, { body, token: session.accessToken, timeout, asBlob });
    } catch (e) {
      if (!(e instanceof ApiError) || e.status !== 401) throw e;
    }
    const fresh = await renew();
    return raw(method, url, { body, token: fresh, timeout, asBlob });
  }

  async function authed(method, path, options) {
    return (await authedFull(method, path, options)).data;
  }

  /** The file name the server suggests, but only if it is a plain, safe name; otherwise a fixed one. */
  function fileNameFrom(disposition) {
    const m = /filename="([A-Za-z0-9._-]{1,80})"/.exec(disposition || "");
    return m ? m[1] : "stressguard-my-data.json";
  }

  const take = (data) => {
    writeSession(data);
    return data.user;
  };

  return {
    hasSession: () => readSession() !== null,

    /** Is the server awake? Works without signing in. */
    async health(timeout = 60000) {
      const { data } = await raw("GET", healthUrl, { timeout });
      return data;
    },

    async register({ displayName, email, password }) {
      const { data } = await raw("POST", apiBase + "/auth/register", { body: { accountType: "INDIVIDUAL", displayName, email, password } });
      return take(data);
    },
    async login({ email, password }) {
      const { data } = await raw("POST", apiBase + "/auth/login", { body: { email, password } });
      return take(data);
    },
    /** Picks up a session from an earlier visit in this tab, if its refresh token still works. */
    async resume() {
      if (!readSession()) return null;
      await renew();
      return (await authed("GET", "/auth/me")).user;
    },
    async logout() {
      const session = readSession();
      store.removeItem(SESSION_KEY);
      if (session) {
        try {
          await raw("POST", apiBase + "/auth/logout", { body: { refreshToken: session.refreshToken }, timeout: 10000 });
        } catch {
          // the local session is gone either way; the server forgets the token when it expires
        }
      }
    },

    me: () => authed("GET", "/auth/me"),
    consents: () => authed("GET", "/consents"),
    setConsent: (purpose, granted, policyVersion) => authed("PUT", `/consents/${encodeURIComponent(purpose)}`, { body: { granted, policyVersion } }),
    devices: (params) => authed("GET", "/devices", { params }),
    createDevice: (name, deviceType) => authed("POST", "/devices", { body: { name, deviceType } }),
    sendSummaries: (records) => authed("POST", "/biometrics", { body: { records } }),
    summaries: (params) => authed("GET", "/biometrics", { params }),
    analyse: (basis, asOf) => authed("POST", "/analyses", { body: asOf ? { basis, asOf } : { basis } }),
    predictions: (params) => authed("GET", "/predictions", { params }),
    deletePredictions: () => authed("DELETE", "/predictions"),

    /** The daily sleep and mood notes the person typed in (newest day first). */
    checkins: (params) => authed("GET", "/checkins", { params }),
    /** Saves one day. A day that already has a note is replaced as a whole. Resolves to { checkin, created }. */
    async saveCheckin(day, body) {
      const res = await authedFull("PUT", `/checkins/${encodeURIComponent(day)}`, { body });
      return { checkin: res.data, created: res.status === 201 };
    },
    deleteCheckin: (day) => authed("DELETE", `/checkins/${encodeURIComponent(day)}`),

    /** Everything stored about the signed-in person, as one JSON file. Resolves to { blob, filename }. */
    async exportData() {
      const res = await authedFull("GET", "/me/export", { asBlob: true, timeout: 120000 });
      return { blob: res.data, filename: fileNameFrom(res.disposition) };
    },
    /** Erases the account and all its data for good. Needs the current password and the word DELETE. */
    eraseAccount: ({ password, confirmation }) => authed("POST", "/me/erasure", { body: { password, confirmation } }),
    /** The account is gone: forget the tokens here without asking the server (it would refuse them). */
    forgetSession: () => store.removeItem(SESSION_KEY),
  };
}
