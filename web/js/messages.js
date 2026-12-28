// Plain-English texts for everything that can go wrong. The server's own text is only used for a few codes where it
// is written for people; for every other code the screen shows its own words (and the request id, so a problem can be traced).

/** The reasons an analysis can give for "not enough data". */
export const REASONS = {
  NO_RECORDS: "No summaries of this kind are stored for you yet. Add some on the Devices and data screen first.",
  NO_CURRENT_DATA: "There is nothing from the last 15 minutes. With a band: keep it connected for a few minutes and press Analyse right after. With demo data: make fresh demo data and press Analyse right away.",
  TOO_FEW_RECORDS_IN_WINDOW: "There are too few readings in the last 15 minutes to say anything.",
  BASELINE_NOT_READY: "Your own usual resting state cannot be worked out yet. It needs at least 100 resting readings per signal, spread over at least 3 days.",
  ACTIVE_DURING_WINDOW: "You were moving during the last 15 minutes. The index is only made while you are at rest, because movement also raises heart rate and skin conductance.",
  NO_USABLE_METRICS: "None of the signals could be scored.",
  NO_BASELINE: "No personal baseline exists yet.",
};

/** @param demo false while made-up data is hidden: the text then does not point at demo data. */
export function reasonText(code, demo = true) {
  if (code === "NO_CURRENT_DATA" && !demo) {
    return "There is nothing from the last 15 minutes. Keep your band connected for a few minutes and press Analyse right after.";
  }
  return REASONS[code] || "The analysis could not make a number from this data.";
}

const BY_CODE = {
  UNAUTHORIZED: "You are not signed in, or your sign-in has expired. Please sign in again.",
  FORBIDDEN: "You are not allowed to do this.",
  CONSENT_REQUIRED: "A consent is missing. Turn on the consent that this needs on the Privacy and account screen, then try again.",
  EMAIL_TAKEN: "This e-mail address already has an account. Try signing in instead.",
  WEAK_PASSWORD: "That password is too weak. Use at least 12 characters, not your e-mail address and not the same few characters repeated.",
  WRONG_PASSWORD: "That password is not correct. Nothing was erased.",
  DOWNLOAD_INTERRUPTED: "The download was cut off before it was complete. Nothing was saved to your device. Please try again.",
  LAST_ADMIN: "You are the only administrator of an organisation that still has other people. Give another person the administrator role first.",
  PLATFORM_OPERATOR: "The platform operator account cannot be erased from this page.",
  NAME_TAKEN: "This name is already used.",
  POLICY_VERSION_MISMATCH: "The consent text changed in the meantime. The page will reload it; please read it and decide again.",
  DEVICE_REVOKED: "The demo device was switched off. Create demo data again.",
  RATE_LIMITED: "Too many requests in a short time. Please wait a moment and try again.",
  ANALYSIS_RATE_LIMITED: "You have asked for many analyses in a short time. Please wait a little and try again.",
  ANALYSIS_NOT_CONFIGURED: "The analysis service is not set up on this server. Nothing was analysed.",
  ANALYSIS_UNAVAILABLE: "The analysis service cannot be reached or did not answer in time. Nothing was stored. Please try again in a minute.",
  ANALYSIS_BAD_RESPONSE: "The analysis service sent an answer that failed our safety checks, so it was thrown away. Nothing was stored.",
  INTERNAL_ERROR: "Something went wrong on the server. Nothing was changed that you can see. Please try again later.",
  VALIDATION_FAILED: "Some of the details are not valid.",
};

/** What a failed call looks like to the person: a title, a text, optional list of field problems and the request id. */
export function describeError(err, context = {}) {
  if (!err || typeof err !== "object") return { title: "Something went wrong", text: "An unknown error happened.", fields: [], requestId: null };
  const requestId = err.requestId || null;
  if (err.network) {
    return {
      title: "The server cannot be reached",
      text: "Check your internet connection. If the server has been idle, it can need up to 30 seconds to wake up: wait a little and try again.",
      fields: [], requestId,
    };
  }
  if (err.timeout) {
    return {
      title: "The server took too long",
      text: "No answer came in time. The server may be waking up after a pause. Please try again in a moment.",
      fields: [], requestId,
    };
  }
  if (err.status === 401 && context.signingIn) {
    return { title: "Sign-in failed", text: "The e-mail address or the password is not correct.", fields: [], requestId };
  }
  if (err.status === 429) {
    const wait = Number.isFinite(err.retryAfter) && err.retryAfter > 0 ? ` Try again in about ${Math.ceil(err.retryAfter)} seconds.` : "";
    return { title: "Slow down a little", text: (BY_CODE[err.code] || BY_CODE.RATE_LIMITED) + wait, fields: [], requestId };
  }
  const fields = Array.isArray(err.errors)
    ? err.errors.filter((e) => e && typeof e === "object").map((e) => ({ field: String(e.field ?? ""), message: String(e.message ?? "") })).slice(0, 8)
    : [];
  if (err.code === "VALIDATION_FAILED" && context.clockHint) {
    return { title: "The details were not accepted", text: BY_CODE.VALIDATION_FAILED + " " + context.clockHint, fields, requestId };
  }
  const text = BY_CODE[err.code];
  if (text) return { title: titleFor(err), text, fields, requestId };
  if (err.status >= 500) return { title: "Server problem", text: BY_CODE.INTERNAL_ERROR, fields, requestId };
  return { title: "The request was not accepted", text: err.detail ? String(err.detail) : "The server refused the request.", fields, requestId };
}

function titleFor(err) {
  if (err.status === 503 || err.status === 502) return "The analysis could not be made";
  if (err.status === 403) return "Not allowed yet";
  if (err.status === 409) return "Conflict";
  if (err.status === 400) return "The details were not accepted";
  return "Something went wrong";
}

/** The error codes this screen has its own words for (a test compares them with the codes the backend can send). */
export function knownErrorCodes() {
  return Object.keys(BY_CODE);
}
