# Google Play release preparation

## Upload key and AAB

New Play apps publish an Android App Bundle (`.aab`) and enroll in Play App Signing. The repository does not contain a signing key. Keep the upload keystore backed up offline and never commit it or paste its passwords into chat.

Create an upload key locally:

```sh
keytool -genkeypair -v -keystore adsdown-upload.jks -storetype JKS -alias adsdown-upload -keyalg RSA -keysize 2048 -validity 10000
```

Add these GitHub Actions repository secrets:

- `ADS_DOWN_UPLOAD_KEYSTORE_BASE64` - Base64-encoded keystore bytes.
- `ADS_DOWN_STORE_PASSWORD` - Keystore password.
- `ADS_DOWN_KEY_ALIAS` - `adsdown-upload` (or the alias you chose).
- `ADS_DOWN_KEY_PASSWORD` - Key password.

On Windows PowerShell, encode the file with:

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("adsdown-upload.jks"))
```

Run **Play Store AAB** from the Actions tab to build and verify a signed Play-flavor bundle. Release builds fail closed when signing is missing. CI builds both debug variants: `full` retains broad package visibility for the complete sideload experience, while `play` uses launcher-only package visibility. DNS and domain filtering remain unchanged; the Play flavor's per-app screen cannot list non-launchable apps. The ad-blocking policy concern remains unresolved for both variants.

## Store setup still required

- Enable GitHub Pages from the repository's `docs/` folder. The public policy page will be `https://hrishi025.github.io/AdsDown/privacy.html`; until Pages is enabled and live, do not enter that URL in Play Console.
- Complete the VpnService declaration and special-use foreground-service declaration in Play Console. Explain that filtering is local, document DNS providers and traffic handling, and provide the requested demonstration video.
- Complete the Data safety form, content rating, target-audience, ads, app-access, and developer-contact declarations accurately.
- Prepare the store listing, 512x512 PNG icon, feature graphic, and real screenshots from the released UI.
- Personal Play developer accounts created after November 13, 2023 need a closed test with at least 12 opted-in testers for 14 continuous days before requesting production access.
- `targetSdk` 36 meets Google's current API-level requirement for new mobile submissions. The current ARM64 native library has 16 KB ELF segment alignment, and the debug APK passed `zipalign -P 16`.

## Policy gate

Google Play's [Device and Network Abuse policy](https://support.google.com/googleplay/android-developer/answer/9888379) lists apps that block or interfere with another app displaying ads as a prohibited example. AdsDown's current core feature is cross-app ad blocking, so Play approval is a significant unresolved risk; code changes cannot guarantee acceptance. Review the current policy and obtain Google's guidance before submitting. A Play-specific build that removes cross-app ad blocking would be a product change; the full-featured build can remain available outside Play.

The MIT `LICENSE` applies to AdsDown's original code, not third-party filter lists or dependencies, which retain their own licenses. MIT licensing is not itself a Google Play requirement.
