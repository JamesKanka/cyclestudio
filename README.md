# CycleStudio (Peloton Custom Cycling Hub)

A standalone, subscription-free Android cycling platform built for the **Peloton Bike (`PLTN-RB1VQ`, Android 11 / SDK 30)** — zero `/system` modifications, 100% reversible, multi-rider household support, and built-in **1-tap on-bike updates**.

---

## Highlights
- **Multi-Rider Family Hub:** Full-screen rider picker on startup/wake with customizable names, avatars/photos, FTP, weight, Max HR, 7 Power Zones, streaks, PRs, and a shared Weekly Family Goal bar.
- **Native 30 Hz Peloton Telemetry:** Reads live cadence, resistance, watts, and speed directly from `AffernetService` — no Peloton subscription required.
- **60 FPS Cadence-Powered Arcade (7 Games):**
  - **Paper Route:** Endless retro neighborhood with smooth perspective-shaded hills, climb effort & bike-balance gauge, dog sprints, 128-step chiptune soundtrack + SFX, and optional **zero-capture Camera Lean-to-Steer & Air-Throw** gestures.
  - **Beat Rider:** Lanebreak-style 6-lane resistance & cadence rhythm ride.
  - **Family Grand Prix:** Race your household's live ghost PRs.
  - **Power Breaker, Deep-Sea Monster Reel, Neon Highway, & Hill Dash.**
- **Pro Structured Workouts (`.zwo` / `.mrc` / `.erg`):** Built-in workout library, Quick Generator, live Target Power Gauge, Voice Coach, Intensity Bias (`±5%`), and **Floating Structured Workout HUD** over YouTube / SmartTube.
- **GPX Real-World Climbs:** Built-in iconic climbs (Alpe d'Huez, Mont Ventoux, Sa Calobra, etc.) + custom `.gpx` upload.
- **Ad-Free Video Rides & Floating HUD:** Pair with **SmartTube** (YouTube) or streaming apps with a top chrome bar, live Back button, Auto-Pause on 0 RPM, and repeat-class PR tracking.
- **Bluetooth LE Heart Rate + FTMS Smart-Trainer Cast:** Pair HR straps / Apple Watch (HeartCast) and broadcast live watts/cadence (`"CycleStudio Bike"`) to Apple Watch, Zwift, MyWhoosh, or Garmin.
- **Local Wi-Fi Companion Portal (`http://<peloton-ip>:8088`):** Manage profiles, upload workouts/GPX, send YouTube links, download `.fit` files & ride photos, and back up/restore your entire database as a `.zip`.
- **1-Tap Over-the-Air Updates:** Once installed, future updates download and install directly on the Peloton touchscreen without needing a laptop again.

---

## How to Install on a Peloton Bike (One-Time Setup)

> **Safe & Reversible:** CycleStudio installs as a regular Android app and never modifies `/system` or wipes your Peloton. You can switch back to the stock Peloton screen anytime in one tap.

### What You Need
- A Peloton Bike (Gen 2 / Gen 3 Bike or Bike+) connected to your home Wi-Fi
- A **Mac** or **Windows PC**
- Either a **USB cable** (Micro-USB or USB-C depending on your bike model, data-capable) **OR** both the bike and your computer on the same Wi-Fi network
- **Android Platform Tools (`adb`)** on your computer:
  - **Mac:** Open Terminal and run `brew install android-platform-tools` *(or download the zip from [Google Platform Tools](https://developer.android.com/tools/releases/platform-tools))*
  - **Windows:** Download & unzip [Google Platform Tools](https://developer.android.com/tools/releases/platform-tools) and add the folder to your `PATH` (or drop `adb.exe` into the `scripts/` folder)

---

### Step 1: Turn On Developer Options & Debugging on the Peloton
1. On your Peloton screen, tap the **Settings** gear icon (or the **three dots** in the bottom-right corner on the login screen) → **Device Settings** → **About Tablet**.
2. Tap **Build Number** **7 times** quickly until it says *"You are now a developer!"*.
3. Press **Back**, open **System** → **Developer Options**.
4. Turn ON **USB Debugging**.
   - *(Optional — for Wireless install without a cable: also turn ON **Wireless Debugging**, tap **Wireless Debugging** to view the IP address & port, e.g. `192.168.1.120:38421`.)*

---

### Step 2: Run the 1-Click Installer
1. Plug the USB cable between your computer and the Peloton tablet (or have your Peloton's Wireless Debugging `IP:PORT` ready).
2. Run the installer script:
   - **Mac:** Double-click [`scripts/install-peloton.command`](scripts/install-peloton.command) *(or run `./scripts/install-peloton.sh` in Terminal)*
   - **Windows:** Double-click [`scripts/install-peloton.bat`](scripts/install-peloton.bat)
3. When prompted, paste the **CycleStudio APK download link** shared with you (or pass the path to a local `.apk` file).
4. Watch the Peloton screen for the **"Allow USB debugging?"** popup → check **Always allow from this computer** → tap **Allow**.
5. When asked **"Set CycleStudio as the Peloton's default Home screen?"**, press **Y** (you can revert anytime).

The script installs CycleStudio, grants every required permission (Floating HUD overlay, Brightness/Volume slider, Camera for photos & Lean Steer, Bluetooth LE, Back-button navigation, and 1-tap OTA updates), and launches CycleStudio automatically!

<details>
<summary><strong>Manual ADB Commands (if you prefer running commands yourself)</strong></summary>

```bash
# 1. Verify connection (or: adb connect <PELOTON_IP>:<PORT>)
adb devices

# 2. Install the APK
adb install -r CycleStudio-latest.apk

# 3. Grant required permissions (zero /system edits)
adb shell appops set com.cyclestudio.app SYSTEM_ALERT_WINDOW allow
adb shell appops set com.cyclestudio.app WRITE_SETTINGS allow
adb shell appops set com.cyclestudio.app REQUEST_INSTALL_PACKAGES allow
adb shell pm grant com.cyclestudio.app android.permission.CAMERA
adb shell pm grant com.cyclestudio.app android.permission.ACCESS_FINE_LOCATION
adb shell settings put secure enabled_accessibility_services com.cyclestudio.app/com.cyclestudio.app.service.CycleNavAccessibilityService
adb shell settings put secure accessibility_enabled 1

# 4. Set CycleStudio as default Home launcher (optional & reversible)
adb shell cmd package set-home-activity com.cyclestudio.app/.MainActivity

# 5. Launch CycleStudio
adb shell am start -n com.cyclestudio.app/.MainActivity
```

</details>

---

### Step 3: Set Up Your Household Profiles
1. On the CycleStudio Welcome screen, tap **Manage / Edit Profiles**.
2. Rename **Rider 1 / Rider 2 / Guest** (or add/remove riders) with each person's name, color, FTP, and optional profile photo.
3. *(Optional)* For ad-free YouTube spin classes & scenic rides, sideload [SmartTube](https://github.com/yuliskov/SmartTube) (`adb install smarttube.apk`) — CycleStudio automatically routes Video Hub favorites into SmartTube with the Floating HUD!
4. *(Optional)* For **Paper Route Camera Lean-to-Steer & Air-Throw**, toggle **`Lean Steer: ON`** in Paper Route and slide open the physical camera cover at the top of the Peloton screen. *(Zero images are ever captured, stored, or displayed.)*

---

## Getting Future Updates (No Computer Needed!)

Once installed from a signed release APK, updating takes **10 seconds right on the Peloton screen**:
1. When a new version is published, a green **`UPDATE vX.Y`** badge appears in the top bar (or open **Apps & HUD → Check for Updates**).
2. Tap **`Download & Install`** → CycleStudio downloads the update, verifies its SHA-256 checksum, and opens Android's installer.
3. Tap **Update** → all of your rides, profiles, photos, and high scores stay intact!

*(Tip: After an in-app update, if the Floating HUD Back button ever stops working over SmartTube/Netflix, go to Android Settings → Accessibility → turn **CycleStudio Back Navigation** back ON.)*

---

## Returning to the Stock Peloton Screen Anytime
- **On the touchscreen:** Open **Apps & HUD → Home Launcher Settings** and select **Peloton**.
- **Or via ADB:**
  ```bash
  adb shell cmd package set-home-activity com.peloton.launcher/.MainActivity
  ```

---

## Developer & Release Maintainer Guide

### Build Locally from Source
Requires **JDK 17** and Android SDK (API 34):
```bash
cd cyclestudio
./gradlew assembleDebug
```

### Publishing a Signed OTA Update for Family Bikes
1. Generate a persistent release keystore **outside git** (e.g., `~/.cyclestudio-signing/cyclestudio-release.jks`) and add gitignored `cyclestudio/keystore.properties`:
   ```properties
   storeFile=/path/to/cyclestudio-release.jks
   storePassword=...
   keyAlias=cyclestudio
   keyPassword=...
   ```
2. Add gitignored `cyclestudio/release.env` pointing to your static release host (e.g., Cloudflare Workers static assets):
   ```bash
   RELEASE_SITE_DIR=/path/to/your-worker-app
   RELEASE_BASE_URL=https://your-domain.com/releases
   ```
3. Bump `versionCode` & `versionName` in `cyclestudio/app/build.gradle.kts` and run:
   ```bash
   ./scripts/publish-release.sh "Short summary of what's new!"
   ```
   This builds the signed release APK (with `UPDATE_FEED_URL` baked in), writes `latest.json` with its SHA-256 hash, and deploys it so every family bike sees the 1-tap update automatically!
