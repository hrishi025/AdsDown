# AdsDown

On-device ad and tracker protection for Android. AdsDown uses Android's `VpnService` and a local Rust packet engine to filter traffic without sending it through a remote VPN provider.

## Features

- Filter ads, trackers, and custom domains with downloadable and user-defined rules.
- Choose plain DNS, DNS-over-TLS, or DNS-over-HTTPS upstreams.
- Apply filtering, firewall, and bypass rules per app.
- Inspect live requests and review blocking statistics.
- Optionally filter HTTPS traffic after setting up AdsDown's on-device certificate. Apps that reject user-installed certificates or use certificate pinning may not be inspectable.

DNS requests still go to the upstream resolver selected in the app.

## Requirements

- Android 10 (API 29) or newer.
- An ARM64 Android device (`arm64-v8a`).
- JDK 17 or newer, the Android SDK/NDK, Rust, and `cargo-ndk` to build from source.

## Build

On Windows:

```powershell
.\gradlew.bat assembleDebug
```

On macOS or Linux:

```sh
./gradlew assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. The Gradle build also compiles the Rust core; configure `ANDROID_NDK_HOME` if the NDK is not detected automatically.

## Notes

- AdsDown uses Android's single active VPN slot, so it cannot run at the same time as another VPN.
- The Android application ID is currently `com.adblockvpn.app`; the visible app name is AdsDown.
