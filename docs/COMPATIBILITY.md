# Compatibility matrix

This matrix is intentionally conservative. Discovery does not imply command compatibility.

| Platform | Discovery | Control | Status |
|---|---|---|---|
| Roku OS devices with ECP enabled | SSDP M-SEARCH | Roku ECP keypress | Implemented in source; requires device testing |
| Samsung Tizen | Not implemented | Not implemented | Not supported in this build |
| LG webOS | Not implemented | Not implemented | Not supported in this build |
| Google TV / Android TV | Not implemented | Not implemented | Not supported in this build |
| Chromecast / Google Cast | Not implemented | Not implemented | Not supported in this build |
| Amazon Fire TV | Not implemented | Not implemented | Not supported in this build |
| Screen mirroring | Not implemented | Not implemented | Not supported in this build |

## Roku notes
The TV and phone must be on the same local network. The Roku must permit external control. Guest networks, client isolation, VPNs, router multicast filtering, and device privacy settings can prevent discovery or control. Manual IP connection is provided as a fallback.

No manufacturer is marked as tested until physical-device QA is completed.
