# Signed Release Setup

SwiftGallery's GitHub Actions workflow automatically produces a **signed, installable, minified `SwiftGallery-release.apk` (~1.8 MB)** once you add your private signing key as repository secrets.

> **Important:** Never commit your `.jks` keystore file or passwords to Git, and keep a safe offline backup — losing your keystore means Android won't allow in-place updates for existing installs.

## 1. Generate your private release keystore (once)

Run this on your own machine:

```bash
keytool -genkeypair -v \
  -keystore swiftgallery-release.jks \
  -alias swiftgallery \
  -keyalg RSA \
  -keysize 4096 \
  -validity 10000
```

## 2. Base64-encode the keystore

- **macOS / Linux:**
  ```bash
  base64 -w 0 swiftgallery-release.jks
  ```
- **Windows (PowerShell):**
  ```powershell
  [Convert]::ToBase64String([IO.File]::ReadAllBytes("swiftgallery-release.jks"))
  ```

## 3. Add 4 GitHub Actions Secrets

Go to **Settings → Secrets and variables → Actions → New repository secret** in `mshfqdev/SwiftGallery` and add:

| Secret Name | Value |
|---|---|
| `RELEASE_KEYSTORE_BASE64` | Output from step 2 |
| `RELEASE_KEYSTORE_PASSWORD` | Keystore password you chose in step 1 |
| `RELEASE_KEY_ALIAS` | `swiftgallery` (or your chosen alias) |
| `RELEASE_KEY_PASSWORD` | Key password (usually same as keystore password) |

## 4. Publish an update cleanly

1. Bump `versionCode` (e.g. `1` → `2`) and `versionName` (e.g. `"1.0.0"` → `"1.0.1"`) in `app/build.gradle.kts`.
2. Commit, tag, and push:
   ```bash
   git commit -am "Release v1.0.1"
   git push origin main
   git tag v1.0.1
   git push origin v1.0.1
   ```
3. GitHub Actions runs tests, signs `SwiftGallery-release.apk`, and publishes the release automatically. Users install the new APK right over the old one without losing Favorites or Hidden Folders.
