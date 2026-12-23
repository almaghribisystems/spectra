# SPECTRA
**Control beyond limits.**

SPECTRA is a native Android TV remote project by AlMaghribi Systems.

## Android application
- Package: `com.almaghribisystems.spectra`
- Native Kotlin + Jetpack Compose.
- Premium graphite/black and ivory themes.
- Roku SSDP discovery on the local Wi-Fi network.
- Manual Roku IP connection and device-info verification.
- Roku ECP navigation, playback, number-pad, search, channel and input commands; TV-only controls are shown only when Roku reports TV capability.
- Saves appearance and the last Roku IP locally on the device.
- In-app privacy notice and terms.

## Current limitations
This is an early development build, not a finished universal remote. Samsung Tizen, LG webOS, Google TV/Android TV, Chromecast, Fire TV, media casting, screen mirroring, and TV-to-phone live preview are not implemented. No physical TV compatibility has yet been certified. See [compatibility](docs/COMPATIBILITY.md).

## Build
Requires JDK 17 and Gradle 8.11.1:

```sh
gradle --no-daemon :app:assembleDebug
gradle --no-daemon :app:bundleDebug
gradle --no-daemon :app:testDebugUnitTest
```

GitHub Actions is configured to produce a debug APK, a debug Android App Bundle, and unit-test results as downloadable workflow artifacts. These are development builds, not signed Play Store releases.

## Project documents
- [Privacy notice](docs/PRIVACY.md)
- [Terms of use](docs/TERMS.md)
- [Support and troubleshooting](docs/SUPPORT.md)
- [Compatibility matrix](docs/COMPATIBILITY.md)
