# SPECTRA support and troubleshooting

## Support contact
For SPECTRA help, contact **AlMaghribi Systems** at [almaghribisystems@gmail.com](mailto:almaghribisystems@gmail.com). This is the official support address for this app.

## Current protocol integrations
This development build contains protocol adapters for:
- Roku devices with Roku ECP / external control enabled.
- Amazon Fire TV devices with ADB debugging enabled and SPECTRA's RSA key approved on the TV.
- Samsung Tizen TVs that expose the local remote-control WebSocket service.
- LG webOS TVs that expose the second-screen service and accept SPECTRA's registration prompt.
- Google TV / Android TV devices that support Android TV Remote v2 secure pairing.
- Google Cast receivers for compatible online media URLs.

Model, firmware, region and network differences affect compatibility. Discovery does not guarantee that a device can be paired or controlled. Screen mirroring and IR remote control are not implemented. No physical TV compatibility has yet been certified.

## General connection checks
1. Connect the Android phone and TV/receiver to the same local network.
2. Disable guest-network/client-isolation settings for the devices.
3. Check that the router permits the discovery traffic used by the device.
4. Check that the TV is awake and its external-control service is enabled.
5. If automatic discovery fails, select the correct brand in Devices and enter the TV's numeric local IP address.

## Fire TV
- Enable ADB Debugging in the Fire TV developer options.
- Ensure network debugging is available on the local network.
- Approve SPECTRA's RSA authorization prompt on the TV.
- Some newer Fire TV firmware or models may not expose the legacy ADB-over-TCP service.

## Samsung and LG
- Accept the native authorization/registration prompt on the TV.
- Ensure the TV's remote-control service is enabled and the model supports the local protocol.
- If the TV rejects the connection, restart the TV and reconnect. Do not disable network security protections.

## Google TV / Android TV
- Keep the pairing screen visible on the television.
- Enter the six-character pairing code displayed by the TV.
- Some Android TV models do not expose the Remote v2 service or may require firmware updates.

## Google Cast
- Connect to the receiver using the Cast device control.
- Enter a publicly reachable compatible HTTP or HTTPS media URL.
- DRM-protected streaming services may require their official app and Cast integration. This feature does not mirror the phone display.

## Report a problem
Send the TV model, firmware/OS version, Android version, phone model, and a description of the issue to **almaghribisystems@gmail.com**. Do not send passwords, pairing codes, private keys or network credentials.

## Saved connections

Open a paired TV from Devices to reconnect. SPECTRA keeps its pairing on disk, distinguishes offline from connected, and retries while the app is open. Disconnect stops automatic reconnection without deleting the pairing. Forget removes the saved TV and local per-TV credentials. A TV that has changed IP address may need to be rediscovered and paired again. On Fire TV, revoke debugging authorization on the TV itself when you want to remove its trust in the app's shared ADB key.
