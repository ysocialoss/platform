# ysocial for Android

> *The native Android client for ysocial, written in Kotlin with Jetpack Compose.*

This is the Android app (`cc.ysocial.android`). It is built on the shared Kotlin Multiplatform core ([`shared`](https://git.ysocial.cc/shared)), which provides the API contracts, API calls and authentication, so the app itself holds only UI and platform code.

Full documentation lives at [docs.ysocial.cc](https://docs.ysocial.cc).


## Highlights

- Jetpack Compose UI for the home feed, posts, profiles, direct messages and settings
- Realtime updates over the same API the web client uses
- Builds `shared` from source next to this project, so changes to both are tested together
- Debug builds talk to the API on your computer; release builds talk to `https://ysocial.cc`
- Minimum Android 7.0 (API 24)


## Overview

| Folder | Contents |
| --- | --- |
| `app/src/main/java/cc/ysocial/android/auth` | Sign-in and onboarding |
| `app/src/main/java/cc/ysocial/android/home` | Home feed |
| `app/src/main/java/cc/ysocial/android/post` | Post cards, post screen and post actions |
| `app/src/main/java/cc/ysocial/android/profile` | Profiles |
| `app/src/main/java/cc/ysocial/android/dm` | Direct messages |
| `app/src/main/java/cc/ysocial/android/realtime` | Live updates |
| `app/src/main/java/cc/ysocial/android/settings` | Settings |
| `app/src/main/java/cc/ysocial/android/navigation`, `ui` | Navigation and shared UI |
| `icons` | Branding source files |

Errors from the API are shown with a trace code such as `YS-2004`. See the [error code reference](https://docs.ysocial.cc/reference/error-codes).


## Usage

Build and install a debug build on a connected device:

```sh
./gradlew :app:installDebug
```

Debug and release builds use the production API at `https://ysocial.cc`. To use the API running on your computer instead, add it to `local.properties`:

```properties
ysocial.apiUrl=http://localhost:3100
```

Then forward the ports from a USB or wireless adb device:

```sh
adb reverse tcp:3100 tcp:3100
adb reverse tcp:3000 tcp:3100   # APP_ORIGIN, used by the sign-in redirect
```


## Installation

Requirements:

- Android Studio or the Android SDK, with `ANDROID_HOME` set
- A JDK for Gradle (the one bundled with Android Studio works)

The app builds `../shared` from source, so work from a checkout of the whole monorepo:

```sh
git clone https://github.com/ysocialoss/platform
cd platform/android
./gradlew :app:assembleProdDebug
```

### Flavors

| Flavor | App id | Icon | API |
| --- | --- | --- | --- |
| `prod` | `cc.ysocial.android` | green hat | `https://ysocial.cc` |
| `staging` | `cc.ysocial.android.staging` | blue hat | `https://ysocial.cns-preview.de` |

Both can be installed side by side. Debug, dev and staging builds take another API from `-Pysocial.apiUrl=` or `ysocial.apiUrl=` in `local.properties`; prod release builds always use `https://ysocial.cc`. The staging icon lives in `app/src/staging/res` under the same names as the production icon in `app/src/main/res`.

### Release builds

```sh
./gradlew :app:assembleProdRelease
```

Release builds are signed from `keystore.properties` in this folder (gitignored), with `storeFile` and `keyAlias`, plus `storePassword` and `keyPassword` when the keystore has passwords. Without that file the release build is unsigned.

### Releases and updates

The version lives in `version.properties` as `versionName=major.minor.patch`. The `versionCode` follows from it (`major * 10000 + minor * 100 + patch`), so 0.2.0 is 200.

To release, bump `versionName` and add the notes as `changelog/<version>.md` in the same pull request. Once it is merged, the [`android-release`](../.github/workflows/android-release.yml) workflow builds the prod release, checks that it is signed with the release key and publishes it as the GitHub release `android-v<version>`. It also replaces `latest.json` on the `android-latest` release, which installed prod release builds read on every launch and resume. A newer `versionCode` there is downloaded in the background on an unmetered connection, and a dialog offers to install it once it's there. On a metered connection the dialog asks before downloading. The dialog shows the release's changelog file. It can be put off for a day, unless `latest.json` has a `minVersionCode` above the installed build. If the check fails (offline, GitHub down), the app opens normally. Debug, dev and staging builds never check; `ysocial.updateManifestUrl=` in `local.properties` points release builds at another manifest.

The signing key comes from the `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEY_ALIAS` and `ANDROID_KEYSTORE_PASSWORD` secrets of the `android-release` environment, which only `main` can use. The workflow refuses to publish an APK whose signing certificate does not match `SIGNER_SHA256`, so rotating the key means changing that value too. Staging builds are signed with a separate key from the `staging-signing` environment.

The "What's new" popup reads the changelog from the API for the running build, so publish the same notes in the admin changelog for the new `versionCode`.

## Contributing

Open an issue or a pull request. Changes to API calls or models usually belong in `shared`, not here.


## Further reading

- [Repository layout](https://docs.ysocial.cc/introduction/repository-layout)
- [Authentication](https://docs.ysocial.cc/guides/authentication)
- [Realtime](https://docs.ysocial.cc/guides/realtime)
