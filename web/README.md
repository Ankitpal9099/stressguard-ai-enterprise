# StressGuard web screen (test copy)

A small website for the StressGuard backend: **sign in or create an account, give two consents, add data (your own Bluetooth heart-rate band; made-up demo data only if you switch it on), press "Analyse", read the result.** The page shows **real data only** by default. It is plain HTML, CSS and JavaScript (ES modules). There is **no build step and no npm package**: the files in this folder are the files that are served.

> **Not a medical device.** The screen shows a wellness indicator that compares a few body signals with the person's own usual resting state. It is not a diagnosis and must never be used for decisions about work, pay or discipline. The calculation is a fixed formula, not a trained model; nobody has measured how accurate it is for real people.

## What it does

| Screen and part | What the person does | What the screen calls |
|---|---|---|
| Sign-in page | create an account (individual only) or sign in | `POST /auth/register`, `POST /auth/login`, `POST /auth/refresh`, `POST /auth/logout` |
| Privacy and account: consent | two separate switches, both off by default: *keep my summaries* and *analyse my summaries and keep the result* | `GET /consents`, `PUT /consents/{purpose}` |
| Devices and data: your own band | reads a Bluetooth heart-rate band with the browser's Web Bluetooth (heart rate and beat gaps), makes one summary per finished minute (average heart rate, heart-rate variability when the beat gaps are clean), labelled `MEASURED`, stored on a `BLE_HEART_RATE_BAND` device. A tick box first says what is stored and that it can be erased | `POST /devices`, `POST /biometrics` (a minute at a time) |
| Devices and data: demo data (hidden until switched on with "Show made-up demo data too") | makes up one person: 7 earlier resting days and the last 15 minutes (1,065 one-minute summaries), always labelled `SIMULATED`, stored on a demo device | `POST /devices`, `POST /biometrics` (batches of at most 1,000) |
| Home: analyse | asks for an analysis of the last 15 minutes | `POST /analyses` |
| Home: result | dial 0 to 100, what each signal did to the number, unusual readings, a trend with a plain one-day guess, general ideas, the disclaimer | (same answer) |
| History: saved results | list, open one, delete all (with a confirmation box) | `GET /predictions`, `DELETE /predictions` |
| Privacy and account: your account and data | **Download my data**: one JSON file with everything stored about the person. **Delete my account**: password and the word `DELETE`, then every reading, summary, result, device, consent and session and the account itself are erased (an account that was the only one of its organisation also loses the organisation's name). The band is disconnected first and the form is removed from the page on sign-out | `GET /me/export`, `POST /me/erasure` |

What it does **not** do: read anything except a standard Bluetooth heart-rate band (no breathing, skin temperature, skin conductance, steps; no watch), erase the security log or the hosting provider's backups, send e-mail, reset a password, ask for a second factor. The screen says so at the bottom of the page.

## Honest rules the code follows

* Made-up data is always `SIMULATED` and says so everywhere. Band readings are `MEASURED`. The two are never mixed in one analysis. The option for real readings is disabled while none are stored.
* **Band readings are never invented or filled up.** A minute with readings in fewer than 30 of its 60 seconds is skipped and counted. A signal the band does not report stays empty. Variability (RMSSD) is only added when the minute has at least 30 beat gaps and at least 80 % of their successive differences survive the clean-up (gaps of 300 to 2000 ms, no jump above 20 %, result at most 250 ms).
* Nothing is invented on the page. A number on the screen is a number the backend sent. "Not enough data" is shown as "not enough data", with the reason.
* The state (consents, how much data, saved results) is always read back from the server, never assumed.
* Errors are shown in plain English with the request id. A wrong password never says whether the e-mail exists.

## Design system (U0 and U1 of `documentation/audit/UX_ROADMAP.md`)

* **Two themes, both measured.** Dark is the default for a device that asks for dark (`#0B0F17` page, `#42D6C5` accent); light is for a device that asks for light. The header button cycles **Auto, Dark, Light**. Auto follows the device. Every colour is a token in `styles.css`; a test fails if a colour literal appears anywhere else.
* **Contrast is a test, not a promise.** `test/contrast.test.mjs` reads both themes from `styles.css` and checks 33 text pairs (4.5:1) and 21 shape pairs (3:1) in each theme (108 pair checks) plus 7 guards (the dark palette is the asked-for one, both themes define the same tokens, no colour literal outside the token blocks, spacing is a 4 px scale; 115 tests in all). Text on a bright button is dark in the dark theme, white on a deep colour in the light theme.
* **Type and space.** System fonts first (Inter is named in the stack but **no font file is loaded**, so the content policy stays closed). Spacing is a 4 px scale, controls are at least 44 px high, focus rings are 3 px, reduced motion switches the shimmer and spinner off, forced-colours still works.
* **The one thing kept on the device** is the theme word (`sg-theme`: `dark` or `light`; Auto removes it). It is a display preference, holds nothing about the person, and lives only in `js/theme.js` and `js/theme-init.js`. The security test still bans `localStorage` in every other file and checks that these two write nothing else.
* **Not built yet** (waiting for the screens that use them, so no part ships unused): toast, bottom sheet and a fifth menu item (Scan, AI chat, Baseline have no feature behind them yet).
* **Real data only (built and tested on this computer on 2026-12-28; pushed as `1dcc082` and deployed live on 2026-12-28; not yet opened live with a person).** By default the page shows, counts, charts and analyses only real data (`MEASURED` from your own band, `USER_ENTERED`). Made-up demo data (`SIMULATED`) stays in the account if it was ever made, but it is left out of every screen until you press "Show made-up demo data too" on Devices and data; "Back to real data only" hides it again. The choice is kept in memory only (a reload or a sign-out hides made-up data again; nothing is written to the device). What is left out is said in words on Home and History ("Made-up demo data is hidden: ... It is not deleted."), and the info panel shows the made-up count as "(hidden)". Limits: the server cannot filter saved results, so while made-up data is hidden the newest 100 saved results are loaded and filtered by the page; hiding is not a privacy control (the data is still stored, exported and erased with the account); "Delete all my saved results" deletes every saved result, also the hidden ones, and its question says so. See `documentation/TESTING.md` 13k.
* **Info panel and notification centre (built, pushed and deployed 2026-12-27; checked live with one made-up person).** The info panel is a column on the right from 84 rem (1344 px) and a fold-out under the screen on narrower ones; it explains the screen and shows where your own data stands, read from what the page loaded (it says "Loading..." until then). The bell in the header opens a list of up to 30 **real events of this visit** (a consent saved, data added, band connected or lost, analysis saved, results deleted, a file downloaded, the server not answering). It is in memory only: nothing is stored on the device or sent, there are no push messages, and the list is emptied on sign-out.

## Screens and navigation (U2 of `documentation/audit/UX_ROADMAP.md`; deployed 2026-12-27)

* **Five screens, one shown at a time** (the fifth, `#/checkin`, was deployed live on 2026-12-28 together with the backend that it needs; it has **not yet been used live with a person**), chosen by the address fragment: `#/home` (your path, analyse, result), `#/devices` (your own band, demo data), `#/history` (saved results), `#/checkin` (sleep and mood notes, typed in by you), `#/account` (consents, download, delete). Only screens that work today are in the menu. Nothing else in the address is accepted: an unknown fragment goes Home, and the router never reads the query string, builds HTML or uses the network (`js/nav.js`, checked by `test/nav.test.mjs` and `test/security.test.mjs`).
* **Menu:** a bar at the bottom on phones (60 px high links, room for the home indicator), a side menu from 720 px that a button collapses to icons and words below them or expands (wide by default from 1100 px; the choice is kept in memory only).
* **Keyboard and screen reader:** the focus moves to the heading of the new screen after a menu link or the back button, the current link has `aria-current="page"`, the tab title names the screen, the skip link still works.
* **Start-up splash:** only while a stored session is restored; its two lines show the real server and session answers (no fake progress).
* **Result layout** follows the width of the result card (container queries), because the side menu takes room from it.

## Home overview (U3, first part; deployed 2026-12-27)

* A greeting, a **ring** for the latest saved result, **bars** for the last saved results (from two) and **five signal cards** (heart rate, HRV, breathing, skin temperature, skin conductance) at the top of Home.
* Everything is drawn from the person's own stored summaries and saved results: a value that was never stored is not drawn, a gap in the data is a gap in the line, nothing is smoothed or guessed, every picture has its numbers in words, every card shows its basis (SIMULATED, MEASURED or USER_ENTERED), and the signal cards follow the data choice in Analyse (the two kinds are never mixed).
* Not built (no data or feature behind them): mood or sleep charts, recovery, activity, voice or chat, camera scan, a connected-device card.

## Security choices (and their limits)

* The page may only talk to one address: the backend in `config.js`. The address is **not** read from the page address, so a link cannot point the page at another server.
* Strict content policy (`vercel.json`): `default-src 'none'`, scripts and styles only from the same site, `connect-src` only the backend, no framing, no forms posting elsewhere. There is no inline script, no inline style attribute and no `innerHTML` anywhere; every text from the server becomes a text node (`test/security.test.mjs` checks this).
* Tokens are bearer tokens kept in `sessionStorage` (they disappear when the tab closes). This is a trade-off: a script running on the page could read them. The content policy is the protection against such a script; an `HttpOnly` cookie would need backend changes and is not done.
* Refresh tokens are single-use. The screen renews once at a time (parallel calls share one renewal) and ends the session if the renewal fails.
* Signing out clears the tokens and every field of both forms.
* If the server cannot be reached while the page restores a session, the stored session is kept and the page says why. Only a real answer from the server ends the session. The status light at the top follows every call, so it never says "Server ready" while the server is gone.
* Open sign-up and unverified e-mail addresses are properties of the backend, not of this page. The band step still asks for a tick first and suggests a made-up e-mail address, so real readings are not tied to who you are. Erasing is possible (see "Your account and data"), but **the security log is append-only and stays** (times, IP address, browser text, texts the person typed such as a device name; no e-mail, name, reading or result), and nothing here can reach the hosting provider's own backups.
* Bluetooth: the header `Permissions-Policy: bluetooth=(self)` lets this page (and nobody else) use it. The page asks only for the standard heart-rate service, only listens (a test forbids every write call), asks the person to choose the band every time, and never stores or sends the band's own name or address.
* There is **no legally reviewed privacy notice**. The consent texts are short and honest, but they are not a legal document.

## Files

```
web/
├── index.html        the page (no inline script or style)
├── styles.css        the design system: tokens (colours for a dark and a light theme, spacing, radius, type, motion), components, page parts
├── config.js         the only place with the backend address
├── vercel.json       security headers (content policy etc.; sw.js has its own policy)
├── manifest.webmanifest  name, colours and icons, so a phone can install the page as an app
├── sw.js             service worker: keeps the page's own files for a start without a network
├── icons/            PNG icons for the phone (made by scripts/make-icons.py)
├── js/
│   ├── app.js        state, sign-in, the path, the five screens, saved results, the check-in
│   ├── nav.js        the five screens: address fragment, router, menu width (no library)
│   ├── checkin.js    the sleep and mood check-in: reading the form without guessing, the 28-day grid, the 7-day summary (typed-in values only)
│   ├── dash.js       the Home overview: ring, bars and signal cards with line charts (drawn from stored data only)
│   ├── info.js       the info panel: what the screen is for and where your own data stands (read from what was loaded)
│   ├── notices.js    the notification centre: a short in-memory list of real events of this visit (nothing stored or sent)
│   ├── api.js        the backend client (tokens, renewal, timeouts, error shape)
│   ├── views.js      what is drawn (dial, bars, chart, cards, table)
│   ├── format.js     numbers, dates, dial and chart geometry
│   ├── messages.js   plain-English texts for every error code
│   ├── demo.js       the made-up demo person (seeded random numbers)
│   ├── realdata.js   "real data only": what counts as real, what is left out and the words that say so
│   ├── band.js       real readings: reads one heart-rate message, cuts the stream into minutes, summarises, queues and sends them
│   ├── ble.js        the Web Bluetooth connection (choose, connect, reconnect, screen lock, stop)
│   ├── pwa.js        registers the worker and shows the "Install app" button when the browser offers it
│   ├── theme.js      the Auto / Dark / Light button (the one place that keeps a word on the device)
│   ├── theme-init.js a tiny script in the page head that sets the chosen theme before the first picture (no flash)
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
node --test "test/*.test.mjs"
```

391 tests, all passing (2026-12-28; 386 before the phone start page, 367 before "real data only", 337 before the sleep and mood check-in, 183 before the design system, 265 before the navigation, 290 before the Home overview; see `documentation/TESTING.md` sections 11 and 12). They cover: number and date formatting, the dial and chart geometry, the demo data (ranges, determinism, only `SIMULATED`, batch sizes), the backend client (bearer header, one renewal for parallel 401s, token rotation, error shapes, timeouts, sign-out), the error texts (compared with the codes the engine and backend can send), security rules (no `innerHTML`, no `eval`, no `localStorage`, content policy), page structure (unique ids, labels, headings, buttons), colour contrast (WCAG AA computed from `styles.css`) the install files (manifest, icons, the service worker run in a small fake, the headers the local server sends) and the band (message parsing, variability, the minute summaries, the send queue with offline, refusal and consent cases, and the Bluetooth connection run against a fake band with browser-like timers).

What they do **not** cover is listed in `documentation/TESTING.md` (section 9).

## Install it on a phone (an app icon, no app store)

On Android, open the test copy in **Chrome**. The page shows an **Install app** button at the top when Chrome offers it; the Chrome menu (three dots) has **Install app** too. The page then opens full screen from the home screen like an app. On an iPhone use Safari, Share, **Add to Home Screen**; the install button does not appear there (and this was **not tested** on an iPhone).

What installing gives you: an icon, a full-screen window and a page that still opens without a network. What it does **not** give you: it is the same website, so everything still needs the backend; without a connection the page says "Server not reachable right now". There is no separate Android package.

The worker (`sw.js`) stores only the page's own files, loads the newest ones when online and uses the stored ones only when the network fails. It never touches a call to the backend, so no token, no signal value and no result is ever stored by it. `sw.js` has its own, still strict, content policy (`connect-src 'self'` and nothing else) because the worker downloads its own files; the page keeps `connect-src` for the backend only.

## Put it on Vercel

See `documentation/DEPLOYMENT.md` (section 9). In short: a static project from this folder, then the backend must list the new address in `STRESSGUARD_CORS_ORIGINS`.

**Test copy:** `https://stressguard-web-woad.vercel.app` (public, open sign-up, no reviewed privacy notice; made-up data or your own band; see section 9 for what it is and is not). Vercel chose this address by itself.

## Use your own band

Needs Chrome (or Edge) on Android or a computer, the test copy over `https://`, and a band that offers the standard Bluetooth **Heart Rate** service (most chest straps; many sports watches can broadcast it). Close other apps that hold the band's connection first.

1. Sign in, switch on the first consent, tick the box under "Your own band", press **Connect band** and choose the band in the browser's list.
2. **Keep the page open, in front, with the screen on, and sit or lie still.** The page cannot collect in the background, and a band cannot tell the analysis that you are moving, so a walk looks like stress. The page asks the browser to keep the screen on (and says when the browser refuses).
3. Each finished minute is sent at once. If the server is away, finished minutes wait in memory (up to 4 hours) and are sent later. **Stop** sends what is finished and throws away the minute that was running. Closing or reloading the page loses the minute that was running and anything not yet sent.
4. **The analysis needs at least 100 minutes with heart-rate values (and 100 with variability) on at least 3 different days before it gives a number.** Until then it says "not enough data" and shows no number. Only heart rate and variability are used from a band, so the result is based on two signals.

A dropped connection is retried by itself (2, 4, 8, then every 15 seconds, 12 tries); after that the page says the connection was lost.
