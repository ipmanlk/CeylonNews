<img src="https://raw.githubusercontent.com/ipmanlk/CeylonNews/master/res/icon/android/xxxhdpi.png" alt="Ceylon News" title="Ceylon News" align="right" height="60" />

Ceylon News
======================

Your daily aggregator for Sri Lankan news. Built with Kotlin and Jetpack Compose.

## Project Structure

```
ceylonnews/
├── app/             # Android app
├── core/            # Shared app logic and data
├── tools/sources/   # Source recipe authoring and release tools
└── sources/         # Publisher recipes and shared source configuration
```

## How to build

### Prerequisites
- Android Studio
- JDK 21
- Android SDK 37
- Gradle 9

### Building

All builds use the Makefile:

```bash
# Android App
make android-build        # Debug APK
make android-test         # Run unit tests
make android-lint         # Formatting, lint and source-rule checks
make android-release      # Release AAB
make android-release-apk  # Release APK

# Sources
make sources-build        # Build a recipe bundle preview
make sources-release      # Build a catalog release
```

## Technologies
- Kotlin
- Jetpack Compose
- Android SDK
- Room
- Gradle

## License

CeylonNews is licensed under the terms of the MIT
license and is available for free.

## Links

* [Google PlayStore](https://play.google.com/store/apps/details?id=xyz.navinda.ceylonnews&hl=en)
* [Issue tracker](https://github.com/ipmanlk/CeylonNews/issues)
* [Source code](https://github.com/ipmanlk/CeylonNews)
