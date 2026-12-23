# SPECTRA privacy notice

**Development-build notice — 23 December 2026**

SPECTRA is designed as a local-network remote and media-casting application. No SPECTRA account is required.

## Data handled by this build
- The app stores the light/dark appearance preference and last manually selected Roku IP address in Android app preferences on the device.
- Fire TV ADB authentication key material is stored in the app's private files directory so the user does not need to approve a new key on every connection.
- Google TV secure-pairing identity and per-device pairing material are stored locally by the remote protocol implementation.
- Roku discovery sends an SSDP multicast query on the current Wi-Fi network. mDNS discovery is used for compatible advertised TV services.
- TV discovery, pairing, verification and remote commands are sent directly between the phone and devices on the local network.
- Google Cast receives the media URL entered by the user. The Cast receiver then retrieves that media from its source.
- This build does not include an SPECTRA cloud account, analytics SDK, advertising SDK, or remote telemetry service.

## Permissions
- Internet/network permission is used for local-network communication with TVs and Cast receivers.
- Wi-Fi state and multicast permissions support local device discovery.
- Nearby Wi-Fi devices permission supports discovery on Android versions that require it.
- The app does not request camera, contacts, photos, or location access in this build.

## Retention and deletion
Local preferences, ADB identity files and Google TV pairing material remain in the app's private storage until app data is cleared or the app is uninstalled. Clearing app data will require supported devices to be paired again.

## Third-party devices and services
TV manufacturers control their devices, firmware, network protocols and external-control settings. When using a TV, SPECTRA communicates directly with that TV. When casting, the media URL is sent to the selected Google Cast receiver. The receiver, media host and their own services' privacy policies and settings apply.

## Contact
AlMaghribi Systems support: [almaghribisystems@gmail.com](mailto:almaghribisystems@gmail.com)

This notice describes the current development build. It must be reviewed if new SDKs, services, permissions or data flows are added.
