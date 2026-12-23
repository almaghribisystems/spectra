# SPECTRA
**Control beyond limits.**

Premium local-network Android TV remote by AlMaghribi Systems.

- Native Kotlin + Jetpack Compose Android application
- Package: `com.almaghribisystems.spectra`
- Current implementation: Roku SSDP discovery, manual IP connection, device verification, and Roku ECP remote commands
- Other manufacturers and media casting/mirroring are not enabled in this build; see [compatibility matrix](docs/COMPATIBILITY.md)

## Build
Requires JDK 17 and Gradle 8.11.1. From the repository root:

```sh
gradle :app:assembleDebug
gradle :app:testDebugUnitTest
```

GitHub Actions builds a debug APK and runs unit tests on pushes and pull requests.

## Important
This is an active development build, not a claim of universal TV compatibility or completed physical-device QA. Local network discovery/control require the TV to permit external control. Screen mirroring and media casting are not implemented.
