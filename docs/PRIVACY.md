# SPECTRA privacy notice

**Development-build notice — 28 December 2026**

SPECTRA is designed as a local-network remote and media-casting application. No SPECTRA account is required.

## Data handled by this build
- The app stores the light/dark appearance preference, confirmed TV names, local IP addresses, platforms, models, and last active TV in Android app preferences on the device.
- Fire TV ADB authentication key material is stored in the app's private files directory so the user does not need to approve a new key on every connection.
- Samsung and LG authorization tokens and TV public-key fingerprints are stored in app-private preferences.
- Google TV secure-pairing identity and per-device pairing material are stored locally by the remote protocol implementation.
- Roku discovery sends an SSDP multicast query on the current Wi-Fi network. mDNS discovery is used for compatible advertised TV services.
- TV discovery, pairing, verification and remote commands are sent directly between the phone and devices on the local network.
- Android’s system casting and screen-sharing picker manages compatible display sessions outside SPECTRA.
- This build does not include an SPECTRA cloud account, analytics SDK, advertising SDK, or remote telemetry service.

## Permissions
- Internet/network permission is used for local-network communication with TVs and Cast receivers.
- Wi-Fi state and multicast permissions support local device discovery.
- Nearby Wi-Fi devices permission supports discovery on Android versions that require it.
- The app does not request camera, contacts, photos, or location access in this build.

## Retention and deletion
Disconnect stops reconnecting while retaining the pairing. Forget removes the selected saved TV and its app-private Samsung, LG or Google TV pairing records. The shared Fire TV ADB identity remains in the app until app data is cleared or the app is uninstalled; revoke authorization on the TV itself to remove its trust in the key. Clearing app data will require supported devices to be paired again.

## Third-party devices and services
TV manufacturers control their devices, firmware, network protocols and external-control settings. When using a TV, SPECTRA communicates directly with that TV. When using system casting, Android and the selected receiver manage the connection; their own privacy policies and settings apply.

## Contact
AlMaghribi Systems support: [almaghribisystems@gmail.com](mailto:almaghribisystems@gmail.com)

This notice describes the current development build. It must be reviewed if new SDKs, services, permissions or data flows are added.
