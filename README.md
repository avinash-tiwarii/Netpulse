# NetPulse (Zero-Dependency Android Internet Monitor)

A lightweight, 100% offline Android app (no `INTERNET` permission, zero third-party dependencies) that tracks real-time internet usage and displays a persistent notification banner naming the apps actively using data.

## Features
- **Live Notification Banner:** Shows real-time download/upload speed (`TrafficStats`, updated every 1s), active network type (Wi-Fi / Mobile), and the names of apps actively transferring data in the last 60 seconds.
- **Per-App Dashboard:** Lists **Active Now (Last 60s)** and **Today's Per-App Usage** split by Wi-Fi and Mobile data. Tap any app row to jump straight to its Android App Info page (to force-stop or restrict background data).
- **No VPN Slot Needed:** Uses Android's `NetworkStatsManager` + `TrafficStats` so you can keep using your VPN or Private DNS alongside it.
- **Privacy First:** Does not request the `INTERNET` permission.

## Build the APK Without Installing Android Studio (GitHub Actions)
1. Unzip `NetPulse-Android.zip` and push the `NetPulse` folder to a GitHub repository.
2. Go to the **Actions** tab → **Build NetPulse Debug APK** → run the workflow (or push to `main`).
3. Download the `NetPulse-debug-apk` artifact and install `app-debug.apk` on your phone.

## Build Locally in Android Studio
1. Open the unzipped `NetPulse` folder in Android Studio (AGP 8.5.2 / Gradle 8.7 / JDK 17).
2. Let Gradle sync and run **Build → Build Bundle(s) / APK(s) → Build APK(s)**.

## First-Time Phone Setup
1. Open **NetPulse** and allow **Notifications** (Android 13+).
2. Tap **Grant Usage Access** and enable NetPulse under Android's *Usage access* settings.
3. Tap **Start Live Banner**.
4. *(Recommended for MIUI / HyperOS / Xiaomi / POCO)*: Tap **Battery Settings** inside NetPulse and set battery saver to **No restrictions** (and enable **Autostart** in App Info) so the OS does not kill the persistent notification banner in the background.

## Note on Android OS Per-App Update Timing
Total download/upload speed updates every **1 second**. Per-app byte counters come from Android's `NetworkStatsManager`, which the OS flushes in short intervals (typically a few seconds up to ~1–2 minutes depending on the device). NetPulse detects every per-app delta as soon as the OS flushes it and highlights active apps in the notification banner for 60 seconds.
