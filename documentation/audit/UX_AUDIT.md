# StressGuard X: premium UI/UX audit

Date: 2026-12-27. Written before any redesign code. Nothing in this document changes the application.

**Question asked (fourth master prompt):** turn the application into a premium, futuristic, mobile-first wellness experience (dark and light theme, splash, onboarding, home dashboard, Bluetooth and smartwatch screens, camera scanner, digital twin, AI centre and chat, timeline, analytics, reports, settings, bottom navigation, animations, responsive layouts). The prompt's own rules: audit first, keep every working API connection, **no fake readings, no dummy buttons, no static demo values in place of backend data.**

**What was audited:** the web screen in `web/` as deployed on 2026-12-27 (commit `1d2a30d`), its 11 test files, its security headers in `web/vercel.json`, the API list in `API_DOCUMENTATION.md`, the database notes in `DATABASE_SCHEMA.md`, and my own earlier audit `X_GAP_ANALYSIS.md`. The requested colours were **measured** with a script (section 3). Nothing was tried on a phone or in a design tool.

Labels: **EXISTS** (built and tested), **PARTLY**, **MISSING**, **BLOCKED** (cannot be built honestly until something else exists; the blocker is named).

## 1. Short answer

1. **The look and the structure can be rebuilt.** A design system (colours, type, spacing, cards, buttons, rings, small charts, sheets, toasts), a dark and a light theme, a bottom navigation, a splash, onboarding and a new home dashboard are all pure front-end work. They need no new backend and no download if they stay in plain JavaScript and CSS.
2. **About half of the 20 sections cannot show real data today.** There is no camera code, no smartwatch link, no assistant, no recovery or activity data, no sleep, no stored baseline, no reports, no Hindi text. Building those screens now would break the prompt's own rule (no fake data, no dummy buttons). Section 4 says which section is real, which is partly real and which is blocked.
3. **Some things in the prompt are not possible in a web page, or are claims I should not put on screen:** a list of nearby Bluetooth devices (browsers show their own chooser), camera access (the page's security header forbids it today), voice input, "streaming" answers without a language model, a "Predict Your Wellness" tagline (the engine is a fixed formula with no measured accuracy), "Recovery" and "Activity" cards (no such data).
4. **Colours:** the requested dark palette is good. All text pairs pass 4.5:1. Two things need a rule: white text on the bright accents fails (use the dark colour on buttons), and cards are almost invisible against the page without a border (1.18:1).
5. **Every redesign step touches tests.** 183 web tests exist; the contrast test reads one theme from the style sheet, the structure test locks ids in `index.html`, the PWA test lists the 15 cached files. They must be changed on purpose, step by step.

## 2. What the web screen is today (facts)

| Topic | Today |
|---|---|
| Technology | Plain HTML, CSS and JavaScript (ES modules). **No framework, no build step, no dependencies.** 174 lines of HTML, 307 of CSS, about 2,170 of JavaScript in 10 files. |
| Structure | **One scrolling page** with two states: signed out (landing and sign-in form) and signed in (three steps: consent, data, analyse; then result, saved results, account card). **No router, no bottom navigation, no separate screens.** |
| Look | Light only (`color-scheme: light`), warm paper background `#f5f2ec`, teal `#17615e`, serif headings. No dark theme, no theme switch. |
| Language | English only (`lang="en"`). No translation layer. Error texts live in `js/messages.js`. |
| Data it can show | Consent state; counts of stored summaries; live band readings (heart rate and RMSSD one-minute windows) while a band is connected; the analysis answer (index 0 to 100, level, data sufficiency, per-signal list with the person's usual value, trend, unusual values, notes); a saved-results table and chart; basis labels (made-up, measured, typed). |
| Charts | Hand-made SVG (gauge, bars, one history chart). No chart library. |
| Motion | A pulsing dot, a spinner, a progress bar. All animation is switched off under `prefers-reduced-motion`. |
| Accessibility | Skip link, labelled fields, live regions, 44 px touch targets, visible focus ring, forced-colours rules, **about 40 colour pairs tested for contrast** (`contrast.test.mjs`), structure test for ids, labels and button names. |
| Installable app | Manifest, icons, network-first service worker (cache `stressguard-shell-v2`, 15 files). Checked as installable in headless Edge; **never tried on a real phone** (documented). |
| API use | All calls go through `js/api.js` (one place). That file does not need to change for a redesign. |

### Limits the page's own security rules put on a redesign

These are deliberate and tested (`security.test.mjs`, `vercel.json`). A redesign must respect them or change them on purpose.

| Rule | Effect on the prompt |
|---|---|
| `style-src 'self'`: **no inline `style="..."` in HTML**; styles set from JavaScript (`element.style.width = ...`) are allowed and already used | Animated rings and charts must use classes, SVG attributes and JavaScript-set values, not inline style attributes in markup. Doable. |
| `img-src 'self'` | No pictures from other sites, no `data:` images. Illustrations must be our own SVG files. |
| `font-src 'self'` | **No Google Fonts.** Either system fonts (no download) or one font file stored in the repository (a download that needs your yes and a licence check). |
| `connect-src` only the API address | No analytics, no outside chart or AI service. Good for privacy; it also means no hosted language model without a header change. |
| `Permissions-Policy: camera=(), microphone=()` | **The page is forbidden to use the camera or the microphone.** The camera scanner and voice input both need a header change, a new consent purpose and tests, not only a screen. |
| `bluetooth=(self)` | Web Bluetooth works on this page. |
| No network except the API; no tracking | No haptic or sound libraries from outside. `navigator.vibrate` exists in Chrome on Android only (not iPhone). |

## 3. The requested colours, measured

Measured on 2026-12-27 with a short script using the same formula as `web/test/contrast.test.mjs` (WCAG 2.2 relative luminance; 4.5:1 for normal text, 3:1 for parts of a picture and control edges). The script is not in the repository yet; U1 turns it into a test.

| Pair | Ratio | Result |
|---|---|---|
| Primary text `#F5F7FC` on page `#080D18` / panel `#101827` / card `#151F30` | 18.1 / 16.6 / 15.4 | pass |
| Secondary text `#9AA8BC` on page / panel / card | 8.1 / 7.4 / 6.9 | pass |
| Accent `#36D6C5` as text on page / card | 10.7 / 9.1 | pass |
| AI accent `#8B7CFF` as text on page / card | 5.9 / 5.1 | pass (the lowest text pair) |
| Success `#38D996`, warning `#FFB547`, error `#FF647C` as text on card | 9.1 / 9.4 / 5.8 | pass |
| All five accents as chart lines or rings on the card (needs 3:1) | 5.1 to 9.4 | pass |
| **Dark text `#080D18` on a bright accent button** (teal, violet, green, amber, red) | 10.7 / 5.9 / 10.7 / 11.1 / 6.8 | pass |
| **White text on a bright accent button** | 1.8 (teal), 3.3 (violet), 1.8, 1.8, 2.9 | **fail** |
| **Card `#151F30` against the page `#080D18`** | **1.18** | the card edge is invisible; a visible border or a lighter surface is needed |

**What this means for the design:** buttons filled with an accent colour must carry the dark text, never white. Cards need the "fine border" the prompt asks for (and inputs need a stronger border than cards, 3:1, so people can see where to tap). A level (low, moderate, high) must never be shown by colour alone (a word and a shape as well), for people who do not see these colours well.

**Not given by the prompt, so not measured:** the light-mode colours. U1 designs them and tests them with the same script. **Not tested:** the glow and gradient effects (decoration only; the text on top must keep its measured ratio over the whole gradient).

## 4. The 20 sections against what is real

Honest answer for each: can it be built now with real data?

| # | Section | Status | What is real today | What is blocked or must be worded differently |
|---|---|---|---|---|
| 1, 2 | Vision, design system, dark and light theme | **Can build** | Everything is front-end | Light palette to design and measure. Premium look without web fonts: system fonts (see decision UX-D4). |
| 3 | Splash with pulse ring, particles, progress, tagline | **Can build, with two honest changes** | The page really waits for the server check and for restoring a session | **Progress must show real steps** (server check, session), not a timer that pretends. The tagline "Predict Your Wellness" over-promises: the engine is a fixed formula, accuracy not measured (UX-D3). Particles: decoration, keep light. |
| 4 | Onboarding, 6 screens | **PARTLY** | Welcome, band explanation, consent (two purposes) are real | Screen 2 must say a **watch cannot be connected yet**, only a Bluetooth heart-rate band. Screen 4 (camera): **BLOCKED**, no camera feature. Screen 5 "Digital Twin": say "personal baseline" (UX-D6). Permissions are already asked at use time (the browser asks for Bluetooth only when the person presses connect). |
| 5 | Home dashboard | **PARTLY** | Index and level only when the engine has enough data (it already refuses otherwise); heart rate and HRV from the band or from stored summaries, with time and source; counts; saved results; trend arrow from stored values | **Recovery trends** and **Activity** cards: **BLOCKED**, no such data (no recovery model, no steps). Nothing else may replace them with made-up numbers; leave them out or show "not available from this device". "AI Insights" = the engine's own notes and unusual values (fixed rules), worded as that. "Camera scan status": BLOCKED. |
| 6 | Bluetooth screen with radar and nearby device cards | **PARTLY / PLATFORM LIMIT** | Connect, disconnect, automatic reconnect, live heart rate, status | **A page cannot list nearby devices**; the browser shows its own chooser. A radar over an empty list would be decoration pretending to scan. Battery: the standard Battery service can be read, but it has never been tried with a real band. Signal strength and last sync: not available. A native app (roadmap X2) is the way to a real scan list. |
| 7 | Smartwatch control centre | **BLOCKED** | Only the heart-rate band | Watches need Health Connect or a maker API, i.e. a native app (X4). Sleep and activity: nothing is measured. (Update 2026-12-28: a local build has typed-in sleep and mood notes, labelled `USER_ENTERED`; they are not measurements and make no sleep, activity or recovery card.) |
| 8 | AI camera scanner | **BLOCKED** | Nothing | No camera code, no signal processing, no consent purpose; the header forbids the camera. Roadmap X5 is a research prototype. The prompt's rules (no emotion detection, no diagnosis, show uncertainty) match mine. |
| 9 | Personal Digital Twin | **PARTLY** | Daily summaries (`/biometrics/daily`) and raw summaries can be charted as real measurements; the engine's answer lists the person's usual value per signal | The baseline is **not stored** (empty `user_baselines` table); weekly and monthly comparisons can be computed in the page from stored summaries and must be labelled "derived". Heart-rate and HRV patterns: real. Sensor reliability: the stored quality score. **Name:** "personal baseline", not a validated model of the body. |
| 10 | AI Intelligence Center | **PARTLY** | The orb, status and sensor overview are front-end; insights and predictions come from the engine (fixed formula, short damped-trend forecast, confidence = how much data, not accuracy) | The chat part is **MISSING** (roadmap X9). Prediction cards must say "estimate by a fixed formula" and show its limits. |
| 11 | Wellness timeline | **PARTLY** | Stored summaries carry a basis (measured, simulated, typed, unavailable gap); analyses are derived; the forecast is predicted | No camera scans, watch syncs or sleep records exist. "Estimated" has no source today. Date filters are easy. |
| 12 | Advanced analytics | **PARTLY** | Daily, weekly and monthly views from stored data; quality score; baseline deviation from the analysis | Device comparison: only one device kind exists. Charts: custom SVG with tooltips, zoom, legends and empty states are feasible without a library. |
| 13 | AI wellness chat | **BLOCKED** (assistant missing) | Nothing | Without a language model it can only answer from fixed templates over the person's own numbers (that can answer the five example questions); it must say so. **No fake typing or streaming** for pre-written answers. **Voice input**: the microphone is forbidden, and Chrome's speech recognition sends audio to a cloud service: a privacy decision, recommended **not now**. |
| 14 | Reports (daily, weekly, monthly, baseline, sensor history) | **MISSING** | The `reports` table exists and is empty | A first honest version: a print-ready report page the person turns into a PDF with the browser's print function (no data leaves the device, no library). A designed server-made PDF is a later step. Every report must say "not a medical diagnosis" and label each number's basis. |
| 15 | Profile and settings | **PARTLY** | Name, consents, devices list and revoke (API exists), export and erase (done), change password (API exists) | Notifications: none existed when this was written; an in-page list of the visit's real events was built later (2026-12-27, local only), push messages still do not exist. Second factor, password reset: missing. **Hindi:** not started; needs every string translated and **read by a person who reads Hindi well** (UX-D5). Theme setting: new. |
| 16 | Bottom navigation: Home, Devices, Scan, Twin, AI | **PARTLY** | Home, Devices (the band), Twin (baseline) can work | **Scan** and **AI** would be dead buttons today. The prompt forbids dummy buttons. Recommendation: show only destinations that work; the central action is "Measure" (connect and analyse) until the camera exists (UX-D2). |
| 17 | Micro-interactions, haptics, reduced motion | **Can build** | Reduced-motion rule exists | Haptics only where `navigator.vibrate` exists (Android Chrome, not iPhone). Bottom sheet = the `<dialog>` element. "Smooth on mid-range Android": **only the Pixel 7a is available**; I can throttle the CPU in a desktop browser but cannot claim mid-range phones were tested. |
| 18 | Responsive: small and large phones, foldables, iPhones, tablets, desktop | **Can build, cannot fully verify** | CSS layout work | **No iPhone, tablet or foldable is available.** Checks would be browser emulation (widths from 320 to 1440) and the one Pixel 7a. State exactly that. |
| 19 | UI/UX quality rules | **Can build** | The test habit exists (contrast, structure, security) | Add tests for both themes, for text sizes, and for "every number on the dashboard comes from a stored value". |
| 20 | Implementation requirements | **Followed here** | `js/api.js` stays; views are already small functions | Test on a real phone: only after your yes to install and use the Pixel 7a (the live page is public, no download needed). |

## 5. Risks of a redesign

| Risk | Why it matters | How it is handled |
|---|---|---|
| **Fake-looking data** | A premium dashboard tempts empty tiles to look "alive". | Each tile shows a value, time and source from stored data, or an honest empty state. A test fails if a tile shows a number with no stored source. |
| **Dead buttons** | Five-item navigation, "Scan", "AI", radar, voice. | Only working destinations are shown (UX-D2). |
| **Over-claiming** | "Predict", "Digital Twin", "AI Insights" suggest a validated model. | Wording in UX-D3 and UX-D6; the engine's model card stays one tap away. |
| **Alarm and diagnosis** | Red glowing rings can read as a warning about health. | Level words stay neutral ("further from your usual"); the not-a-medical-device note stays visible; no colour-only meaning. |
| **Broken tests, broken installable app** | New files must join the service worker's list; ids move. | Each phase changes the tests on purpose and keeps the security tests unchanged unless a header is changed with your yes. |
| **Weight and speed** | Particles, glow, blur cost battery on cheap phones. | Few elements, CSS animation only, off under reduced motion, measured on the Pixel 7a and with a throttled desktop run, not claimed beyond that. |
| **Hindi quality** | Machine-made Hindi in a health-related app can be wrong or rude. | A person who reads Hindi well reads every string before release (UX-D5). |

## 6. What is not covered by this audit

- No design tool was used and no mock-up was drawn. The prompt's colours and sections are taken as the brief.
- No real phone, tablet, foldable or iPhone was used. The installable app has never been tried on a phone.
- No accessibility scanner (for example axe) was run; it is a download that needs your yes. The existing tests cover contrast, labels and structure only.
- No performance measurement (for example Lighthouse) was run.
- Licences of any font or icon set are not checked (none is proposed without your yes).
