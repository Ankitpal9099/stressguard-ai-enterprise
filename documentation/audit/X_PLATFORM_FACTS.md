# StressGuard X: platform facts (what each platform really allows)

Checked on 2026-12-27 with web searches. **How reliable is this page:** I read search summaries and result titles, not every page in full. Where sources disagreed or I found nothing, it says so. Rules at Apple, Google, Samsung and Garmin change often: **re-check the linked page before you spend money or build on any item.** Nothing here was tried on a device unless it says so.

## 1. This PC and the connected phone (checked, not assumed)

| Item | Fact |
|---|---|
| Phone | A Pixel 7a on Android 17 (SDK 37) is connected by cable. It has Bluetooth LE, a front camera and the Health Connect app (`com.google.android.healthconnect.controller`). Only these facts were read; nothing was opened or installed. |
| Android tools | Android SDK with platforms 36 and 37, build tools 35 and 36, platform tools (`adb`), an emulator image for API 37. Java 21 is installed for the backend (system Java is 17). No Gradle project exists yet. |
| iOS | Windows PC, **no Mac**. Apple's tools (Xcode) run only on macOS, so iOS apps cannot be built or tested here. |
| Watch or band | Unknown. The owner has to say what they own; it decides what can be tested for real. |

## 2. Web page versus native app (what a page cannot do)

| Need | Web page / PWA | Native app |
|---|---|---|
| Bluetooth heart-rate band | Chrome and Edge on Android and desktop only. Safari on iPhone: **not supported** (caniuse lists no iOS Safari version with support; the WebKit bug is still open). Every browser on iPhone uses Apple's engine, so Chrome on iPhone has the same gap. Third-party browser apps and extensions exist; they are outside our control. | Android (BLE API) and iOS (CoreBluetooth) both work. |
| List of nearby devices | No: the browser shows its own chooser. | Yes. |
| Health Connect / HealthKit | **No** (they are native APIs). | Yes, with permissions declared in the app. |
| Background work | iOS: Background Sync, Periodic Sync and Background Fetch are listed as unsupported. Android Chrome: limited, not for a live Bluetooth link. | Android: a foreground service with a visible notification may keep a link alive. iOS: limited background Bluetooth modes. Both are subject to the maker's battery rules. |
| Push notifications | iPhone: only for a web app added to the Home Screen (since iOS 16.4), asked after a tap. A July 2026 WebKit bug report says pushes were accepted but not delivered; I could not confirm it was fixed. | Yes (Android and iOS push services). |
| Camera | `getUserMedia` works on HTTPS in current browsers, including iPhone Safari. Automatic exposure and white balance, frame-rate drops and background throttling hurt a pulse signal; the page cannot switch them off reliably. | Full control of exposure and frame rate on Android (Camera2/CameraX) and iOS (AVFoundation). |
| Secure token storage | `sessionStorage` or IndexedDB (readable by any script in the page). | Android Keystore and iOS Keychain. |

Sources: [caniuse Web Bluetooth](https://caniuse.com/web-bluetooth), [WebKit bug 101034](https://bugs.webkit.org/show_bug.cgi?id=101034), [iOS PWA compatibility table](https://firt.dev/notes/pwa-ios/), [WebKit: web push for iOS](https://webkit.org/?p=13878), [WebKit bug 319865](https://bugs.webkit.org/show_bug.cgi?id=319865).

## 3. Android Health Connect

- Health Connect is Android's on-phone store of health data. An app reads it through the Jetpack Health Connect client **in a native app**. A heart-rate-variability (RMSSD) record has its own read permission (`android.permission.health.READ_HEART_RATE_VARIABILITY`).
- Permissions are declared in the manifest, requested at run time, and, to publish on Google Play, the app must complete Google's **health apps declaration**, a Data safety form and a privacy policy. First-time Health Connect developers must answer extra questions. For apps targeting newer Android versions the old body-sensor permissions are replaced by health permissions.
- **What it contains depends on other apps.** A watch writes into Health Connect only through its own app (Pixel Watch / Google Health, Samsung Health, Fitbit, Garmin Connect, others) **if that app supports writing that data type**. A Samsung community thread from September 2025 reports HRV, breathing rate and resting heart rate showing in Samsung Health but **not** in Health Connect, with no resolution given. I could not verify which apps write HRV. The only way to know for a given watch is to look at the phone's Health Connect "app permissions" screen after pairing it.
- The Capawesome **Capacitor Health plugin** (announced 2026-08-26) reads Health Connect and HealthKit; it is a third-party plugin whose licence and price I did not verify. The Capacitor community has a maintained Bluetooth LE plugin (8.x line) but I found **no** community Health Connect plugin. A small custom Kotlin plugin on the official Jetpack client is the alternative.

Sources: [Publish your health app on Google Play](https://developer.android.com/health-and-fitness/health-connect/publish), [Health Connect policy FAQ](https://support.google.com/googleplay/android-developer/answer/12991134), [Get started with Health Connect](https://developer.android.com/health-and-fitness/guides/health-connect/get-started), [Samsung thread](https://us.community.samsung.com/t5/Galaxy-Watch/HRV-breathing-rate-and-resting-HR-won-t-write-to-the-health/td-p/3351258), [Capawesome Health plugin](https://capawesome.io/blog/announcing-the-capacitor-health-plugin/), [capacitor-community Bluetooth LE](https://github.com/capacitor-community/bluetooth-le).

## 4. Apple HealthKit and an iOS app

- HealthKit is added as a capability in **Xcode** on a Mac. Apps need a privacy policy, ask permission per data type, and must follow App Store guideline 5.1.3 (no use of health data for advertising or sale to data brokers). Do not enable the clinical-records option unless used.
- Cost and limits: the paid Apple Developer Program is **$99 a year** and adds TestFlight and App Store distribution. A free account can install on your own device from Xcode, with profiles that expire after 7 days. One guide says HealthKit works on a free account; I could not confirm that on Apple's own pages.
- **Consequence for this project:** without a Mac there is no iOS build. Options: borrow or buy a Mac, or use a cloud Mac build service (cost and rules not checked). Real iOS testing also needs an iPhone.

Sources: [HealthKit privacy](https://developer.apple.com/documentation/healthkit/protecting-user-privacy), [Configuring HealthKit access](https://developer.apple.com/documentation/xcode/configuring-healthkit-access), [free versus paid account](https://expo.dev/blog/apple-developer-program-explained-free-vs-paid).

## 5. Maker programmes (do **not** promise any of these)

| Maker | What I found | What it means |
|---|---|---|
| **Fitbit** | Google says the Fitbit Web API is being replaced by the **Google Health API**. Two Google pages gave different shut-off dates (30 October and 2 November 2026, both already past today); I could not confirm which. All Google Health API scopes are "restricted" and need a privacy and security review. Tokens cannot be carried over; users must re-consent. | A new Fitbit integration would have to use the Google Health API, after a review. Status today not verified. |
| **Samsung** | The Samsung Health Data SDK lists heart rate among data types, but partner registration is required before distribution; the "Partnership Program" was reported as closed on a developer forum; the Sensor and Privileged SDKs are separate programmes. | Direct Samsung access is unlikely to be open to us. The route that works without approval is **Health Connect**, if Samsung Health writes the data there. |
| **Garmin** | The Health API is "free for approved business developers", commercial use needs a licence fee, a status answer within two business days, integration 1 to 4 weeks after approval. A third-party report says **new applications were paused** in 2026; a forum poster was rejected without notice. | A business application is needed and may be refused. Not plannable. |
| **Apple Watch** | Reaches us only through HealthKit on an iPhone (native iOS app). | See section 4. |
| **Pixel Watch, Wear OS** | Data goes through the Google Health app into Health Connect (what is written: not verified). | Test with the real watch if the owner has one. |

Sources: [Google Health API migration](https://developers.google.com/health/migration), [Samsung Health Data SDK overview](https://developer.samsung.com/health/data/overview.html), [Samsung app creation process](https://developer.samsung.com/health/data/process.html), [Samsung Sensor SDK FAQ](https://developer.samsung.com/health/sensor/faq.html), [Garmin Health API](https://developer.garmin.com/gc-developer-program/health-api), [Terra on the Garmin pause](https://tryterra.co/blog/garmin-connect-developer-program-pause).

## 6. Standard Bluetooth (what any compliant device may expose)

The **Heart Rate** service gives heart rate and optionally beat gaps, contact status and energy. The **Battery** service gives battery level. Other standard services exist (pulse oximeter, health thermometer, and others) but only some devices implement them, and most watches use their **own** protocol after pairing with their own app. So "standard BLE" really means: heart-rate bands and chest straps, and a few single-purpose medical sensors. Respiration, skin temperature, EDA and steps normally come from the maker's app and then Health Connect or HealthKit, not from standard BLE.

## 7. Native app route for this project

| Route | For | Against |
|---|---|---|
| **A. Capacitor shell around the existing web app** + a Bluetooth LE plugin + a Health Connect reader (plugin or small custom Kotlin code) | Keeps the working, tested web UI and logic; one code base; Android can be built on this PC; the Bluetooth plugin is maintained | Large dependency download; the page runs in a WebView; camera frame work in a WebView is slower than native; iOS still needs a Mac |
| B. Fully native (Kotlin + Swift) | Best access and speed for camera and sensors | Two code bases; rewrites the UI; iOS needs a Mac |
| C. Flutter or React Native rewrite | One code base for both systems | Rewrites everything that works; same iOS limits |

My recommendation is **A, Android first**, then re-decide for iOS once a Mac and an iPhone exist. This follows the prompt's own rule: preserve working features.

## 8. Camera pulse (rPPG): what the evidence says

- A 2022 meta-analysis of 26 studies found consumer-grade contactless monitors measure **heart rate** accurately compared with medical devices, with motion, poor light and missing face tracking as limits; blood pressure and respiration had far less evidence and **no study assessed SpO2**.
- A 2023 review noted most work is in laboratories or healthy volunteers.
- A 2025 review of 70 studies found machine-learning methods beat classic ones under motion and poor light, and that forehead and cheek regions were more accurate than the whole face.
- Finger-on-camera (contact) PPG agrees well with ECG for resting heart rate under controlled conditions, but there is no agreed way to judge validity and many algorithms are not disclosed.
- **Not found:** reliable evidence for **HRV** from a phone camera, and systematic evidence on **skin tone** effects. Treat both as unknown.
- Face-landmark tracking can run on the phone (MediaPipe Face Landmarker, WebAssembly in a page). I could **not** confirm the licence of the model file for redistribution; check before bundling it.

Sources: [consumer contactless monitors, meta-analysis](https://pubmed.ncbi.nlm.nih.gov/34240262/), [smartphone PPG scoping review](https://doi.org/10.3389/fdgth.2024.1326511), [npj Digital Medicine 2025 review](https://doaj.org/article/7fb67158fac64c7da0a486d35e8187bd), [MediaPipe Face Landmarker for the web](https://developers.google.com/edge/mediapipe/solutions/vision/face_landmarker/web_js), [licence question](https://discuss.ai.google.dev/t/mediapipe-face-landmarker-license-coverage-and-third-party-hosting-clarification/197824).

## 9. India: DPDP Act and Rules (not legal advice)

The Digital Personal Data Protection Rules were notified in **November 2025** and apply in stages over about 18 months: institutions at once, consent-manager rules about November 2026, and the **core duties (notice, consent, security, erasure and others) from about 13 May 2027** (sources differ by a day). None of the results discussed health data specifically. A lawyer must decide what applies to wellness readings and what the notice and consent wording must be. Our own design already has per-purpose consent, an audit log, erasure and export (built locally), but the **notice text, the retention periods and the treatment of the audit log and consent records are open legal questions.**

Sources: [YourStory summary](https://yourstory.com/2025/11/digital-personal-data-protection-dpdp-rules-2025-rollout-over-18-months), [Taxmann timeline](https://www.taxmann.com/post/blog/analysis-indias-dpdp-act-and-rules/).

## 10. Things I did not check

Google Play developer account fees and the testing rules for new accounts; the licence and price of the Capawesome plugins; cloud Mac build prices; which watches write HRV to Health Connect; the exact current Fitbit shut-off date; Samsung read-access rules for Health Connect data; any iOS Bluetooth background rules in detail; the MediaPipe model licence text.
