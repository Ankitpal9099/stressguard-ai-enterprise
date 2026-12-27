# StressGuard web screen (test copy)

A small website for the StressGuard backend: **sign in or create an account, give two consents, make made-up demo data, press "Analyse", read the result.** It is plain HTML, CSS and JavaScript (ES modules). There is **no build step and no npm package**: the files in this folder are the files that are served.

> **Not a medical device.** The screen shows a wellness indicator that compares a few body signals with the person's own usual resting state. It is not a diagnosis and must never be used for decisions about work, pay or discipline. The calculation is a fixed formula, not a trained model; nobody has measured how accurate it is for real people.

## What it does

| Step | What the person does | What the screen calls |
|---|---|---|
| Account | create an account (individual only) or sign in | `POST /auth/register`, `POST /auth/login`, `POST /auth/refresh`, `POST /auth/logout` |
| 1. Consent | two separate switches, both off by default: *keep my summaries* and *analyse my summaries and keep the result* | `GET /consents`, `PUT /consents/{purpose}` |
| 2. Demo data | makes up one person: 7 earlier resting days and the last 15 minutes (1,065 one-minute summaries), always labelled `SIMULATED`, stored on a demo device | `POST /devices`, `POST /biometrics` (batches of at most 1,000) |
| 3. Analyse | asks for an analysis of the last 15 minutes | `POST /analyses` |
| Result | dial 0 to 100, what each signal did to the number, unusual readings, a trend with a plain one-day guess, general ideas, the disclaimer | (same answer) |
| Saved results | list, open one, delete all (with a confirmation box) | `GET /predictions`, `DELETE /predictions` |

What it does **not** do: connect a real wearable, create `MEASURED` data, delete demo summaries or accounts, send e-mail, reset a password, ask for a second factor. The screen says so at the bottom of the page.

## Honest rules the code follows

* Only `SIMULATED` data is made here, and it says `SIMULATED` everywhere it appears. The option for real readings is disabled while no such data exists.
* Nothing is invented on the page. A number on the screen is a number the backend sent. "Not enough data" is shown as "not enough data", with the reason.
* The state (consents, how much data, saved results) is always read back from the server, never assumed.
* Errors are shown in plain English with the request id. A wrong password never says whether the e-mail exists.

## Security choices (and their limits)

* The page may only talk to one address: the backend in `config.js`. The address is **not** read from the page address, so a link cannot point the page at another server.
* Strict content policy (`vercel.json`): `default-src 'none'`, scripts and styles only from the same site, `connect-src` only the backend, no framing, no forms posting elsewhere. There is no inline script, no inline style attribute and no `innerHTML` anywhere; every text from the server becomes a text node (`test/security.test.mjs` checks this).
* Tokens are bearer tokens kept in `sessionStorage` (they disappear when the tab closes). This is a trade-off: a script running on the page could read them. The content policy is the protection against such a script; an `HttpOnly` cookie would need backend changes and is not done.
* Refresh tokens are single-use. The screen renews once at a time (parallel calls share one renewal) and ends the session if the renewal fails.
* Signing out clears the tokens and every field of both forms.
* If the server cannot be reached while the page restores a session, the stored session is kept and the page says why. Only a real answer from the server ends the session. The status light at the top follows every call, so it never says "Server ready" while the server is gone.
* Open sign-up and unverified e-mail addresses are properties of the backend, not of this page. Use made-up data only.
* There is **no legally reviewed privacy notice**. The consent texts are short and honest, but they are not a legal document.

## Files

```
web/
├── index.html        the page (no inline script or style)
├── styles.css        all styles (colour variables, responsive grids, focus rings)
├── config.js         the only place with the backend address
├── vercel.json       security headers (content policy etc.; sw.js has its own policy)
├── manifest.webmanifest  name, colours and icons, so a phone can install the page as an app
├── sw.js             service worker: keeps the page's own files for a start without a network
├── icons/            PNG icons for the phone (made by scripts/make-icons.py)
├── js/
│   ├── app.js        state, sign-in, the three steps, saved results
│   ├── api.js        the backend client (tokens, renewal, timeouts, error shape)
│   ├── views.js      what is drawn (dial, bars, chart, cards, table)
│   ├── format.js     numbers, dates, dial and chart geometry
│   ├── messages.js   plain-English texts for every error code
│   ├── demo.js       the made-up demo person (seeded random numbers)
│   ├── pwa.js        registers the worker and shows the "Install app" button when the browser offers it
│   └── dom.js        a tiny element builder that only creates text nodes
├── scripts/serve.mjs a local static server that applies the same headers
├── scripts/make-icons.py  draws the PNG icons (needs Pillow; only if the dial changes)
└── test/             unit tests (node --test)
```

## Run it on this computer

Needs Node 20 or newer (no packages to install).

```powershell
cd web
node scripts/serve.mjs --port 8200 --api http://127.0.0.1:8080
# open http://127.0.0.1:8200
```

`--api` points the page at a local backend and rewrites the content policy to match; without it the page uses `config.js`. The backend must allow the page's address: start it with `STRESSGUARD_CORS_ORIGINS=http://127.0.0.1:8200`.

## Tests

```powershell
cd web
node --test test/
```

115 tests, all passing (2026-12-27). They cover: number and date formatting, the dial and chart geometry, the demo data (ranges, determinism, only `SIMULATED`, batch sizes), the backend client (bearer header, one renewal for parallel 401s, token rotation, error shapes, timeouts, sign-out), the error texts (compared with the codes the engine and backend can send), security rules (no `innerHTML`, no `eval`, no `localStorage`, content policy), page structure (unique ids, labels, headings, buttons), colour contrast (WCAG AA computed from `styles.css`) and the install files (manifest, icons, the service worker run in a small fake, the headers the local server sends).

What they do **not** cover is listed in `documentation/TESTING.md` (section 9).

## Install it on a phone (an app icon, no app store)

On Android, open the test copy in **Chrome**. The page shows an **Install app** button at the top when Chrome offers it; the Chrome menu (three dots) has **Install app** too. The page then opens full screen from the home screen like an app. On an iPhone use Safari, Share, **Add to Home Screen**; the install button does not appear there (and this was **not tested** on an iPhone).

What installing gives you: an icon, a full-screen window and a page that still opens without a network. What it does **not** give you: it is the same website, so everything still needs the backend; without a connection the page says "Server not reachable right now". There is no separate Android package.

The worker (`sw.js`) stores only the page's own files, loads the newest ones when online and uses the stored ones only when the network fails. It never touches a call to the backend, so no token, no signal value and no result is ever stored by it. `sw.js` has its own, still strict, content policy (`connect-src 'self'` and nothing else) because the worker downloads its own files; the page keeps `connect-src` for the backend only.

## Put it on Vercel

See `documentation/DEPLOYMENT.md` (section 9). In short: a static project from this folder, then the backend must list the new address in `STRESSGUARD_CORS_ORIGINS`.

**Test copy:** `https://stressguard-web-woad.vercel.app` (public; made-up data only; see section 9 for what it is and is not). Vercel chose this address by itself.
