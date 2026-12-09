# AdsDown Privacy Policy

Last updated: December 9, 2026

AdsDown is maintained by `hrishi025`. AdsDown has no account system, analytics SDK, advertising SDK, or AdsDown-operated VPN relay. This policy describes the current app behavior.

## Information processed on your device

When protection is enabled, AdsDown routes network packets through Android's local `VpnService` interface so its filtering engine can apply DNS, hostname, and firewall rules. To display the Activity, statistics, and per-app controls, AdsDown processes network metadata such as domains, app identity, timestamps, and allow/block results. AdsDown also queries installed apps locally for per-app controls. The Play flavor only sees launchable apps; the full sideload flavor uses broader package visibility. This information and the selected-app list are stored or processed locally and are not uploaded to AdsDown.

Settings, custom rules, downloaded filter lists, and statistics are kept in the app's private storage. You can reset statistics in Settings. Uninstalling AdsDown removes its private app data.

## Information sent to other services

- DNS queries are sent to the DNS resolver selected in AdsDown. Depending on your selection, DNS uses plain DNS, DNS-over-TLS, or DNS-over-HTTPS. The selected resolver may receive and process those queries under its own privacy policy.
- Enabled filter lists are downloaded from their publishers. Custom lists are downloaded from the URLs you enter. Those servers receive ordinary network requests from your device.
- AdsDown does not send browsing logs, app inventory, or statistics to an AdsDown server.

## Optional certificate

The app can create a local certificate and save its public certificate file to Downloads if you choose to use the certificate setup. Its private key is protected using Android Keystore and is not uploaded. HTTPS page decryption is not currently implemented; AdsDown does not currently use this certificate to decrypt HTTPS pages. If you install the certificate in Android's user trust store, remove it yourself in Android security settings when you no longer need it. The exported certificate file in Downloads may also need to be deleted manually.

## Data deletion and control

Stop protection at any time from the app or its persistent notification. Reset statistics in Settings to clear request history and counters. Remove custom filter lists and rules in the Filters screen. Uninstalling the app deletes its private app data; certificates installed in Android's system settings and files exported to Downloads are managed separately by Android and must be removed there.

## Children

AdsDown is a general-purpose network utility and is not designed specifically for children.

## Contact

For privacy questions, use [GitHub Issues](https://github.com/hrishi025/AdsDown/issues). Do not post private information in a public issue.
