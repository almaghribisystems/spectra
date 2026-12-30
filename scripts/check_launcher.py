"""Validate the approved brand art and all Android launcher resource variants."""
from pathlib import Path
import base64
import hashlib
import struct
import xml.etree.ElementTree as ET

main = Path(__file__).resolve().parents[1] / "app/src/main"
root = main / "res"
a = "{http://schemas.android.com/apk/res/android}"
expected = [('spectra_brand_icon', '7dab2b5be6dfc3c9c10d054f92619e02df75082ac860a0b241e23ee661b5314e', (512, 512)), ('spectra_adaptive_icon', '37c7bfd76261c1155bc02190949e33cfc61eff22ff7f70b3a711539b895f607f', (432, 432))]
for name, digest, size in expected:
    data = base64.b64decode((main / "brandassets" / (name + ".webp.base64")).read_bytes())
    assert hashlib.sha256(data).hexdigest() == digest
    assert data[:4] == b"RIFF" and data[8:12] == b"WEBP" and data[12:16] == b"VP8 "
    assert data[23:26] == b"\x9d\x01\x2a"
    w, h = struct.unpack_from("<HH", data, 26)
    assert (w & 0x3fff, h & 0x3fff) == size
assert ET.parse(root / "drawable/spectra_icon_foreground.xml").getroot().get(a + "src") == "@drawable/spectra_adaptive_icon"
mono = ET.parse(root / "drawable/spectra_icon_monochrome.xml").getroot()
assert mono.get(a + "viewportWidth") == mono.get(a + "viewportHeight") == "108"
assert mono.find("group").get(a + "rotation") == "28"
for name in ("ic_launcher", "ic_launcher_round"):
    for qualifier in ("mipmap-anydpi-v26", "mipmap-anydpi-v33"):
        icon = ET.parse(root / qualifier / (name + ".xml")).getroot()
        assert icon.tag == "adaptive-icon"
        assert icon.find("foreground").get(a + "drawable") == "@drawable/spectra_icon_foreground"
        assert icon.find("background").get(a + "drawable") == "@drawable/spectra_icon_background"
        assert (icon.find("monochrome") is not None) == qualifier.endswith("v33")
        if qualifier.endswith("v33"):
            assert icon.find("monochrome").get(a + "drawable") == "@drawable/spectra_icon_monochrome"
    assert ET.parse(root / "mipmap-anydpi" / (name + ".xml")).getroot().get(a + "src") == "@drawable/spectra_brand_icon"
print("Approved artwork bytes, dimensions and all six launcher resources verified.")
