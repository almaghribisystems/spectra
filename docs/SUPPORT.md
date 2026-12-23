# SPECTRA support and troubleshooting

## Current support
This development build supports Roku devices that expose Roku ECP and permit external control. Other platforms and media casting/mirroring are not implemented.

## Roku cannot be found
1. Connect the Android phone and Roku TV to the same Wi-Fi network.
2. Disable guest-network/client-isolation settings for the devices.
3. Check that the router permits multicast/SSDP traffic.
4. Check the Roku settings for mobile-app / external-control permissions.
5. If discovery fails, enter the Roku's local IP address in Devices and select Connect by IP.

## TV is found but commands fail
- Confirm the TV remains on and reachable on the same network.
- Check external-control permissions on the Roku.
- Restart the TV and app, then reconnect.
- Some commands are model- or firmware-dependent.

## Report a problem
Send the TV model, Roku OS version, Android version, phone model, and a description of the issue to almogulbisystems@gmail.com. Do not send passwords or private network credentials.
