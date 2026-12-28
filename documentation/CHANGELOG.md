# Changelog

Format: newest first. Version numbers are placeholders until the first release.

## Unreleased - start page on a phone (2026-12-28; web page deployed live as `stressguard-cbvhkccnn` and pushed to GitHub the same day; web page only, no backend change)

The owner asked for the page to be made better. A look at the live start page on a phone (390 px wide) showed one clear weakness: the sign-in card sat about **1,300 px down the page**, below a long explanation, so a person had to scroll past all of it to sign in. Now the order on a phone is the heading, one short paragraph, **the sign-in card**, and then the explanation (the three "how it works" points and the "What you should know first" box, unchanged, still on the page). From 940 px wide the layout is as before: the explanation on the left under the heading, the card on the right. In the page's source the order is now the same as what a phone shows, so keyboard and screen-reader order match.
- Files: `web/index.html` (the explanation is a new section `landing-more` after the card), `web/styles.css` (named grid areas, one column on a phone, two from 940 px), `web/test/landing.test.mjs` (5 new tests). No new file in the service worker list.
- Measured on a throw-away local server (headless Edge, 19 of 19 checks): the card now starts at 545 px at 360 and 390 px wide (before: about 1,300 px at 390 px), at 649 px at 320 px wide; the long text always comes after the card; no sideways scrolling at 320, 360, 390, 768 and 1,280 px; two columns at 1,280 px.
- Web **391 tests, 0 failures** (386 before). Four deliberately broken versions (long text before the card, phone areas swapped, card not spanning both rows, long text hidden) were each caught by a test.
- **Live check after the deploy:** all 24 live files identical to the local files; the same layout run against the live address gave the same numbers (19 of 19, card at 545 px on a 390 px phone); the 11 read-only start-page checks of 13l still pass (service worker active, cache v8, "Server ready", no console error).
- **Not tested:** a real phone, iPhone, Safari, Firefox, a screen reader; the signed-in screens were not changed.

## Unreleased - real data only (2026-12-28; pushed as `1dcc082`; web page deployed live the same day; web page only, no backend change)

The owner asked to see real data only. The page now **shows, counts, charts and analyses only real data by default**: readings from the person's own band (`MEASURED`) and values typed in (`USER_ENTERED`). Made-up demo data (`SIMULATED`) stays in the account if it was ever made, but it is **left out of every screen until the person switches it on** on the Devices and data screen.

### Added

- **A switch "Show made-up demo data too" / "Back to real data only"** on the Devices and data screen (`web/js/realdata.js`, new). Off is the default on every visit. The choice lives **in memory only**: a reload and a sign-out switch it off again; it is never written to local or session storage (a test checks this).
- **While it is off:** no button or text offers to make demo data (the start page and the Devices screen say so); Analyse offers only the real choice and always asks the server for `MEASURED` (the server reads real data as `MEASURED` plus `USER_ENTERED`); the Home overview and the signal cards use only real summaries and the made-up ones are not even fetched for charts (only their count, to say how many are hidden); History lists only real saved results; the path card, the info panel and the "not enough data" text no longer point to demo data.
- **What is left out is said in words, never silently:** a line on Home and History ("Made-up demo data is hidden: 1065 made-up summaries and 1 saved result made from demo data. It is not deleted.") with a link to the switch; the info panel shows "1065 (hidden)".
- **The delete question tells the whole truth.** The server deletes every saved result, also the ones that are not listed. While made-up data is hidden the question says "all your saved results: 1 shown here and 1 more that are not shown (made from demo data, or older than the newest 100)".

### Limits (kept on purpose, stated here)

- The server cannot filter saved results by data kind, so while made-up data is hidden the page loads the newest **100** saved results and filters and pages them itself. If there are more than 100, the line says how many older ones were not checked. This was unit-tested, **not tried in a browser with more than 100 results**.
- Hiding is a display choice, not a privacy control: the made-up summaries are still stored, still in the data export and still removed by the erasure.
- A band cannot supply breathing, skin temperature, skin conductance or steps: those cards stay empty, as before. No page creates `USER_ENTERED` summaries, so that row is zero unless something else stored them (counted in unit tests only).
- The Notifications list keeps this visit's events, also "Added N made-up summaries" from before the person switched back; they are true events of the visit.

### Found by the tests and fixed in this change

- **Late answers drew into the page after sign-out.** An answer that arrived after "Sign out" redrew the last person's overview, History and info panel into the hidden page (found when the new browser run switched and signed out in the same moment). The five drawing functions now stop when nobody is signed in. This is an older fault of the same kind as the one that the sign-out clean-up of 2026-12-27 fixed; it was not caused by the switch.
- **Sign-out left the path, band, data, analyse, History, result and consent boxes filled** (hidden, until the next sign-in). They are emptied now (older fault).
- **A race I found while writing the break-it run:** a demo analysis that finished after the person had switched made-up data off would have been drawn onto Home. Fixed (the result is saved but not drawn; a note says so); a unit test and a browser check were added.

### Tests

- Web **386 tests, 0 failures** (367 before; 19 new in `realdata.test.mjs`; two older tests changed on purpose: the number of cached files 22 to 23, and the list of old caches; the cache name is now `v8`). Five deliberately broken copies of `realdata.js` (basis not forced, filter widened, made-up data counted while hidden, the "older ones" line dropped, the page number not kept inside the list) were run against the tests and every one was caught.
- Browser run on the local stack: the new driver **47 of 47**, the break-it driver **16 of 16**; the older drivers, run again on the final code, **dash 16 of 16, info 33 of 33, nav 40 of 40, check-in 59 of 59, account 32 of 32, band 27 of 27**. The older drivers had to be changed on purpose: they now press "Show made-up demo data too" first, four expected texts changed (the info panel's zeros, the bell's two entries, the Home path wording), and two of them now wake the headless browser after a dialog click (the same dialog-event quirk as in 13j). The first runs had failures; `TESTING.md` section 13k lists them.
- The real-data checks used **test records posted to the local throw-away stack**: the demo builder's output relabelled `MEASURED` on a band-type device. **No real band was used in this run**, and these records are not real measurements; they only show what the page does with data that is labelled real.

### Not tested

- A real phone, a real band with this switch, tablet, iPhone, Safari, Firefox, a screen reader, Lighthouse and axe; more than 100 saved results in a browser; the live copy. Because only the web page changed, the backend (302 tests, last run before this change) was not run again.

## Unreleased - sleep and mood check-in (2026-12-27/28; pushed as `1dcc082`; web page and backend deployed live on 2026-12-28; V9 applied to the live database; not yet used live with a person)

The owner asked for a "Sleep and mood check-in". The scope was cut to what can be done honestly: **sleep and mood only, typed in by the person**. Activity was left out (nothing measures it here), and there is **no "recovery", "readiness" or "sleep" score**: a number made from two typed answers would look like a measurement and is not one. The stress analysis does not read these notes.

### Added

- **Database `V9__wellness_checkins.sql`.** Table `wellness_checkins` (one row per person and day; hours slept 0 to 24, sleep quality 1 to 5, mood 1 to 5, at least one of the three; `source` can only be `USER_ENTERED`), row-level security that needs both the organisation and the person (forced), the application role may select, insert and delete and update only the three answers, the version and the time; the fourth consent purpose `WELLNESS_CHECKIN`; three permissions for the five roles that are people (never the platform operator); `erase_person` re-created so that it also removes the notes and counts them.
- **API** (50 endpoints now, 47 before): `PUT /api/v1/checkins/{day}` (needs the new consent; 201 for a new day, 200 for a replaced one; saving again replaces the whole day), `GET /api/v1/checkins` (newest first, paged, `from`/`to`; needs no consent), `DELETE /api/v1/checkins/{day}` (needs no consent). A new strict reader (`WholeNumber`) refuses `2.5`, `3.0`, `"3"` and `true` for the two 1-to-5 answers instead of rounding them.
- **Data rights:** the export lists the notes (`checkins`); the erasure deletes them and says how many ("10 sleep and mood notes").
- **Web screen "Check-in"** (`web/js/checkin.js`, new; fifth entry of the menu): a form for one day (hours, how well, mood), a grid of the last 28 days in seven weekday columns (the mood is a number and a bar length in each cell, never colour alone; the whole day is in the cell's name), a plain summary of the last 7 days that says how many days and nights it covers, a question dialog before a delete, words that say the notes are typed in and not measured. With the consent off the form is greyed out and has no save button, but a saved day can still be looked at and deleted. A third switch on the Privacy and account screen; two new rows in the info panel; the bell lists saved, replaced and deleted notes. Cache `stressguard-shell-v7`, 22 files.

### Found by tests and fixed in this change

- The application's JSON reader turned a mood of `2.5` into `2` and stored it (answered 201). Found by `CheckinApiTest`; fixed with the strict reader. **The same silent rounding is expected on older endpoints** (for example the heart rate in `POST /biometrics` is a plain `Integer` with the same default reader); this was read from the code, **not tried with a request**, and those endpoints were not changed.
- A form submitted by hand while saving is switched off reached a missing save button, threw an error and left the screen busy. Found by the page break-it run; fixed (the save stops first and says "Saving is switched off"); a unit test was added.
- The day cells of the grid were too narrow at 1024 px (31.8 px) and 390 px (41.7 px). Found by the browser run; fixed (the two cards stack unless each has room). At 320 and 360 px the cells are still **36.8 and 42.6 px wide, under the 44 px target** (56 px high; the whole day is also in the cell's name).

### Tests

- Backend **302 tests, 0 failures** (285 before). Web **367 tests, 0 failures** (337 before). Browser run on the local stack **59 of 59** (5 runs passed after the driver was fixed; see `TESTING.md` 13j for the failures that were the driver's own and for the dialog event that a headless browser does not always deliver). Server break-it 64 of 65 as expected (the 65th was a wrong guess of mine, see `TESTING.md`); page break-it 12 of 12.

### Not tested

- A real phone, tablet, iPhone, Safari, Firefox, a screen reader, Lighthouse and axe; the change of day near midnight far from UTC; load; `V9` on the live Neon database; the live copy. The application has no limit on the size of a request body of its own (a 2 MB body was accepted on the check-in endpoint).
- **Limits kept on purpose:** no retention period for the notes yet; the consent text is short and not legally reviewed; the notes are health-related data in plain columns, like the readings.

## Unreleased - right-hand info panel and notification centre (2026-12-27; built and tested on this computer, pushed as `f62a9f6`, then deployed live and checked there, see `TESTING.md` 13i)

The owner asked to finish the eight features that were listed as "not built yet". Two of them can be built honestly from real data and are in this change. The other six need a decision, an account, a device or data that only the owner can give; they are listed at the end of this entry, not faked.

### Added

- **Info panel** (`web/js/info.js`, new). A column on the right from 84 rem (1344 px) wide, always open; on narrower screens a fold-out under the screen (closed on a fresh load, its heading is a 44 px button). It follows the screen (Home, Devices and data, History, Privacy and account, one honest text each, the same limits as the footer), shows **"Your data right now"** read from what the page loaded from the server (two consents On or Off, made-up summaries, real readings and typed values, newest stored summary, saved results, the kind of data the analysis uses; every number says "Loading..." until it is loaded and shows a real zero when nothing is stored), the scale words (the same text as next to the gauge, tested) and what the score is not. It makes no request of its own. The router (`js/nav.js`) got an optional `onChange(id)` callback for it.
- **Notification centre** (`web/js/notices.js`, new). A bell in the header (signed in only) with a count that is part of its accessible name ("Notifications, 2 new"), and a panel (Close button, Escape, click elsewhere; focus goes to the panel title and back to the bell). The list holds up to 30 **real events of this visit**, newest first, each with a word for its kind (Done, Note, Problem) as well as a colour: consent turned on or off, demo data added (with the number the server stored), band connected, lost or session ended (with minutes stored or not sent), analysis saved (index and level), not enough data, analysis failed, saved results deleted, data file handed to the browser, server cannot be reached, server answers again, and failures of these. **It is not a message service, and the panel says so:** nothing is stored on the device, nothing is sent, no push messages reach a phone; the list is emptied on sign-out and at the start of a visit. Nothing is listed while nobody is signed in.
- Service worker: cache `stressguard-shell-v6`, 21 files (`js/info.js`, `js/notices.js` added).

### Found by the browser run, not by the unit tests (fixed in this change)

- A new notification style used the class name `notice`, which the page's "Not a medical device" banner already uses: the banner became **3,675 px tall**. The new classes are now `log-*`, and `test/classnames.test.mjs` (new) fails if a class made by these two modules is used anywhere else or has no style.
- On phones (up to 520 px) the header was `position: static`, so the notification panel was placed one screen height down. It is now `position: relative` (still not sticky); the panel is placed right under the header and its height keeps it above the bottom menu (checked at six widths).

### Tests

- New: `notices.test.mjs` (9), `info.test.mjs` (7), `classnames.test.mjs` (3); more in `nav.test.mjs` (2), `structure.test.mjs` (1), `typography.test.mjs` (1); the worker test now expects 21 files and cache v6. **337 web tests in total, all pass.** Break-it: **11 of 11** deliberate breaks caught (list cap, empty entry, unread count, a guessed 0 instead of "Loading...", different scale words, the class-name clash, sign-out leaving the panel, events while signed out, missing offline file, router callback, bell text size).
- Browser run on the local stack (headless Edge, one made-up person): **33 of 33** checks (a second full run also 33 of 33; one earlier run stopped on a 40 s wait in the delete step and could not be explained afterwards, the two runs after it passed). The older overview and text-size run: see `TESTING.md` section 13h.

### Not tested

- Band events (connected, lost, session ended), the "not enough data" entry, and the data-file download entry were **not** exercised in a browser (no band, and a download writes to the Downloads folder); they are code paths only. No real phone, tablet, iPhone or screen reader. Pushed and deployed afterwards (the owner said "Commit and push", then "Yes, go live"); the live run in `TESTING.md` 13i covers the info panel and the bell on the live copy, but still not the band entries.

### Still NOT built (six of the eight; each needs something from the owner, see `documentation/audit/X_ROADMAP.md`)

- **Camera stress scan:** needs the header change `camera=(self)`, a consent purpose and volunteers for a comparison (D6, X5). Its accuracy would be unmeasured; it would be labelled experimental.
- **Smartwatch centre:** needs to know which watch the owner has (D3) and either a native Android app (Health Connect, X4) or a vendor developer account; a web page can only read a heart-rate broadcast.
- **AI chat or voice:** needs a decision between rules and templates only (recommended, not an AI) or an outside language model with its key, cost and privacy decision (D4, X9); voice also needs the microphone header.
- **Sleep, recovery and activity cards, and the mood grid:** the backend has nowhere to store them yet (data model v2, X3, a new table and migration); a band does not measure sleep or activity.
- **Hindi:** no blocker except the work and a review by a Hindi reader; backend answer texts would stay English.

## Unreleased - text size pass for the Home overview and the charts (2026-12-27; built and tested on this computer, then pushed and deployed to the live web page the same day)

The owner asked to look at the font size. Measured first (real drawn size in headless Edge, live copy, phone width 390 px): body text is 16 px, but the numbers and dates in the new bars chart were **10.5 px**, the axis labels of the trend chart **11.3 px**, the "calmer than usual" labels and the badges and chips 12 px, and the new card captions, the menu labels and the table headings 13 px.

### Changed

- Card captions and the comparison line: 13 px to 14 px. Table headings of the history list: 13 px to 14 px. Labels under the difference bars: 12 px to 13 px.
- Chart text is now sized in the picture's own units so that it is at least 12 px drawn even on a 320 px phone: bar numbers and dates 10 to 13, trend axis labels 10 to 14, gauge scale labels 11 to 13, gauge "out of 100" 12 to 13, ring caption 10 to 11.
- The bars chart is narrower (260 units, at most 20 rem wide) and shows the **last 10** saved results instead of 14, so the bigger numbers do not touch (the page now asks for the newest 10).
- Result of the change, measured in the same way on the four screens: the smallest text drawn is **12 px** (badges and chips only) at 320, 390 and 1440 px; everything else is 13 px or more, normal text 16 px.

### Added

- `web/test/typography.test.mjs` (4): nothing in `styles.css` below 12 px, only badges and chips as small as 12 px, floors for captions (14 px), table headings (14 px) and chart text (13 units), the page keeps the browser's base size. **313 web tests in total.** Break-it: 3 of 3 caught (bar numbers back to 10, captions back to 13, labels at 11).

### Not done

- Deployed live afterwards (web project only, deployment `stressguard-4c2zrwy7r`): 19 of 19 files byte-identical, worker cache still `v5` (the files changed, the list did not), installable, signed-out pages 8 of 8, the smallest text on the live sign-in page is 12 px (a badge) at 320, 390 and 1440 px, and the live stylesheet holds the new sizes. The signed-in screens were then measured live with one made-up person, erased again: 13 of 13 checks, smallest drawn text 12 px (badges and chips) on all four screens at 320, 390 and 1440 px (`TESTING.md` 13g).
- Badges and chips stay at 12 px (short upper-case labels); menu labels at 13 px.
- No real phone, no screen reader; the owner's own phone settings (system font size) were not tried.

### Checked (details in `documentation/TESTING.md` section 13f)

- 313 of 313 web tests pass; headless Edge against the local stack 16 of 16 (the 12 earlier checks plus the font sizes at 320, 390 and 1440 px on all four screens).

## Unreleased - Home overview, phase U3 first part (2026-12-27; built and tested on this computer, then pushed and deployed to the live web page the same day)

The owner showed a picture of the look wanted (dark cards, big numbers, ring charts, small charts inside cards). This part brings that look to the Home screen using only data the app really stores.

### Added

- **"Overview" at the top of Home** (`web/js/dash.js`, new): a greeting from the device clock and the person's name; a **ring** for the latest saved result (index 0 to 100, tone by level, SIMULATED / MEASURED / USER_ENTERED badge); **bars** for the last up to 14 saved results (oldest left, scale always 0 to 100, shown from two results); and **five signal cards** (heart rate, HRV, breathing rate, skin temperature, skin conductance) with the newest stored value, a line chart of the newest 3 hours of stored summaries and a plain comparison (average of the newest 5 minutes against the rest of the chart, or "about the same" within 2 percent). Everything is hand-made SVG through `h()` (no library, no innerHTML).
- **Honesty rules built in and tested:** a value that was never stored is left out (a signal that was never stored gets a card that says so and draws nothing), a gap in the data is a gap in the line (a gap is more than 2.5 times the data's own usual spacing, at least 90 seconds), no smoothing, every picture has its numbers in words (`aria-label` and the line under it), every card names its basis, the two kinds of data are never mixed (the signal cards follow the choice in Analyse), nothing at all is drawn for a person with no data (one "Nothing to show yet" card with a link).
- New pure maths in `web/js/format.js`: ring, series points, line geometry, change, bar geometry, `spanWords`, `formatDateShort`, `greetingWord`, `DASH_SIGNALS`.
- Tests: new `web/test/dash.test.mjs` (11, runs the card code in a tiny fake page), 8 new tests in `format.test.mjs`. **309 web tests in total.**

### Changed

- Service-worker cache `stressguard-shell-v5` (19 files, `js/dash.js` added); the old `v4` cache is removed at activation.
- Home has two more requests when it opens (the newest 100 stored summaries of the chosen basis, and the newest 14 saved results). They are read-only and use the same endpoints as before (`GET /biometrics`, `GET /predictions`); the backend and the engine were not touched.
- Signing out also clears the greeting (found by the browser run: the name of the last person stayed in the hidden page).

### Found by the browser run and fixed before this entry

- With the demo data the first version drew all 100 newest summaries on one time axis: 20 hours of empty time between yesterday's windows and the last 15 minutes squeezed the current minutes into a sliver. The chart now draws the newest 3 hours (all loaded summaries only if those hold fewer than 8 values).
- The first gap rule (fixed 5 minutes) sat exactly on the demo spacing; it now follows the data's own spacing.

### Not done (from the picture and the fifth prompt; do not assume)

- No mood grid, no sleep chart, no voice or chat screen, no recovery or activity card, no camera scanner, no connected-device card on Home, no weekly trend from daily summaries: the app has no data or feature behind them. Hindi, the right-hand info panel and a fifth menu item are also not built.
- Not tried on a real phone, a tablet, an iPhone or with a screen reader; no Lighthouse or axe run (not downloaded). One headless Edge only.

### Checked (details in `documentation/TESTING.md` section 13)

- 309 of 309 web tests pass. Break-it check: 7 deliberate breaks of the overview code, all caught.
- Headless Edge against the real local stack: 12 of 12 checks (see section 13), incl. both themes at six widths (contrast, 44 px controls, no sideways scroll).
- Deployed live (web project only): 19 of 19 files byte-identical, headers right, worker cache `v5`, installable, signed-out pages 8 of 8. The overview itself was then opened on the live copy with one made-up person, who was erased again: 10 of 10 checks (`TESTING.md` 13e).

## Unreleased - app shell and navigation, phase U2 (2026-12-27; built and tested on this computer, then pushed and deployed to the live web page the same day)

### Added

- **Four screens and a menu.** The old long page is now four screens, one shown at a time, each reachable from a menu and from the address (`#/home`, `#/devices`, `#/history`, `#/account`): **Home** (your path, analyse, result), **Devices and data** (your own band, demo data), **History** (saved results), **Privacy and account** (the two consents, download, delete). Only screens that work today are in the menu (decision UX-D2); nothing was added that does nothing.
- **Menu:** a bottom bar on phones (icon and word, 60 px high, room for the home indicator), a side menu from 720 px (narrow with the word under the icon, or wide with the word beside it; a button collapses and expands it; wide by default from 1100 px; the choice is kept in memory only, not on the device).
- **Router** `web/js/nav.js` (no library): address fragment chooses the screen, an unknown one goes Home, the back and forward buttons work, the skip link does not change the screen, the focus moves to the new screen's heading, the tab title names the screen, signing out hides the menu and every screen and clears the screen from the address.
- **"Your path" card on Home:** three steps (consent, data, analyse) with their real status and a link to the screen where each is done. The status words come from the same state as before; nothing is invented.
- **Honest start-up splash:** shown only while a stored session is restored; its two lines (server, session) show the real answers, no fake progress bar.
- **Screen change:** a short fade (switched off by reduced motion).
- **After demo data was made:** a "Go to Home to analyse" link that takes the focus (the analyse button is on another screen now).
- Tests: new `web/test/nav.test.mjs` (21) and two new colour pairs in each theme in the contrast test (+4), plus changes in the structure, security, PWA and theme tests. **290 web tests in total** (265 before).

### Changed

- Service-worker cache `stressguard-shell-v4` (18 files, `js/nav.js` added); the old `v3` cache is removed at activation.
- Texts that said "step 1" or "step 2" now name the screen ("on the Privacy and account screen"). The step numbers live only in the path card.
- **The result layout depends on the width of the result card, not of the window** (CSS container queries). The browser run found that next to the side menu at 1024 px the gauge and the words no longer fitted side by side and the page scrolled sideways by 22 px.
- `SECURITY.md` and `web/README.md`: the router is the one place that reads the address fragment (see the note in the security table).

### Checked (details in `documentation/TESTING.md` section 12)

- 290 of 290 web tests pass. Break-it check: 11 deliberate breaks of the navigation, page and styles plus 1 of the container rule, all caught.
- Headless Edge against the real local stack: 40 of 40 checks (every screen by click and by keyboard, back and forward, unknown address, skip link, reload on a screen, splash, sign out and in, the old flow screen by screen, menu on phone, tablet and wide screen, collapse button, reduced motion, both themes at six widths with contrast, 44 px controls and sideways scroll). Older checks: account download and erase 32 of 32, fake band 27 of 27, install check clean (cache `v4`, 18 files).
- Screenshots were looked at: two spacing flaws found and fixed (the download and delete boxes ran together; the path links were indented).

### Not done

- **Deployed** to the live web page (`stressguard-th9tnhfac`, web project only) after the owner's yes; checked live (`TESTING.md` 12e). The signed-in screens were then run live with one made-up person, erased again: 45 of 45 checks (`TESTING.md` 12f).
- No right-hand info panel, toast, bottom sheet or fifth menu item: Scan, AI chat and Baseline appear only when those features exist.
- Not tested: a real phone, a tablet, an iPhone, a screen reader, Lighthouse or axe (downloads, need a yes), the live copy.
- **A flaky check in my test script, found and fixed in the script, not in the page:** one contrast check failed in 4 of the 8 full runs that reached it because the headless test tab was sometimes hidden after a reload (visibility `hidden`, page clock at 0, so no colour fade could finish). The driver now brings the tab to the front; the two runs after that passed.

## Unreleased - design system and two themes, phases U0 and U1 (2026-12-27; pushed as `917ddfd`; deployed to the live web page the same day)

### Added

- **Design system** in `web/styles.css` (rewritten): every colour, space, radius, type size and motion time is a token. Dark palette as asked in the fifth master prompt (`#0B0F17` page, `#121A27` cards, `#182334` raised, `#42D6C5` accent, `#8B83F6` second accent, `#F4F7FB` and `#A0AEC0` text, `#263347` dividers, `#36C98F` / `#F5B84C` / `#F16C7A` for success / warning / error). A **light theme** was designed and measured. Controls are at least 44 px high, focus ring 3 px, reduced motion and forced colours respected.
- **Theme button** (Auto, Dark, Light) in the header: `web/js/theme.js` and `web/js/theme-init.js` (a tiny script in the page head so the chosen theme is on the page before the first picture). Auto follows the device. Screen readers hear the change in a polite live region.
- **Loading placeholder** (`skeleton()` in `web/js/views.js`, shimmer switched off by reduced motion) shown next to the "loading" words in three places.
- Tests: `web/test/theme.test.mjs` (11), `web/test/contrast.test.mjs` rewritten (111: 33 text pairs and 19 shape pairs in each theme, plus guards), small changes in the security, structure and PWA tests. **265 web tests in total** (183 before).
- Phone header: name, badge and theme button on the first row; server light and install or account on the second.

### Changed

- Service-worker cache name `stressguard-shell-v3` (17 files); manifest and browser-bar colours follow the dark theme; the page now asks for `viewport-fit=cover` so the safe-area padding works.
- `SECURITY.md` item 58: **a deliberate, narrow exception to "no `localStorage`"**: one key, `sg-theme`, with the word `dark` or `light`. Only the two theme files may touch it; the security test checks that.
- Expander headings (`details summary`) are now 44 px high (the browser run found them at 32 px).

### Checked (details in `documentation/TESTING.md` section 11)

- 265 of 265 web tests pass. A break-it check (7 deliberate breaks) was caught by the tests every time.
- Headless Edge against the real local stack: 25 of 25 design checks (both themes, six widths from 320 to 1440 px, contrast of every drawn text, 44 px controls, no sideways scroll, no flash on reload, reduced motion, focus ring, no console errors); the older 32-check account run still passes; installability check passes. The older 27-check run with a **fake** Bluetooth band also passes (one of its checks looked for words removed in Phase 1 and was updated; no application bug).

### Not done

- **Deployed** to the live web page (`stressguard-g3v1gru4e`, web project only) after the owner's yes; checked live (`TESTING.md` 11e). The signed-in screens were **not** exercised on the live copy (that would need a made-up account there).
- **Backend test fix (found by GitHub CI after the push):** `TokenAttackTest.aTamperedSignatureIsRefused` failed in CI once (283 of 284) because the test helper changed only the LAST character of the token signature; for a 32-byte signature that character has 2 unused bits, so for 1 token in 16 the signature did not really change and the server rightly answered 200. **A weak test, not a hole in the app.** The helper now changes the first character; new unit test `TokenForgeTest` (2,000 signatures) fails on the old helper and passes on the new. Backend suite: **285 tests, all pass** locally (committed and pushed afterwards as `828b7d7`; GitHub CI run 52091825924 on it: all four jobs passed).
- Toast, bottom sheet, tab bar, app shell and navigation (phase U2 onwards) were not built in this step; nothing on the page was added that does nothing. (The app shell and navigation were built afterwards, see the entry above.)
- Hindi, camera scanner, watch centre, assistant chat, notification centre, reports, digital twin are not built (several are blocked by missing features: see `UX_ROADMAP.md`).
- Not tried: a real phone, an iPhone, a tablet, a screen reader, Lighthouse or axe (they are downloads and need your yes). Contrast is measured two ways (tokens in a test, and drawn pixels in one browser); gradients and images are not measured.

## Unreleased - audit for the premium UI/UX master prompt (2026-12-27, last; documents only, no code changed)

### Added

- `documentation/audit/UX_AUDIT.md`: what the web screen is today (plain JavaScript, one scrolling page, light theme only, English only, 183 tests), the limits its security header puts on a redesign (no inline styles, no outside fonts or pictures, camera and microphone forbidden), the **requested colours measured** (all text pairs pass; white text on bright accent buttons fails, 1.8 to 3.3; card against page is 1.18, so a border is needed), and the prompt's 20 sections against what real data exists.
- `documentation/audit/UX_ROADMAP.md`: phases U0 to U8 (design system and themes, app shell and navigation, home dashboard, devices, personal baseline, timeline and analytics, settings and Hindi and print reports, hardening and real-device pass), six decisions (UX-D1 to UX-D6) with a recommendation each, and a list of what must wait for features that do not exist (camera, watch, assistant, native scan list).

### Not done

- No redesign code, no new screen, no colour change. The colour measurement was a throw-away script; it becomes a test in phase U1. Nothing was tried on a phone.

## Unreleased - audit for the "StressGuard X" master prompt (2026-12-27, documents only, no code changed)

### Added

- `documentation/audit/X_GAP_ANALYSIS.md`: the 14 modules of the prompt compared with what exists (EXISTS, PARTLY, MISSING, PLATFORM LIMIT), and a list of eight places where the prompt cannot be met as written.
- `documentation/audit/X_PLATFORM_FACTS.md`: what a web page, an Android app and an iOS app can and cannot do; Health Connect, HealthKit, Fitbit, Samsung, Garmin rules as found by web search on 2026-12-27 (sources linked, gaps and conflicts stated); what the evidence says about camera pulse measurement; DPDP timeline; what was **not** checked.
- `documentation/audit/X_ROADMAP.md`: phases X0 to X12 mapped to the prompt's 12 phases, each with what it builds, what is needed from the owner, the evidence that counts as done, and what may not be claimed; eight open decisions.
- Facts read from this PC: Android SDK present, a Pixel 7a (Android 17, Health Connect, Bluetooth LE, front camera) connected; no Mac, no Gradle project.

### Not done

- No StressGuard X code, no app, no camera, no watch integration. These documents are **plans**.

## Unreleased - Phase 1: data rights and safety net (2026-12-27; pushed as `4456349` and deployed to the live backend and web page; see `TESTING.md` 10b)

### Added

- **A person can download and erase their own data.** `GET /api/v1/me/export` (one JSON file, no password hash) and `POST /api/v1/me/erasure` (current password and the word `DELETE`). Migration `V8` adds the database function `erase_person` (the application role still has no `DELETE` right on people, devices or consent); it works only for the signed-in person, refuses the Super Admin and the last administrator of a company with other people, and anonymises the company when nobody is left. The answer and the page say what is **not** removed (the append-only security log, the hosting provider's backups). 47 endpoints now (were 45).
- **Web screen:** "Your account and data" card with "Download my data" and "Delete my account" (password plus the typed word `DELETE`). The band step, the sign-up text and the banners no longer say that readings cannot be deleted.
- **Per-person rate limits** for signed-in calls (300 a minute; 6 downloads or erasures per 10 minutes), a **trusted client address** behind a proxy (`STRESSGUARD_TRUSTED_PROXY_HOPS`, default 0 = header never read), and a switch for the API description (`STRESSGUARD_API_DOCS_ENABLED`).
- **CI workflow** (`.github/workflows/ci.yml`: three test suites, a secret-pattern scan, an engine package audit; actions pinned by commit hash) and Dependabot. **First run on GitHub: secret scan, AI engine (with a clean package audit) and backend (284 tests) passed; the web job failed because of its test command. Second run (commit `664b519`, after the command fix): all four jobs green, web 183 of 183 on Node 24.24.0 (`TESTING.md` 10b).**
- 28 new backend tests (284 in total), 15 new web tests (183 in total); a 32-check browser run of download and erasure against a local stack. `TESTING.md` section 10.

### Changed

- `AuthService` has `requireCurrentPassword` (wrong answers count towards the same lock as change-password). `Content-Disposition` is readable by the web page (CORS). The consent log trigger allows `DELETE` only while a person is being erased.
- Seven empty folders were removed.
- `SECURITY.md` items 18, 51 and new 54 to 57; `DEPLOYMENT.md`, `API_DOCUMENTATION.md`, `DATABASE_SCHEMA.md`, audit documents updated.

### Not done / limits

- **Deployed on 2026-12-27** (backend and web page; the engine was unchanged). Checked live: 47 endpoints, the new ones answer 401, CORS, web files identical to the local ones, the page installs. **Then run live once with one made-up person (SIMULATED data, `@example.test`): sign up, 1065 demo summaries, one analysis, download (1065 readings, all SIMULATED), wrong password refused, erase (1065 readings, 1 result, 1 device, 2 consents, 1 session removed), old login 401: 26 of 26 checks (`TESTING.md` 10c).** Still as before: the API description is public, the three made-up demo people are in the live database (deleting them needs the owner's yes, and their e-mail addresses and passwords).
- Export is JSON only (no CSV). No admin-side erasure. Consent rows are deleted with the person (a lawyer should say whether a proof of withdrawal must be kept). Rate-limit counters are per instance. No mutation check of the new code; CI ran once (3 of 4 jobs green, the web job failed on its test command, fix not yet re-run); Java and web packages have no vulnerability scan.

## Unreleased - audit for the "industry-level platform" master prompt (2026-12-27, later)

### Added (documents only, no code changed)

- `documentation/audit/`: `PROJECT_AUDIT.md`, `EXISTING_FEATURES.md`, `MISSING_FEATURES.md`, `SECURITY_AUDIT.md`, `IMPLEMENTATION_ROADMAP.md`. They record what exists, what is missing, 19 security findings with severity, and a phased plan (phases 0 to 8).
- All three test suites were run again for the audit: backend 256, AI engine 70, web screen 168; all pass. The three live copies were called; the API description was found public (finding SA-06).
- The most urgent finding: real readings can be stored on the public test copy and cannot be deleted (SA-01). The roadmap starts with data rights (delete and export), CI and small hardening.

## Unreleased - the web screen can read a Bluetooth heart-rate band (2026-12-27, later still)

### Added

- **"Your own band (real readings)"** in step 2: the page connects to a standard Bluetooth heart-rate band with Web Bluetooth (`web/js/ble.js`), cuts the readings into one-minute windows and stores each finished minute as a `MEASURED` summary on a `BLE_HEART_RATE_BAND` device (`web/js/band.js`): average heart rate, heart-rate variability when the beat gaps are clean, quality score. Nothing else is read and nothing is invented: thin minutes are skipped and counted, other signals stay empty.
- Collecting survives a short outage (finished minutes wait and are sent later), reconnects a dropped band by itself, keeps the screen on while it runs, stops at sign-out and when the server says consent is missing or refuses the data three times in a row.
- A tick box before every connection: stored readings cannot be deleted yet.
- 53 new tests (168 in total); a break-it-on-purpose check of the new code (16 of 16 caught); a real-clock browser run with a fake band against the real backend, engine and a throw-away database (27 of 27 checks); `TESTING.md` section 9h.

### Changed

- `web/vercel.json`: `Permissions-Policy` has `bluetooth=(self)` instead of `bluetooth=()`.
- The offline file list has 15 files (cache `stressguard-shell-v2`).
- Texts that said "made-up data only" / "a real wearable cannot be connected" were corrected (banner, intro, sign-up tick box, footer, consent details, analysis choice). The sign-up tick box no longer promises not to enter real data; it says the copy has no reviewed privacy notice and that stored data cannot be deleted yet.
- `SECURITY.md` items 51 to 53.

### Fixed (found while testing this, before release)

- **A dropped band would never have reconnected in a real browser**: the reconnect timer was called as a method of another object, which browsers refuse ("Illegal invocation"). The unit tests ran in Node, which allows it; the browser run found it. The test timers now behave like the browser's (the new test fails 4 tests with the old code).
- Two weak tests found by the break-it check (the 20 % artefact rule was hidden by another cap; the guard against a late drop message was unreachable).

### Not tested

- **A real band.** Only a fake band (made by the test) was connected. Different makes may send what the standard allows in different ways (no beat gaps, several per message, other flags).
- A real phone, hours-long sessions, several days of collecting, the analysis on days of really recorded data (the browser run used 5 made-up days labelled `MEASURED` in a throw-away database, only to see the path; its number means nothing).

## Unreleased - the web screen can be installed on a phone (2026-12-27, later)

### Added

- **Installable app**: `web/manifest.webmanifest`, four PNG icons (`web/icons/`, drawn by `web/scripts/make-icons.py`), `web/sw.js` (a service worker that stores only the page's own files, network first) and `web/js/pwa.js` (registers it and shows an "Install app" button when the browser offers it). On Android, Chrome can put the page on the home screen as an app (full screen, starts without a network). There is **no** separate Android package.
- 14 new tests (115 in total) and a mutation check of the new code (8 of 8 caught); `TESTING.md` section 9g.

### Changed

- `web/vercel.json`: page policy gains `manifest-src 'self'; worker-src 'self'`; **`/sw.js` has its own policy** (`connect-src 'self'` only) and `Cache-Control: no-cache`; the obsolete `interest-cohort` entry was removed from `Permissions-Policy`.
- `web/scripts/serve.mjs` applies the rules of `vercel.json` per file (and serves manifest and PNG types).
- The live web copy was deployed again by hand. **No backend change, no new setting.**

### Fixed (found while testing this, before release)

- The worker did not install: the page's own policy blocked its downloads. The local test server dropped every security header after the first version of the per-file rules (a dot-escaping mistake of mine).

### Not tested

- **A real phone and an iPhone**: no phone was connected; Edge reports the page as installable on the local and live copies. The desktop app's built-in browser cannot register workers. A new version reaching an installed copy was not watched.

## Unreleased - a web screen for the analysis (2026-12-27)

### Added

- **`web/`: a small website** (plain HTML, CSS and JavaScript modules, no build, no packages). A person can create an account or sign in, give two separate consents, make **made-up** demo data (always `SIMULATED`), press "Analyse" and read the result: a dial, what each signal added, unusual readings, a trend with a plain one-day guess, general ideas and the disclaimer. Saved results can be listed, opened and deleted. It is a test client for the API, **not** the Next.js dashboard of the master plan. `web/README.md`.
- A strict content policy and security headers in `web/vercel.json`; a local static server that applies the same headers (`web/scripts/serve.mjs`).
- **101 unit tests** for the web screen (`node --test`), browser runs against the real backend, engine and a throw-away database, and a live check (`TESTING.md` section 9).
- **Live test copy** on a new free Vercel project `stressguard-web`; the live backend now has `STRESSGUARD_CORS_ORIGINS` set to that one address and was deployed again (`DEPLOYMENT.md` section 9).

### Changed

- **No backend or engine source file changed.** Only one setting on the live backend project.
- `ARCHITECTURE.md` (section 9), `SECURITY.md` (items 42 to 49), `DEPLOYMENT.md` (section 9), `TESTING.md` (section 9), `README.md`.

### Fixed (found by the tests and the browser run, before anyone else used the page)

- Sideways scrolling on a phone; the create-account form kept the previous person's name and e-mail after sign-out; a cramped trend chart; the saved-results table lost its button on a phone; a border colour with too little contrast; the content policy allowed `data:` images for nothing; the status light said "Server ready" after the server was gone; a reload during an outage gave no explanation. Details: `TESTING.md` 9a and 9c.

### Not built (and why)

- **A real wearable on this screen** and any `MEASURED` data from it: the screen has no device. It says so, and the "real readings" option is disabled while none exist.
- **Deleting demo summaries or an account**: the API has no such endpoint.
- **E-mail, password reset, a second factor, a privacy-notice text**: the backend has none of them.
- **The Next.js dashboard**, charts of many days, organisation views.

### Found, not fixed

- Tokens live in `sessionStorage` and are readable by a script on the page (limit 42); a cookie would need backend changes.
- Open sign-up on a public test copy (limit 44); every test run leaves a made-up person that cannot be deleted. The live database now holds three.
- Not tested: other browsers, real phones, screen readers, any scanner, load (`TESTING.md` 9f). No mutation check was done on the web tests.
- Still the same: the engine's accuracy on people is not measured; the result is a wellness indicator, not a medical measurement.

## Unreleased - the backend is connected to the AI engine (2026-12-26)

### Added

- **`POST /api/v1/analyses`, `GET /api/v1/predictions`, `DELETE /api/v1/predictions`** (45 endpoints now, were 42). A person asks for an analysis of **their own** recent summaries; the backend sends only the signals to the engine over HTTPS, checks the answer field by field, and stores the result for that person only. Real (`MEASURED`) and demo (`SIMULATED`) data are never sent together. Not enough data is a normal answer (200, no number, nothing stored). New module `com.stressguard.analysis`.
- **A third consent purpose, `STRESS_ANALYSIS`**, separate from `BIOMETRIC_PROCESSING`. An analysis needs both; each can be withdrawn alone.
- **Migration `V7__ai_engine_connection.sql`**: the new purpose; three permissions (`ANALYSIS_RUN_OWN`, `PREDICTION_READ_OWN`, `PREDICTION_DELETE_OWN`) for the five roles that are people (never the Super Admin); the engine's model card as one row of `model_versions`; `INSERT` and `DELETE` (no `UPDATE`) on `stress_predictions` for the application role.
- **Settings** `STRESSGUARD_AI_ENGINE_URL`, `..._API_KEY`, `..._CONNECT_TIMEOUT`, `..._READ_TIMEOUT`, `..._MAX_RECORDS`, `STRESSGUARD_ANALYSIS_REQUESTS_PER_MINUTE` (`.env.example`, `DEPLOYMENT.md` section 8). The application refuses to start with half-set or unsafe values.
- A per-person limit on analyses (default 6 a minute); `FixedWindowRateLimiter` moved from `auth` to `shared.web` so both can use it.
- 34 new tests (256 in total), a 14-break mutation check (14 of 14 caught), a run of the real jar with the real Python engine and a throw-away PostgreSQL (22 of 22 checks), and a live check of both Vercel test copies (16 of 16). `TESTING.md` section 8.
- **Live test copies**: the engine key was replaced (new random key set on both Vercel projects, never printed or saved) and both were deployed again by hand. The backend copy now calls the engine copy.

### Changed

- 7 existing tests had to change on purpose (an architecture rule, migration counts, a privilege test, the role matrix, the isolation list, the endpoint count, the consent list); the first full run after the main change failed in exactly these 10 places and nowhere else (`TESTING.md` 8a).
- `ARCHITECTURE.md`, `API_DOCUMENTATION.md`, `DATABASE_SCHEMA.md`, `SECURITY.md` (new limits 35 to 41), `DEPLOYMENT.md` (section 8), `README.md`, `ai-engine/README.md`.

### Fixed

- Nothing in the application code was found broken by the tests. Two test-setup mistakes of mine were fixed (`TESTING.md` 8b).

### Not built (and why)

- **`user_baselines`**: the engine's baseline is a median and a median absolute deviation; the table holds mean and standard deviation. Storing one as the other would mislabel it.
- **`wellness_recommendations`**: there is no endpoint to read or dismiss them, so storing them would be a table nobody can use. They are returned in the answer only.
- **Expiry of stored results**: none. Only the person's own delete-all removes them (limit 37 in `SECURITY.md`).
- **Retries, a circuit breaker, a queue**: a failed analysis is an error the person can repeat.

### Found, not fixed

- One shared key between backend and engine, no per-caller identity, no rate limit in the engine (limit 36).
- The per-person limit is in one instance's memory.
- The privacy notice text for the new purpose does not exist (limits 26 and 35).
- The API has no way to delete the made-up demo person (or any account) from the live database.
- Still the same: the engine's accuracy on people is not measured, its index is jumpy, no load test.

## Unreleased - AI engine, first version (Phase 4) (2026-12-26)

### Added

- `ai-engine/`: a **separate, stateless Python service** (FastAPI, NumPy). `POST /v1/analyze` takes one person's summary records (same field names and ranges as the backend) and returns a 0 to 100 **wellness index relative to the person's own resting baseline**, a per-signal explanation that adds up exactly, a confidence value (data sufficiency, not a probability), anomaly flags (one signal; unusual combination), a daily trend with a one-day forecast and generic rule-based suggestions. `GET /health` and `GET /v1/model` (the model card) are public. Without a configured `STRESSGUARD_AI_API_KEY` the analysis endpoint answers 503.
- It is a **fixed, documented formula, not a trained model.** Nothing was fitted to any data. Its accuracy on people is **not measured** and it is not clinically validated; the model card says so and is part of every answer.
- It refuses instead of guessing: no number when the personal baseline has fewer than 100 resting values or fewer than 3 days, when the person was moving, or when the window has too few usable readings. Gaps are never filled, typed-in values never enter the baseline, SIMULATED is never mixed with MEASURED or USER_ENTERED, low-quality readings are ignored and counted.
- 70 tests (`python -m pytest`), a 12-break mutation check (12 of 12 caught on the second run), a check of the real server over HTTP, and `evaluation/simulated_sensitivity.py` (how the code behaves on made-up people, **not** accuracy). `TESTING.md` section 7.
- `ai-engine/Dockerfile` (python:3.12-slim, user 10001, health check), `.dockerignore`, `.vercelignore`, pinned `requirements.txt`. Not built locally (the base image is not on the PC).
- A **test copy on Vercel**: `https://stressguard-ai-engine.vercel.app` (Hobby plan, Vercel's Python runtime, no database, deployed by hand with `vercel deploy --prod --yes` from `ai-engine`; not connected to GitHub). 15 checks over the internet passed, and its results match the PC's to the second decimal for the three made-up people (`TESTING.md` 7f, `DEPLOYMENT.md` section 7). `ai-engine/pyproject.toml` (Vercel entrypoint and dependency list) and `tests/test_packaging.py` (3 tests: the two dependency lists must agree).
- `ai-engine/README.md` (status against the master prompt), `ai-engine/docs/MODEL_CARD.md`, `ARCHITECTURE.md` section 8, `API_DOCUMENTATION.md` (AI engine section), `TESTING.md` section 7.

### Fixed

- The README roadmap named Phase 4 "data pipeline and wearables" and Phase 2 "AI engine". The master prompt says Phase 2 is the professional UI and dashboard, Phase 4 the Python AI/ML engine and Phase 6 wearable integration. The roadmap now follows the master prompt.
- Found before release: the engine's schema refused `id`, `deviceId` and `receivedAt`, which every row of the backend's list endpoint carries. They are now accepted and ignored.
- Two failed deploys on the way to the live copy: the first stopped at the build (Vercel needed the entrypoint), the second built but answered every request with 500 because Vercel ignores `requirements.txt` once `pyproject.toml` exists (nothing was installed). Cause found in the runtime logs, fixed, and guarded by `tests/test_packaging.py`.

### Not built (and why)

- Trained models (scikit-learn, XGBoost, PyTorch), SHAP, MLflow: they need labelled data of real people, which does not exist, and extra downloads. A model trained on made-up data would prove nothing.
- Sleep and user-reported stress as inputs: the data model has no such fields.
- Model performance tracking: there is nothing to track without labels.
- The connection to the backend: no client, no consent check, no migration giving the application role `INSERT` on `stress_predictions`, `user_baselines`, `model_versions`; those tables stay empty. (Done in the entry above.)

### Found, not fixed

- In the made-up test world the index is jumpy: a quarter-size injected change is already labelled MODERATE or HIGH for 92.5 % of made-up people, and a calm person whose whole day is 1.5 normal spreads off is labelled MODERATE or HIGH 12 % of the time. The thresholds have never been checked against real data.
- Confidence does not fall when the signals get noisier.
- About 6 % of calm made-up people get a RISING or FALLING trend label from day-to-day noise.
- One shared API key, not per-user authentication. The live key was stored only in Vercel and cannot be read back, so nobody can call `/v1/analyze` on the live copy until a new key is made and set in both places.
- The live copy has no rate limit and a cold start after a long pause was not measured. An unused `PORT=8080` setting remains on the Vercel project (Vercel's tool would not remove it without a human's approval).
- The Dockerfile has never been built.

### Not changed

- The backend and its 222 tests were not touched.

## Unreleased - Docker image for the backend (2026-12-26)

### Added

- `backend/Dockerfile` (two stages: Maven build, then a Java 21 runtime image) and `backend/.dockerignore`. The image runs as a non-root user (10001), holds no secrets or settings values, and has a health check on `/actuator/health`. It was built and smoke-tested once on one PC (`TESTING.md`, section 4b). It has not been run on a hosting platform.
- The two base images (`maven:3-eclipse-temurin-21-alpine`, `eclipse-temurin:21-jre-alpine`) were downloaded from Docker Hub with the owner's approval.
- `backend/docker/entrypoint.sh` and the PostgreSQL 16 client in the image: builds the JDBC URL from a platform connection string and, only with `STRESSGUARD_INIT_APP_ROLE=true`, creates or refreshes the restricted database role. Tested locally (`TESTING.md` 4c), including restart and three failure cases.
- `render.yaml`, a Render Blueprint. **Never applied**: Render refused the plan because the workspace was at its limit of 25 resources (`DEPLOYMENT.md` section 4).
- A **test copy on one PC** with a temporary Cloudflare quick-tunnel link was run and checked (`DEPLOYMENT.md` section 5, `TESTING.md` 4d). It is not hosting.

- `backend/docker/entrypoint.sh`: three more optional settings for platforms such as Vercel with a Neon database: read the connection string from a **named** variable (`STRESSGUARD_DB_CONNECTION_STRING_VAR`), pass `sslmode` to the JDBC URL and to psql, and take the owner login from the connection string (`STRESSGUARD_DB_OWNER_FROM_CONNECTION_STRING=true`). All are off by default. Tested in `TESTING.md` 4e (the encrypted success path was not).

- A **test copy on Vercel** (Container Runtime, beta, Hobby plan) with a **free Neon database**, deployed by hand with the Vercel command-line tool from the `backend` folder: `https://stressguard-api.vercel.app`. `backend/.vercelignore` keeps the build folder, `.env` files and logs out of the upload (the tool does not read `.dockerignore`). `DEPLOYMENT.md` section 6, `TESTING.md` 4f. It is a test copy, not production, and not connected to GitHub (a push does not deploy).

### Fixed

- `backend/docker/entrypoint.sh`, role step: on Neon the first deploy failed with `permission denied to alter role`. The step repeated `NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS` in `ALTER ROLE`, and a managed database's owner may not change attributes it does not hold itself. The step now sets only login and password, **checks** afterwards that the role has no extra right (superuser, CREATEDB, CREATEROLE, BYPASSRLS, REPLICATION) and stops if it has, creates the role safely when several copies start at once (the first Vercel start ran three at the same moment and one hit `duplicate key value violates unique constraint "pg_authid_rolname_index"`), and tries up to 3 times. Reproduced and re-tested on a local database with a Neon-like owner (`TESTING.md` 4f, 15 checks).

### Found, not fixed

- Error responses from the security layer declare `charset=ISO-8859-1` instead of UTF-8 (`TESTING.md` 4d).
- The rate limit is kept in the memory of each running copy and counted per client address. On Vercel several copies can run at the same time, so the limit is per copy, and behind the platform's proxy it may count the proxy's address instead of the visitor's (not checked).

### Not changed

- No application code and no migration changed. The 222 tests were not re-run for this entry because only the Dockerfile, the start-up script, `render.yaml`, `.vercelignore` and documents were added or changed.

## 0.2.0-SNAPSHOT - Phase 5: database and API (2026-12-25)

Built on top of Phase 3. Committed and pushed to the GitHub repository (commit `f3b8ec2`). Not deployed or released.

### Added

- **All 16 tables of the specification.** Migrations `V4` (nine new tables plus the helper `biometric_daily_summaries`), `V5` (row-level security, the retention identity, privileges) and `V6` (four permissions). Entity-relationship diagram, indexes, constraints and privileges are in `DATABASE_SCHEMA.md`.
- **Per-person privacy inside a company, enforced by the database.** A sixth connection setting (`app.user`); the policies of the new tables need `org_id` **and** `user_id`. No role, not even the Org Admin or the Super Admin, can read another person's devices, consent or summaries.
- **Consent** (`GET /consents`, `PUT /consents/{purpose}`): append-only log, privacy-notice version, older versions stop counting.
- **Devices** (5 endpoints): register, list, read, rename, revoke.
- **Biometric summaries** (3 endpoints): validated, all-or-nothing batches of up to 1000, duplicates skipped (first write wins), filters and paging, daily summaries. Every record says whether it is `MEASURED`, `USER_ENTERED`, `SIMULATED` or `UNAVAILABLE`, and the database refuses a mix-up.
- **Retention job**: raw summaries older than 90 days (setting) are rolled up into one daily summary per person, day and source and deleted in one atomic statement; daily summaries expire after 730 days (setting). Runs under its own narrow database identity, which only `RetentionService` may create (build test).
- **One error format and one list format** for every endpoint, checked by contract tests against the OpenAPI description, which now lists exactly the 42 real endpoints.
- **Explicit settings** for privacy and retention in `application.yml` and `.env.example` (`STRESSGUARD_PRIVACY_POLICY_VERSION`, `STRESSGUARD_RETENTION_*`).
- **Tests**: 88 new tests (222 in total), including migration from an empty database, upgrade from version 3 with data, and database-level checks as the real application role. Five Phase 5 protections plus the start-order fix and a settings-name check were broken on purpose to prove the tests fail (`TESTING.md`).

### Fixed

- **Start order (known limit 16a of Phase 3).** A missing or too-short secret used to stop the application only after the database had already been migrated. Now the settings are checked first (`SettingsBeforeMigrations`); a test starts the real application and checks that the database stays empty.

### Findings during testing (not defects in the application)

- Four of my own tests expected the wrong thing at first (the order of a trigger and a row-level-security check; JSON fields that are omitted instead of `null`). The tests were corrected. Details in `TESTING.md`, section 2.

### Known limits (new, see `SECURITY.md` items 18 to 34)

No erasure or export of a person's data, no encryption of the stored values beyond the disk, no device authentication (the label MEASURED is a claim), no privacy-notice text, no correction of a stored record, no rate limit per person, six tables without writers, no TimescaleDB, no load test.

### Not part of this phase

Predictions, baselines, recommendations, notifications, reports and model versions (the tables exist, nothing writes them yet), the AI engine, wearables, frontend, MFA, e-mail.

## 0.1.0-SNAPSHOT - Phase 3: backend core (2026-12-25)

First code of the new platform. Committed (`4a70383`) and pushed to GitHub. Not deployed or released.

### Added

- **Backend** (Spring Boot 4.2.1, Java 21): modules `shared`, `audit`, `orgs`, `users`, `auth`; 32 REST endpoints under `/api/v1`; OpenAPI description; health check.
- **Accounts and sessions**: register (individual or company), login, refresh-token rotation with theft detection, logout, change password, invitation and activation.
- **Organisations**: companies, personal spaces for individuals, the platform organisation; branches and departments; suspension and reactivation of an organisation by the platform.
- **People and roles**: six roles with a database-backed permission table; rules for who may give which role; last-admin protection; suspension takes effect immediately.
- **Audit log**: append-only (database trigger), organisation view and platform view.
- **Database**: three Flyway migrations (10 tables), row-level security on all tenant tables, composite foreign keys, least-privilege grants for the application role.
- **Tests**: 134 automated tests (unit, architecture, database-level, API-level) run against a real PostgreSQL 16 through Testcontainers.
- **Local environment**: `docker-compose.yml` with PostgreSQL, role-creation script, `.env.example`.
- **Documentation**: README and the nine documents in `documentation/`.

### Fixed during the first full test run (found by the new tests)

- **Refresh-token theft alarm was raised twice for one incident.** When the real owner presented a token that the first alarm had already revoked, the code raised a second `REFRESH_REUSE_DETECTED`. Now a token that was already *used* raises the alarm; a token that is only *revoked* (logout, password change, suspension, earlier alarm) is refused quietly. *(a defect in the code, fixed in the code)*
- Three test expectations were wrong and were corrected, not the code: a search for `_` matched people legitimately called `HR_MANAGER ...`; an access token sent as a refresh token is refused with 400 (too long) instead of 401; and the audit-log check now proves that a foreign id may appear only inside the echoed path of an `ACCESS_DENIED` event.

### Known limits

See `SECURITY.md`, section 3. In short: no e-mail module, no password reset, no MFA, single instance only, no load test.

### Not part of this phase

Frontend, AI engine, wearables, stress analytics, alerts, consent, TimescaleDB, Redis, MinIO, Docker image of the backend, Kubernetes, CI, monitoring.
