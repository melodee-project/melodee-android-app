# Releasing a sideload APK

This repository publishes signed, installable APKs through
[GitHub Releases](https://github.com/melodee-project/melodee-android-app/releases). The
release artifact is a single universal APK for Android 10 (API 29) and newer; it is the
same application that the debug build exercises, with R8 and resource shrinking enabled.

The app is streaming-only and still requires a Melodee server. A release does not add
mock data, offline music or a download feature.

## How a release is produced

The workflow is [`.github/workflows/release.yml`](../.github/workflows/release.yml). It
runs on every `v*` tag push and on manual dispatch.

1. Resolve the version from the tag (`v2026.12.2` → `2026.12.2`) or the dispatch input.
   Releases use Calendar Versioning (`YYYY.MM.MICRO`), for example `2026.12.2`. The
   numeric version code is `major × 10000 + minor × 100 + patch`, so `2026.12.2` is
   `20261202` and later releases increase monotonically.
2. Run the same verification gates as the main workflow: `:core:test`,
   `:app:testDebugUnitTest`, `:app:lintDebug` and `:app:assembleRelease`.
3. Assemble the signed `release` build with the repository signing secrets.
4. Verify the APK with `apksigner`, check the package id, version code, minimum/target SDK
   and that the artifact is not debuggable, then write a SHA-256 checksum and release
   notes containing the signing certificate digest.
5. Create or update the GitHub Release and attach the APK and `SHA256SUMS`.

## Required repository secrets

The release workflow fails before building if any of these are missing. They are set once
by a repository administrator under **Settings → Secrets and variables → Actions**.

| Secret | Purpose |
|---|---|
| `MELODEE_RELEASE_KEYSTORE_BASE64` | Base64 of the PKCS#12 release keystore |
| `MELODEE_RELEASE_STORE_PASSWORD` | Keystore password |
| `MELODEE_RELEASE_KEY_ALIAS` | Key alias (`melodee`) |
| `MELODEE_RELEASE_KEY_PASSWORD` | Key password |

Do not commit the keystore, its passwords, or a base64 copy to the repository. Keep an
encrypted backup of the keystore and passwords somewhere outside this repository. Losing
the key means future releases cannot upgrade an installed app; the user must uninstall it
first, which removes app data.

The current signing certificate SHA-256 fingerprint is:

```text
CC:6F:A4:15:5E:48:07:B8:42:0D:C3:7A:0A:18:07:2D:3C:0E:6E:84:A7:9F:89:B1:9A:CA:D0:92:67:4C:80:96
```

## Publish a release

```bash
git tag v2026.12.2
git push origin v2026.12.2
```

Or run **Actions → Release → Run workflow** and provide the version without the leading
`v`. A manual dispatch creates the tag at the selected commit if it does not already
exist.

Tags containing a suffix (for example `v0.2.0-rc1`) are published as GitHub pre-releases.

## Install on a phone

1. Open the release page on the phone and download `melodee-<version>.apk`.
2. Allow the browser or file manager to install unknown apps when prompted. This is the
   usual sideloading permission; it does not require a rooted or debuggable phone. A
   phone with Developer options and USB debugging enabled works the same way and can also
   install with `adb install`.
3. Open the downloaded APK and tap **Install**.
4. Launch **Melodee**, enter the Melodee server's HTTPS origin, and approve the device code
   in the browser page that opens.

The `melodee-android` client id must be registered by the server, as described in the
README's server prerequisites.

## Verify a download

```bash
sha256sum -c SHA256SUMS
apksigner verify --print-certs melodee-<version>.apk
```

The certificate digest must match the fingerprint recorded above and in the release notes.

## Upgrades and key rotation

All releases use the same signing key, so a newer APK installs over the previous one and
keeps the server origin, account record and queue data. If the key is ever replaced, the
new APK has a different signature: Android refuses the in-place update, and the old app
must be uninstalled first (which deletes its data), or the package id must change.
