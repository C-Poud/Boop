<p align="center">
  <img src="docs/assets/boop/boop-logo.png" alt="Boop" width="88">
</p>

<h1 align="center">Boop</h1>

<p align="center"><b>Your strap. Your data. Your phone. Offline, on-device, no cloud.</b></p>

<p align="center"><sub>An Android fork of <a href="https://github.com/ryanbr/noop">NOOP</a> with a dark dot-matrix look and extra trackers.</sub></p>

<p align="center">
  <img alt="Platform" src="https://img.shields.io/badge/platform-Android-3DDC84?style=flat-square">
  <img alt="Local first" src="https://img.shields.io/badge/local-first-5FD3B0?style=flat-square">
  <img alt="Account free" src="https://img.shields.io/badge/account-free-7FA8F0?style=flat-square">
  <img alt="WHOOP 4 and 5" src="https://img.shields.io/badge/works%20with-WHOOP%204.0%20%26%205.0-6B737B?style=flat-square">
  <a href="LICENSE"><img alt="License: PolyForm Noncommercial 1.0.0" src="https://img.shields.io/badge/license-PolyForm%20Noncommercial%201.0.0-6B737B?style=flat-square"></a>
</p>

<p align="center">
  <img src="docs/assets/boop/today.png" alt="Today: Charge, Effort and Rest as dot-matrix spheres" width="218">
  &nbsp;&nbsp;
  <img src="docs/assets/boop/sleep.png" alt="Sleep: last night's score, times and stages" width="218">
  &nbsp;&nbsp;
  <img src="docs/assets/boop/trends.png" alt="Trends: a week of Effort" width="218">
</p>
<p align="center">
  <img src="docs/assets/boop/journal.png" alt="Journal: tap tiles for Yes or No" width="218">
  &nbsp;&nbsp;
  <img src="docs/assets/boop/wim-hof.png" alt="Wim Hof breathing setup" width="218">
  &nbsp;&nbsp;
  <img src="docs/assets/boop/skin.png" alt="Skin: daily encrypted selfies" width="218">
</p>
<p align="center"><sub>Today, Sleep, Trends, the tap-tile Journal, Wim Hof breathing and the Skin tab. Screenshots are from the Demo build with sample data.</sub></p>

> **What Boop adds to NOOP:** a daily weight tracker (with weigh-in from a photo), Wim Hof breathing with
> heart-rate traces, a tap-tile journal with written reflections, a Skin tab with encrypted daily selfies, an
> app lock, a more reliable Coach morning brief, and a battery-pack charge ring. The Android app is in
> `android/`; the Swift apps are unchanged from NOOP. Same licence as NOOP (PolyForm Noncommercial 1.0.0):
> free to use, change and share for non-commercial purposes, with the copyright notice kept. Not affiliated
> with WHOOP.

---

## Get Boop

**Download:** grab the latest `Boop-NN.apk` from [**Releases**](https://github.com/C-Poud/Boop/releases/latest),
open it on your phone and allow "install unknown apps" when asked. Needs Android 8 or newer. It installs as
its own app, beside the official NOOP app.

**Or build it yourself** (about ten minutes the first time):

1. Install **JDK 17** and the **Android SDK** (Android Studio gives you both).
2. Clone this repo and build:
   ```bash
   git clone https://github.com/C-Poud/Boop.git
   cd Boop/android
   ./gradlew assembleFullRelease -PstagingRelease      # gradlew.bat on Windows
   ```
3. The APK lands in `android/app/build/outputs/apk/full/release/`. Copy it to your phone and open it
   (allow "install unknown apps" for your file manager).

Want to look around without a strap? Build the **Demo** flavour instead (`assembleDemoRelease`). It
installs beside the real app as **Boop Demo** and is filled with sample data; it's what the screenshots
above use. Needs Android 8 or newer (`minSdk 26`). More detail, including signing, is in
[`docs/BUILD.md`](docs/BUILD.md).

> **Play Protect warning?** Boop isn't on the Play Store, so Android treats it as an unknown app. Tap
> **More details → Install anyway**. If that button is missing, turn on **Settings → Apps → Special app
> access → Install unknown apps** for the app you're installing from, then open the APK again.

---

## What Boop is

Boop is an offline companion app for WHOOP straps (4.0 and 5.0 / MG). It pairs with the strap over
Bluetooth, keeps everything in a database on your phone, and works out Charge (recovery), Effort
(strain), Rest (sleep) and HRV on the phone itself. There's no WHOOP account, no WHOOP cloud and no
Boop server.

It started as a fork of [NOOP](https://github.com/ryanbr/noop) and keeps NOOP's strap support and
on-device scoring. On top of that it adds a darker dot-matrix design and the trackers below.

> **Not affiliated with WHOOP.** Boop is an unofficial, independent project. "WHOOP" is used only to
> name the hardware it talks to. Use it only with a strap you own. **Boop is not a medical device**:
> every number is an estimate, not clinical data. See [`DISCLAIMER.md`](DISCLAIMER.md).

---

## Features

### New in Boop

| Feature | What it does |
|---|---|
| **Dot-matrix look** | A dark design built from dots, with the Aurora colours. Charge, Effort and Rest are glowing dot spheres. |
| **Sleep card on Today** | Last night's score, bed and wake times and hours slept, right on the home screen. |
| **Learns from your sleep edits** | Fix a bedtime or wake time once and Boop learns how far off it was, so later nights come out closer. |
| **Weight** | A daily weigh-in with a trend, a goal and a morning reminder. **Weigh-in from photo** reads the number off a picture of your scale. |
| **Wim Hof breathing** | Guided rounds with breath counts and retention holds, optional tones or voice, your own audio, and heart-rate traces for each round. Double-tap the strap to finish a session. |
| **Journal** | Tap tiles for your habits (once for Yes, twice for No), plus "What did you learn today?" and other written prompts. Starts empty; add habits in one tap from quick picks. |
| **Skin** | A daily selfie with the date and time stamped bottom-left, a side-by-side compare with a slider, a check-in and a reminder. Photos are encrypted on the phone (AES-256-GCM, key in the Android Keystore). |
| **App lock** | Fingerprint, face or phone PIN to open Boop. The strap keeps syncing in the background while it's locked. |
| **Coach morning brief** | Your AI Coach's daily summary arrives as a notification at the time you pick, even when the phone is dozing. |
| **Battery-pack ring** | When the WHOOP battery pack is clipped on, Today shows its charge as a second ring. |
| **Backups and logs** | Weight, Wim Hof, blood pressure, journal and skin entries are included in backups. Logs can be saved to a folder you choose so you can share them when something goes wrong. |

### From NOOP

Everything NOOP's Android app does is still here, including:

- **Today**: Charge, Effort and Rest, recovery vitals (HRV, resting heart rate, breathing), heart rate and strap battery.
- **Sleep**: stages, efficiency, sleep debt and past nights.
- **Trends**: week, month and six-month views of any metric.
- **Live heart rate**, **Workouts**, **Stress & Breathe** (paced breathing with strap buzzes), **Health** (vitals, blood pressure, lab results) and **Insights**.
- **Alarms**: a smart alarm that buzzes the strap, with a wake window.
- **Import** your WHOOP CSV export, Health Connect data or Apple Health export once, and it's on your phone for good.
- **AI Coach** (optional): ask about your data in plain words using your own OpenAI, Anthropic or Google Gemini key.

---

## Strap support

| Strap | Status |
|---|---|
| **WHOOP 4.0** | ✅ The tested path: live heart rate, Charge, Effort, Rest and history sync. |
| **WHOOP 5.0 / MG** | 🧪 Live heart rate works. Deeper metrics (sleep stages, skin temperature, SpO₂, overnight HRV) are still incomplete from the strap alone, so some screens will be thinner. |
| **Oura Ring** | 🧪 Experimental only, inherited from NOOP. See NOOP's [Oura notes](https://github.com/ryanbr/noop#oura-ring-support). |

> **Pairing a WHOOP 5.0 / MG.** A strap bonds to one device at a time, usually the official WHOOP app.
> 1. Fully close the WHOOP app (or turn that phone's Bluetooth off).
> 2. Tap the band firmly until its lights flash blue (pairing mode).
> 3. In Boop, choose **WHOOP 5.0 / MG**, then **Scan and connect**. It can take a couple of tries.
>
> If heart rate shows but buzzes, alarms, double-tap and history don't work, the strap is still bonded
> somewhere else. Free it from everything else and pair again. The WHOOP app may need to re-pair
> afterwards.

**What to expect at first:** live heart rate shows as soon as the strap connects. Effort and Rest fill
in after the strap's history syncs (the first few minutes). Charge needs a few nights to learn your
baseline. Importing your WHOOP export fills in your history in about a minute.

---

## Privacy

- **On your phone.** Strap data, imports, journal, weight, blood pressure and selfies stay in Boop's
  storage on your phone. There's no account, no Boop server and no analytics.
- **Selfies are encrypted.** Each photo is sealed with AES-256-GCM using a key kept in the Android
  Keystore (hardware-backed where the phone supports it). Backups include your selfies as ordinary photos so they can be restored, so keep backup files somewhere private.
- **AI is opt-in and uses your own key.** Nothing goes to an AI provider until you add a key. The Coach
  sends a short summary of recent numbers plus your question. **Weigh-in from photo** and blood
  pressure from photo send that one picture to your chosen provider, after asking you first.
- **Backups and logs go where you put them.** Boop writes them to a folder you pick; it never uploads
  them.

NOOP's full network and privacy inventory, which Boop inherits, is in
[`docs/PRIVACY_SECURITY.md`](docs/PRIVACY_SECURITY.md).

---

## For developers

- The Android app is in [`android/`](android/) (Kotlin, Jetpack Compose, Room; flavours `Full` and `Demo`).
- Unit tests: `cd android && ./gradlew testFullDebugUnitTest`
- The Swift folders (`Strand/`, `StrandiOS/`, `Packages/` and others) are NOOP's macOS and iOS apps. Boop
  doesn't change them; they're kept so the shared protocol docs and history stay intact.
- Working notes: [`AGENTS.md`](AGENTS.md), [`docs/CONTRIBUTING.md`](docs/CONTRIBUTING.md) and
  [`docs/BUILD.md`](docs/BUILD.md) come from NOOP and still apply to the Android code.

---

## Credits

Boop is built on [**NOOP**](https://github.com/ryanbr/noop) and everyone who works on it. NOOP in turn
credits:

- **`johnmiddleton12/my-whoop`** for the WHOOP 4.0 Bluetooth protocol.
- **`b-nnett/goose`** for the WHOOP 5.0 / MG protocol documentation.
- **`groue/GRDB.swift`** and **`weichsel/ZIPFoundation`** (MIT) on the Swift side.

Neither Boop nor NOOP contains WHOOP code, firmware, logos or assets, and neither gets around any DRM.
Full detail is in [`ATTRIBUTION.md`](ATTRIBUTION.md) and [`NOTICE`](NOTICE).

---

## Disclaimer

Boop is an unofficial, non-commercial project and is **not affiliated with, endorsed by, or connected to
WHOOP, Inc.**

**Boop is not a medical device.** Heart rate, HRV, Charge, Effort, sleep stages, SpO₂, breathing rate,
skin temperature, weight-from-photo and blood-pressure-from-photo readings are estimates. They aren't
clinically validated and aren't medical advice; talk to a qualified professional about your health.
Wim Hof breathing can make you light-headed: always sit or lie down, and never do it in water or while
driving.

Provided **as is**, with **no warranty**. You use it at your own risk. Full notice:
[`DISCLAIMER.md`](DISCLAIMER.md).

---

## License

Boop uses the same licence as NOOP, the [PolyForm Noncommercial License 1.0.0](LICENSE): you're free to
use, change, fork and share it for any **non-commercial** purpose. Selling it or putting it in a paid
product isn't allowed. Keep the [`LICENSE`](LICENSE) and the `Copyright 2026 NoopApp` notice when you
share it. Bundled libraries keep their own licences (see [`NOTICE`](NOTICE)).

Changes in this fork: [`CHANGELOG.md`](CHANGELOG.md) is NOOP's release history up to the fork point; Boop's
own changes are in this repository's commit history.
