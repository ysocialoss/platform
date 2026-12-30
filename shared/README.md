# ysocial shared

> *The shared Kotlin Multiplatform core of ysocial for Android, iOS, macOS and the web.*

This library holds the code every ysocial client needs, so it is written once: API calls, API contracts (request and response models) and authentication. It contains no UI. The Android app, the Apple app and the web client build it from source.

Full documentation lives at [docs.ysocial.cc](https://docs.ysocial.cc).


## Highlights

- One API client and one set of models for Android, iOS, macOS and JavaScript
- TypeScript definitions are generated for the web build
- The `YS-xxxx` trace code table shared by all clients (`TraceCodes.kt`)
- Published to GitHub Packages (npm and Maven) and as a Swift Package from a single release workflow


## Overview

| Path | Contents |
| --- | --- |
| [`sharedLogic/src/commonMain`](./sharedLogic/src/commonMain/kotlin) | Shared code for all platforms |
| `sharedLogic/src/androidMain` | Android implementations |
| `sharedLogic/src/appleMain` | iOS and macOS implementations, and `YsocialClient` for Swift |
| `sharedLogic/src/iosMain`, `macosMain` | What differs between iOS and macOS |
| `sharedLogic/src/jsMain` | Web implementations |
| `sharedLogic/src/commonTest` | Tests for shared code |

### Error codes

API error strings are mapped to trace codes in `sharedLogic/src/commonMain/kotlin/cc/ysocial/shared/network/TraceCodes.kt`. When the API gets a new error string, add it there in the matching range. The full table is in the [error code reference](https://docs.ysocial.cc/reference/error-codes).


## Usage

### Web

The JS build is also published to GitHub Packages as `@ysocialoss/shared`:

```sh
pnpm add @ysocialoss/shared
```

The web client in this monorepo does not use the published package. It links `sharedLogic/build/dist/js/productionLibrary` and builds it with `./gradlew :sharedLogic:jsBrowserProductionLibraryDistribution` (see the [web README](../web/README.md)).

### Android

```kotlin
implementation("cc.ysocial.shared:sharedlogic-android:<version>")
```

The Android app in this project family uses `includeBuild("../shared")` instead, so it always builds against your local checkout.

### iOS and macOS

```swift
import SharedLogic

let client = YsocialClient(baseUrl: "https://ysocial.cc", tokenStore: nil)
let page = try await client.changelog.page(before: nil)
```

The [Apple app](../apple) builds the framework from your local checkout: its "Compile Kotlin Framework" build phase runs `embedAndSignAppleFrameworkForXcode`. Other projects can add `https://github.com/ysocialoss/shared` as a Swift Package. Only Apple Silicon Macs are supported.

[SKIE](https://skie.touchlab.co) generates the Swift API: suspend functions are `async`, flows are `AsyncSequence`s. Each SKIE release supports specific Kotlin versions, so raise them together.

Rules for code that Swift calls:

- **Mark every public `suspend` function with `@Throws(Exception::class)`**, and other functions that throw. Without it, an exception terminates the app instead of reaching Swift's `catch`.
- A flow must not fail. Give it a variant in `appleMain` that ends normally (see `SwiftStreams.kt`) and hide the original with `@HiddenFromObjC`.
- Add new API classes to `YsocialClient`.


## Installation

Build each artifact with Gradle:

| Target | Command |
| --- | --- |
| Android | `./gradlew :sharedLogic:assemble` |
| iOS framework (`SharedLogic`) | `./gradlew :sharedLogic:linkReleaseFrameworkIosArm64` |
| macOS framework (`SharedLogic`) | `./gradlew :sharedLogic:linkReleaseFrameworkMacosArm64` |
| JS library with TypeScript definitions | `./gradlew :sharedLogic:jsBrowserProductionLibraryDistribution` |

Run the tests:

| Platform | Command |
| --- | --- |
| Common and Android | `./gradlew :sharedLogic:testAndroidHostTest` |
| Web | `./gradlew :sharedLogic:jsTest` |
| iOS | `./gradlew :sharedLogic:iosSimulatorArm64Test` |
| macOS | `./gradlew :sharedLogic:macosArm64Test` |


## Releasing

Releases are started by hand and only run from `main`: GitHub, **Actions**, **Release**, **Run workflow**, then pick `patch`, `minor` or `major`. One release publishes all three platforms:

| Platform | Where | Name |
| --- | --- | --- |
| Web | GitHub Packages (npm) | `@ysocialoss/shared` |
| Android | GitHub Packages (Maven) | `cc.ysocial.shared:sharedlogic-android` |
| iOS | GitHub Release asset and Swift Package | `https://github.com/ysocialoss/shared` |


## Contributing

Open an issue or a pull request. Pull requests run the tests in CI. Keep UI out of this library; it belongs in the clients.


## Further reading

- [Architecture](https://docs.ysocial.cc/introduction/architecture)
- [API reference](https://docs.ysocial.cc/reference/api)
- [Error codes](https://docs.ysocial.cc/reference/error-codes)
