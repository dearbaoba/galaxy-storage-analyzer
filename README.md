# Galaxy Storage Analyzer

Android storage analysis, app management, permission review, and file cleanup. The in-app interface is Chinese.

Current version **1.0.22** (versionCode 122). Install packages are on [Releases](https://github.com/dearbaoba/galaxy-storage-analyzer/releases).

## What it does

- Shows main storage, app usage, pictures, videos, audio, downloads, and documents. Ranges that cannot be read are marked incomplete. A zero is never shown as a finished scan.
- Lists apps, groups permissions, flags permissions that look unnecessary, and compares install sources. Store results keep only pages that were checked.
- Files can be moved to the trash. When a non-media file such as an APK in Downloads cannot be trashed, the app asks the system to confirm a permanent delete.
- Authorized folders are added or revoked only on the Me tab. The Files tab only lists files read from those folders.
- NAS sits in Files, after Suggestions, and is read-only. The first connection scans every share and shows category and folder sizes. Scan again any time.
- Shizuku is optional. When connected, one scan covers `Android/data` and `Android/obb`. It does not scan other apps' `/data/user/0` and does not require root.

## Source

The app project is in [`android/phone-storage-analyzer`](android/phone-storage-analyzer).

Package: `com.dearbaoba.phonestorageanalyzer`  
Minimum OS: Android 12 (minSdk 31)  
Compile SDK: 35

## Build locally

Requires JDK 17 and Android SDK 35. The project does not include a Gradle Wrapper. Use Gradle 8.11 or newer:

```bash
cd android/phone-storage-analyzer
gradle :app:assembleFullvisRelease
```

The APK is written to `app/build/outputs/apk/fullvis/release/`. Do not commit `local.properties` or `build/`.

## Permissions

Usage access, all-files access, media management, and install-unknown-apps are requested separately. If one is denied, only that feature is unavailable. Shizuku can be revoked in the Shizuku app at any time.
