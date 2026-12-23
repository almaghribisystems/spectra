# SPECTRA
**Control beyond limits.**

SPECTRA is a native Android TV remote and media-casting application by AlMaghribi Systems.

## Android application
- Package: `com.almaghribisystems.spectra`
- Native Kotlin + Jetpack Compose interface with graphite and ivory themes.
- Local-network SSDP and mDNS discovery, plus manual IP connection for supported brands.
- Roku ECP navigation, playback, number-pad, search, channel and input commands; TV-only controls are shown when Roku reports TV capability.
- Amazon Fire TV ADB control on devices with network debugging enabled and explicitly authorized by the user.
- Samsung Tizen remote control through the local WebSocket remote-control service.
- LG webOS remote control through the local webOS second-screen service and on-TV registration approval.
- Google TV / Android TV Remote v2 pairing and remote-control protocol.
- Google Cast media URL playback to compatible Cast receivers.
- Saves appearance and the last Roku IP locally on the device.
- In-app privacy notice and terms links.

## Compatibility and limitations
SPECTRA supports protocol-based integrations, not every television ever made. Device discovery depends on the TV, firmware, router and local-network settings. A discovered device is not necessarily controllable. Some manufacturers restrict remote access to particular models, regions, firmware versions or settings.

Screen mirroring, IR blaster control, proprietary RF remotes, AirPlay control, and direct control of every streaming box or television brand are not implemented. Google Cast sends compatible media URLs to a Cast receiver; it does not mirror the phone display. DRM-protected services may require their official app integration.

No manufacturer is marked as physically certified until testing on real devices is completed. See [compatibility](docs/COMPATIBILITY.md).

## Build
Requires JDK 17 and Gradle 8.11.1:

```sh
gradle --no-daemon :app:assembleDebug
gradle --no-daemon :app:bundleDebug
gradle --no-daemon :app:testDebugUnitTest
```

GitHub Actions builds a debug APK and debug Android App Bundle and runs unit tests. These are development builds, not signed Play Store releases. A production release requires a protected signing key and release-signing configuration.

## Project documents
- [Privacy notice](docs/PRIVACY.md)
- [Terms of use](docs/TERMS.md)
- [Support and troubleshooting](docs/SUPPORT.md)
- [Compatibility matrix](docs/COMPATIBILITY.md)
