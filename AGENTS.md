# AdsDown

On-device ad/tracker blocker for Android built on `VpnService`.

- `app/` – Kotlin + Jetpack Compose app (UI, `BlockerVpnService`, JNI bridge `core/NativeCore.kt`).
- `core/` – Rust packet engine (`libadblockcore.so`): user-space TCP/IP stack (`ipstack`) on the VPN
  interface, relays flows through real sockets. The app excludes its own package from the VPN so the
  core's sockets do not loop back.
- VPN addresses in `app/.../vpn/VpnConfig.kt` must match the constants in `core/src/engine.rs`.
- Core modules: `filter.rs` (rule parser + hash matcher), `dns.rs` (wire format, blocking modes, TTL-accurate
  cache with stale serving), `upstream.rs` (plain / DoT / DoH over HTTP/2, bootstrap, fallback; rustls+ring),
  `sniff.rs` (TLS SNI / HTTP Host), `stats.rs` (counters, per-app totals, log as JSON), `engine.rs` (flow
  dispatch, per-app firewall/bypass, `Metered` byte counting), `lib.rs` (JNI; engine config is JSON).
- App: `Graph` (in `AdsDownApp.kt`) holds `Settings`, `FilterRepository`, `AppRepository`, `StatsStore`.
  The service polls the core every second and feeds `StatsStore` (hourly history, per-app lifetime totals).
- UI: Compose with own theme in `ui/theme/Theme.kt` (`MaterialTheme.extended` for semantic colors) and shared
  components in `ui/components/Components.kt`. Screens: Dashboard, Activity, Apps, Filters, Settings.
- Release build uses R8; JNI entry points are kept by `app/proguard-rules.pro`.
- JNI: `external fun`s in the Kotlin `object NativeCore` are instance methods, so the second JNI argument is the
  object, not a `jclass`. Native code calls back `NativeCore.ownerUid` (static) for per-app attribution.
- All native calls go through `CoreSession` (one lock) so the handle is never used after `stop`.
- IPv6 is routed into the VPN only when the underlying network has an IPv6 default route (otherwise apps
  try IPv6 through us and fail).
- Filter lists download into `filesDir/filters/`; user rules live in `filesDir/user_rules.txt`.

## Testing on the phone

- Wireless adb: `adb pair <ip:port> <code>`, then the device appears via mDNS (`adb devices`).
- Blocking check from the shell (its traffic goes through the VPN):
  `adb shell 'ping -c1 -W1 doubleclick.net'` resolves to 127.0.0.1/0.0.0.0 when blocked.
- Crashes: `adb logcat -d -b crash`.
- Do not drive the phone UI with `adb shell input` while the user is using it; taps land in whatever app is open.
- `adb install` of the release APK may be rejected by on-device verification; install it manually from the phone.
- Live upstream check (host): a throwaway test calling `upstream::Resolver::new(&[spec], &[]).probe()`.

## Toolchain (Windows)

- Android SDK: `%LOCALAPPDATA%\Android\Sdk` (platform 36 + 37.0, build-tools 36.1.0, NDK 30.0.16248370).
- JDK 21 on PATH (Gradle/AGP need 17+). Rust via rustup at `%USERPROFILE%\.cargo\bin`, target
  `aarch64-linux-android`, `cargo-ndk` 4.1.2.
- In a fresh Git Bash shell: `export PATH="$HOME/.cargo/bin:$PATH"` and set
  `ANDROID_NDK_HOME` to the NDK path if not inherited.

## Commands

- Rust unit tests: `cd core && cargo test`
- Debug APK (also builds the Rust core via the `buildRustCore` task): `./gradlew assembleDebug`
- Install on phone: `adb install -r app/build/outputs/apk/debug/app-debug.apk`
- Core logs: `adb logcat -s adblockcore BlockerVpnService`

## Versions

Pinned to releases at least 7 days old: AGP 9.4.1, Gradle 9.8.2, Kotlin 2.4.21, Compose BOM 2026.09.00.
`compileSdk` is 37 because `androidx.core` 1.19 requires it; `targetSdk` is 36 (Android 16).
