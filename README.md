<div align="center">
  <img src="assets/adsdown-logo.svg" alt="AdsDown shield logo" width="128">
  <h1>AdsDown</h1>
  <p><strong>Ad and tracker protection for Android</strong></p>
  <p>Filter traffic on-device with Android's VPN service and a native Rust engine.</p>
  <p>
    <a href="https://github.com/hrishi025/AdsDown/actions/workflows/build.yml">
      <img src="https://github.com/hrishi025/AdsDown/actions/workflows/build.yml/badge.svg?branch=master" alt="Build APK">
    </a>
    <img src="https://img.shields.io/badge/Android-10%2B-3DDC84?logo=android" alt="Android 10 or newer">
    <img src="https://img.shields.io/badge/Architecture-arm64--v8a-527FFF" alt="ARM64">
    <img src="https://img.shields.io/badge/Core-Rust-orange?logo=rust" alt="Rust core">
    <a href="https://github.com/hrishi025/AdsDown/stargazers">
      <img src="https://img.shields.io/github/stars/hrishi025/AdsDown?style=social" alt="GitHub stars">
    </a>
  </p>
</div>

<p align="center">
  <a href="#features">Features</a> |
  <a href="#download-and-install">Download</a> |
  <a href="#build-from-source">Build</a> |
  <a href="#privacy-and-limitations">Privacy</a> |
  <a href="#contributing">Contributing</a>
</p>

AdsDown is an Android ad and tracker blocker built around `VpnService`. It processes traffic locally and forwards allowed connections through the device's active network; it does not route traffic through an AdsDown-operated VPN server.

DNS queries are sent to the resolver selected in the app. Filter lists are downloaded from their respective publishers.

## Features

- **Domain filtering:** Built-in and custom filter lists, plus personal allow and block rules.
- **Encrypted DNS:** Choose plain DNS, DNS-over-TLS, DNS-over-HTTPS, or configure a custom upstream.
- **Per-app controls:** Configure filtering, bypass, and network firewall rules for individual apps.
- **Activity and statistics:** Review recent requests and see blocking totals.
- **HTTPS hostname filtering:** Domains can still be filtered, but HTTPS page decryption is not implemented yet. The local certificate setup does not currently decrypt HTTPS pages.

## Download and install

Debug APK artifacts are created by [GitHub Actions](https://github.com/hrishi025/AdsDown/actions/workflows/build.yml).

1. Open the latest successful **Build APK** workflow run on `master`.
2. Download and extract the `app-full-debug` artifact.
3. Install `app-full-debug.apk` on an Android 10+ ARM64 device.
4. Open AdsDown, choose your DNS and filters, then start protection and approve Android's VPN prompt.

The signed Play Store bundle is built separately by the manual [Play Store AAB workflow](https://github.com/hrishi025/AdsDown/actions/workflows/play-release.yml) after upload-key secrets are configured. See [`PLAY_STORE_RELEASE.md`](PLAY_STORE_RELEASE.md).

## Build from source

### Requirements

- Android 10 (API 29) or newer; `arm64-v8a` device support.
- JDK 17 or newer.
- Android SDK Platform 37.0, Build Tools 36.1.0, and NDK 30.0.16248370.
- Rust stable with the `aarch64-linux-android` target and `cargo-ndk` 4.1.2.

### Build the debug APK

Install the Rust Android target and `cargo-ndk`, then run the Gradle wrapper from the repository root.

Windows PowerShell:

```powershell
rustup target add aarch64-linux-android
cargo install cargo-ndk --version 4.1.2
.\gradlew.bat assembleFullDebug
```

macOS or Linux:

```sh
rustup target add aarch64-linux-android
cargo install cargo-ndk --version 4.1.2
./gradlew assembleFullDebug
```

Gradle builds the Rust core for ARM64 as part of the APK build. If the NDK is not detected automatically, set `ANDROID_NDK_HOME` to the installed NDK directory. The full-featured sideload APK is written to `app/build/outputs/apk/full/debug/app-full-debug.apk`. The Play flavor uses narrower package visibility.

Run the Rust unit tests separately:

```sh
cd core
cargo test
```

## Privacy and limitations

- AdsDown has no remote VPN relay. DNS requests still reach the DNS provider configured in the app, and filter-list downloads connect to their publishers.
- Read the [Privacy Policy](PRIVACY.md) for local data handling and third-party DNS/list providers.
- Android allows only one active VPN service at a time; AdsDown cannot run alongside another VPN app.
- HTTPS page decryption is not implemented. The optional certificate wizard does not currently decrypt HTTPS traffic.
- The Android application ID is `com.adsdown.app`; only the `arm64-v8a` ABI is currently configured.

## Project layout

- `app/` - Android application, Compose UI, VPN service, and JNI bridge.
- `core/` - Rust packet engine, DNS handling, filter parser, and HTTPS proxy.
- `.github/workflows/build.yml` - CI workflow that tests Rust and builds APK artifacts.

## License

AdsDown's original code is released under the [MIT License](LICENSE). Third-party dependencies and filter lists retain their own licenses and terms.

## Play Store status

See [`PLAY_STORE_RELEASE.md`](PLAY_STORE_RELEASE.md) for the signing, privacy, asset, and Play Console checklist. Approval is not guaranteed; AdsDown's cross-app ad blocking may conflict with Google Play's Device and Network Abuse policy.

## Contributing

Bug reports and feature requests are welcome in [GitHub Issues](https://github.com/hrishi025/AdsDown/issues). For code changes, open an issue first for larger proposals and include the results of `cargo test` and `./gradlew assembleFullDebug assemblePlayDebug` in your pull request.

## Support AdsDown

If AdsDown is useful to you, starring the repository or supporting development is appreciated.

<p align="center">
  <a href="https://github.com/hrishi025/AdsDown/stargazers">
    <img src="https://img.shields.io/badge/Star%20on%20GitHub-181717?style=for-the-badge&amp;logo=github&amp;logoColor=white" alt="Star AdsDown on GitHub">
  </a>
  <a href="https://buymeacoffee.com/hrishi025">
    <img src="https://img.shields.io/badge/Buy%20Me%20a%20Coffee-Support%20AdsDown-FFDD00?style=for-the-badge&amp;logo=buy-me-a-coffee&amp;logoColor=black" alt="Buy me a coffee">
  </a>
</p>
