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
- Google Cast receivers are discoverable; Android system display-sharing controls handle actual phone-to-TV mirroring when supported.
- Saves authorized TV pairings and the last active TV locally; reconnects automatically while the app is open and on relaunch. Disconnect stops automatic reconnection; Forget removes the saved TV and its per-TV credentials. The Fire TV ADB identity is shared by the app; revoke authorization on the TV if needed.
- In-app privacy notice and terms links.

## Compatibility and limitations
SPECTRA supports protocol-based integrations, not every television ever made. Device discovery depends on the TV, firmware, router and local-network settings. A discovered device is not necessarily controllable. Some manufacturers restrict remote access to particular models, regions, firmware versions or settings.

Universal in-app screen mirroring, IR blaster control, proprietary RF remotes, AirPlay control, and direct control of every streaming box or television brand are not implemented. Screen sharing opens Android’s own Cast or Smart View controls and depends on phone/TV support; it does not expose the TV’s live picture. DRM-protected services may require their official app integration.

No manufacturer is marked as physically certified until testing on real devices is completed. See [compatibility](docs/COMPATIBILITY.md).

## Build
Requires JDK 17 and Gradle 8.11.1:

```sh
gradle --no-daemon :app:assembleDebug
gradle --no-daemon :app:bundleDebug
gradle --no-daemon :app:testDebugUnitTest
```

GitHub Actions builds a debug APK and debug Android App Bundle and runs unit tests. These are development builds, not signed Play Store releases. A production release requires a protected signing key and release-signing configuration.

For repeatable development upgrades, configure a protected GitHub Actions repository secret named `SPECTRA_DEBUG_KEYSTORE_B64` containing the Base64 encoding of the original debug keystore (alias `androiddebugkey`, standard debug password). Never commit or upload a private signing key in a public repository. The workflow uses that secret only on non-PR builds and never puts its contents into a cache or logs. Otherwise it uses a best-effort development-only cache, warns if it has to generate a new test signer, and explicitly saves a new cache on a main push. The cache is not a production signing solution and can expire. Android rejects updates signed with different certificates; if the earlier key is unavailable, a clean install is necessary and locally saved pairings will be removed.

## Project documents
- [Privacy notice](docs/PRIVACY.md)
- [Terms of use](docs/TERMS.md)
- [Support and troubleshooting](docs/SUPPORT.md)
- [Compatibility matrix](docs/COMPATIBILITY.md)
