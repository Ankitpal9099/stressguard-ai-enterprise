# StressGuard X: premium UI/UX roadmap

Date: 2026-12-27. Written after `UX_AUDIT.md`. A plan, not a promise: nothing here is built. Sizes: S (a few hours), M (about a day), L (several days of work). They are guesses.

**Rules that apply to every phase** (from your prompts and from this repository):

- No fake readings, no default value shown as a measurement, no dummy button. A tile shows a stored value with its time and source, or an honest empty state.
- Every number on a dashboard carries its basis: MEASURED, USER_ENTERED, SIMULATED, DERIVED (worked out in the page from stored values) or UNAVAILABLE.
- No medical or diagnosis wording, no accuracy claim, no "AI" claim for fixed templates or a fixed formula.
- `js/api.js` and the backend stay as they are unless a phase says otherwise and you agree.
- A phase ends with: tests run and reported with real numbers, a browser run on the local stack, screenshots checked at several widths, documents updated. **Committing, pushing and deploying each need your separate yes.**

## Decisions I need (my recommendation first)

| # | Question | Recommendation | Why |
|---|---|---|---|
| UX-D1 | Keep plain JavaScript and CSS, or move to a framework (React and a build tool)? | **Keep plain JavaScript.** | No download, strict security header stays, the 183 tests stay useful, and the same files can later be wrapped in an Android app (roadmap X1). A framework means many downloads, a rewrite of every view and of most tests. |
| UX-D2 | Bottom navigation: only destinations that work, or all five (Scan and AI as "not available yet" pages)? | **Only what works.** Today: Home, Devices, Measure (central), Baseline, Account. Scan and AI appear when they exist. | The prompt forbids dummy buttons. |
| UX-D3 | Tagline and product words | Replace "Predict Your Wellness" with a claim that is true today, e.g. "Understand your body signals against your own baseline." Keep "Not a medical device" visible. | The engine is a fixed formula, accuracy unmeasured. |
| UX-D4 | Fonts | **System fonts** (no download). A premium look comes from spacing, size and weight. One stored font file later, only with your yes and a licence check. | `font-src 'self'`, and no download is needed. |
| UX-D5 | Hindi | Build the translation layer in U7; **you or someone you trust who reads Hindi well must read every string** before it goes live. | Wrong health-related Hindi is worse than none. |
| UX-D6 | Names: "Personal Digital Twin" or "Personal baseline"? Product name "StressGuard" or "StressGuard X"? | "Personal baseline" on screen (the prompt's words can stay as the section title only once a validated model exists). Name: your choice. | "Twin" suggests a validated body model. |

## Phases

### U0. Decisions and the palette test (S)

**Status (2026-12-27, pushed and deployed): done for the palette test; decisions UX-D1 to UX-D6 still unanswered, so the recommended defaults were used** (plain JavaScript, system fonts, no unused navigation). The test is `web/test/contrast.test.mjs` (111 checks, both themes).

Settle UX-D1 to UX-D6. Turn the colour script from `UX_AUDIT.md` section 3 into a test that reads both themes. **Done when:** the decisions are written into this file; the test runs and reports real ratios.

### U1. Design system and themes (M)

**Status (2026-12-27, pushed and deployed): mostly done.** Built and tested: tokens, dark palette as asked in the fifth prompt, a measured light palette, the Auto / Dark / Light button, buttons, cards, fields, badges, skeleton, empty, progress, dialog, focus ring, reduced motion, forced colours, 44 px controls. **Not built yet:** toast, bottom sheet and tab bar (they arrive with the screens that use them, phase U2 onwards). Browser-checked at six widths in both themes in one headless Edge; **no real phone, no iPhone, no tablet, no screen reader was used.**

- Design tokens in CSS: colours (the requested dark palette; a light palette designed and measured), spacing, radius, type scale (system fonts), shadows, motion durations. Dark by default for new users unless the phone asks for light (`prefers-color-scheme`); a theme setting stored on the phone only.
- Components: card, button (dark text on bright fills), chip with word and shape for each status, ring, mini chart (SVG), skeleton, toast, bottom sheet (`<dialog>`), tab bar, empty state, error state.
- Rules: 44 px touch targets, minimum body text 16 px, focus ring in both themes, reduced motion respected, forced colours still work.
- **Tests:** contrast for both themes (text 4.5, shapes 3, borders of fields 3); structure test kept; a test that no `style="` appears in HTML.
- **Done when:** the existing three-step page looks right in both themes with no behaviour change, all old tests still pass, new ones pass.
- **Leaves unfinished:** navigation, new screens.

### U2. App shell and navigation (M)

**Status (2026-12-27, pushed and deployed): done for the four screens that exist today.** Built: four screens (Home, Devices and data, History, Privacy and account), menu (bottom bar on phones, side menu from 720 px with a collapse button), router by address fragment, honest start-up splash, screen fade (off under reduced motion), "Your path" card, focus and title handling. **Not built, on purpose (UX-D2):** toast, bottom sheet, a fifth item (Scan, AI chat, Baseline have no feature yet). **Added afterwards (2026-12-27, pushed and deployed; checked live with one made-up person):** the right-hand info panel (a column from 1344 px, a fold-out under the screen on narrower ones; `js/info.js`) and an in-page notification centre with a bell in the header (real events of the visit only, in memory; `js/notices.js`); 337 unit tests, browser 33 of 33 and 16 of 16, details in `TESTING.md` section 13h. 290 unit tests, 40 of 40 browser checks (headless Edge, both themes, six widths), older checks re-run; details in `TESTING.md` section 12. **No real phone, iPhone, tablet or screen reader was used; the signed-in screens were run live once with a made-up person (45 of 45 checks).**

- Bottom navigation (UX-D2), router by address fragment, state kept between screens, page transitions (cross-fade, off under reduced motion), honest splash (progress = real steps: server check, session restore), the old flow moved into screens without losing any feature.
- **Tests:** every destination reachable by keyboard; back button works; service worker file list updated and tested (`pwa.test.mjs`); sign-out clears state.
- **Done when:** a browser run walks every destination and finds no console error and no dead button.

### U3. Home dashboard (M)

**Status (2026-12-27, first part pushed and deployed and opened live once with a made-up person, 10 of 10; the text-size pass is deployed too):** an "Overview" at the top of Home: ring for the latest saved result, bars for the last saved results, five signal cards (heart rate, HRV, breathing, skin temperature, skin conductance) with newest value, a line chart of the newest 3 hours and a plain comparison in words (no arrows). Empty state for a new person. **Not built:** data quality score inside the ring, connected-device card, timeline preview, weekly trend from daily summaries, live values from the band on the cards (the cards read stored summaries). Recovery and activity stay out (no data). See `documentation/TESTING.md` section 13.

- Ring: shows the index only when the engine says there is enough data; otherwise "Not enough data yet" and what is missing (this wording already exists in the engine's answer). Inside: latest heart rate with time and source, status word, data quality (the stored quality score).
- Cards: **Heart rate** and **HRV** (stored or live), each with unit, trend arrow (computed from stored values, labelled), a mini chart from the real series, time, source, basis. **Recovery** and **Activity** are left out (no data). A "Trend of your index" card uses the saved analyses.
- Connected devices (from the device list), today's timeline preview, weekly trend (from daily summaries). Empty states for a new person.
- **Test that matters:** a fixture-driven test that renders the dashboard from known stored values and proves that every number shown can be found in the fixture, and that an empty fixture shows no number at all.

### U4. Devices (the band) (S to M)

- Clear states: no support in this browser, ready, choosing, connecting, connected, signal lost and retrying, stopped. Reconnect, disconnect, details (what the band reports, what it cannot).
- **No radar over a fake scan list.** The button says "Choose a band" and opens the browser's own chooser. A calm animation may show only while the chooser or the connection is really in progress.
- Battery level only if a real band answers the standard Battery service (never tried; needs a real band, so it ships as "not shown" if it fails).
- **Needs from you:** a real Bluetooth heart-rate band to test with (still none tried with this platform).

### U5. Personal baseline screen (M to L)

- Charts from real stored data: heart rate and HRV by day, daily variation, week against week, month against month (derived in the page, labelled), the baseline range the engine reports, sensor reliability from stored quality scores. Measured, derived and predicted values use different markers and a legend.
- Minimum data rules shown in words (the engine needs at least 100 resting minutes on 3 days).
- Possible later: store the baseline on the server (migration, API, tests). Not in this phase.

### U6. Timeline and analytics (L)

- Vertical timeline of stored summaries (grouped), analyses and forecasts, with the five markers (measured, estimated where a source exists, derived, predicted, missing) and date filters.
- Analytics: daily, weekly, monthly; interactive tooltips, date range, zoom, legends, accessible text alternatives (a table under each chart), empty states. Custom SVG, no chart library.
- **Tests:** keyboard access to chart points; tooltip text equals the stored value; table equals chart.

### U7. Settings, Hindi, reports (L)

- Settings: profile name, consents, devices (list, revoke), export, erase, change password, theme, language.
- Hindi: translation layer for every string, proofread (UX-D5), right-to-left not needed. Numbers and units unchanged.
- Reports: print-ready pages (daily, weekly, monthly, baseline, sensor history) that become PDF through the browser's print function; each carries data-source labels, the not-a-medical-diagnosis line and the date range. A designed server-made PDF is a separate later step.

### U8. Hardening and real-device pass (M)

- Browser runs at widths 320, 360, 390, 412, 768, 1024, 1440 in both themes, with screenshots read one by one. CPU-throttled run for animation speed. Real run on the Pixel 7a (after your yes to use it). Optional accessibility scanner and Lighthouse (downloads, need your yes).
- Honest result sheet: what was checked on which device, what was not (no iPhone, tablet, foldable).

## Not in this roadmap because the data or the feature does not exist yet

| Item from the prompt | Waits for |
|---|---|
| Camera scanner, scan screen, camera status, camera in onboarding | Roadmap X5 (camera pulse prototype), a header change (`camera=(self)`), a consent purpose, tests |
| Smartwatch control centre, sleep, activity, recovery cards | Roadmap X4 (Health Connect, native app) and X3 (data model v2). Update 2026-12-28: typed-in sleep and mood notes exist in a local build (screen "Check-in", `USER_ENTERED`, no score); they do not replace the measured sleep and recovery cards named here |
| Real list of nearby Bluetooth devices, signal strength | A native app (X2) |
| AI chat, assistant orb that answers, streaming answers, chat history, voice input | Roadmap X9 (assistant design choice and its privacy decision); microphone header and a privacy decision for voice |
| Push notifications, notification settings (the in-page list of this visit's events exists, see above) | A native or push setup and a consent purpose |
| Server-made designed PDF reports | A report service |
| Foldable and iPhone checks | Devices that do not exist here |

## What stays true after all phases

The result is a better looking and better organised **test client** of the same honest backend. It does not become a validated medical or wellness instrument, and the document must keep saying so.
