# Compatibility matrix

SPECTRA uses documented or community-established local-network protocols where manufacturers expose them. Discovery is not proof of remote-control compatibility, and availability varies by model, region, firmware, router and TV settings.

| Platform | Discovery | Control path | Current status |
|---|---|---|---|
| Roku OS devices with ECP enabled | SSDP M-SEARCH | Roku ECP HTTP keypress | Adapter implemented; physical-device QA pending |
| Amazon Fire TV | SSDP/mDNS where advertised; manual IP | ADB over TCP port 5555 | Adapter implemented; requires ADB debugging and on-TV RSA authorization; physical-device QA pending |
| Samsung Tizen TVs | SSDP/mDNS where advertised; manual IP | Samsung local remote-control WebSocket | Adapter implemented; TV authorization and model/firmware support vary; physical-device QA pending |
| LG webOS TVs | mDNS where advertised; manual IP | webOS second-screen WebSocket + pointer input socket | Adapter implemented; on-TV registration approval required; physical-device QA pending |
| Google TV / Android TV | SSDP/mDNS where advertised; manual IP | Android TV Remote v2 secure pairing and remote protocol | Adapter implemented; pairing and firmware support vary; physical-device QA pending |
| Chromecast / Google Cast receivers | Google Cast discovery via Media Router | Google Cast media client | Discovery and Android system casting controls; protocol-specific support varies |
| AirPlay receivers | mDNS advertisement may be visible | No AirPlay control adapter | Discovery only; not supported for remote control |
| Screen mirroring | Android system picker | OS-managed Cast / Smart View | Phone-to-TV only where supported; no universal TV-to-phone capture |
| Infrared (IR) devices | — | Requires phone IR hardware or external accessory | Not implemented |
| Other proprietary TV/streaming protocols | Varies | Manufacturer-specific | Not implemented unless listed above |

## Network requirements
The phone and TV/receiver generally need to be reachable on the same local network. Guest networks, client isolation, VPNs, multicast filtering, firewall rules, TV standby settings and disabled remote-control services can prevent discovery or control.

## Security and pairing
- Device connections are restricted to numeric private/local-network IP addresses.
- Fire TV ADB access requires the user to enable debugging and approve SPECTRA's key on the television.
- Google TV uses its secure pairing flow.
- Samsung and LG may display native authorization prompts; approval is controlled by the TV owner.
- Do not enable network debugging or remote-control services on untrusted networks.

## QA status
GitHub Actions builds the Android debug APK and AAB and runs the unit-test suite. See the workflow for the result associated with the exact revision installed. This confirms compilation and automated tests only. It does not certify compatibility with physical televisions. Each manufacturer/model/firmware combination still needs hands-on testing.
