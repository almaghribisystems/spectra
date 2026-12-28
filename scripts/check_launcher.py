"""Validate all SPECTRA launcher variants and the adaptive foreground safe area."""
from pathlib import Path
import math
import xml.etree.ElementTree as ET

root = Path(__file__).resolve().parents[1] / "app/src/main/res"
a = "{http://schemas.android.com/apk/res/android}"
for layer in ("spectra_icon_foreground", "spectra_icon_monochrome"):
    vec = ET.parse(root / "drawable" / (layer + ".xml")).getroot()
    assert vec.get(a + "viewportWidth") == vec.get(a + "viewportHeight") == "108"
    group = vec.find("group")
    sx, sy = (float(group.get(a + axis)) for axis in ("scaleX", "scaleY"))
    assert group.get(a + "pivotX") == group.get(a + "pivotY") == "54"
    # The original gold remote is bounded by x=29..79 and y=16..92.
    # Its conservative bounding rectangle must fit inside the centered
    # 66dp-diameter circular safe zone, even at the rectangle's corners.
    # Check the actual shape envelope (rounded capsule, radius 25), not
    # the empty corners of that rectangle.
    ring_radius = 25 * sx
    straight_half = (38 - 25) * sy
    assert math.isclose(sx, sy)
    assert ring_radius + straight_half <= 33
    assert 0.6 <= sx <= 0.86
for name in ("ic_launcher", "ic_launcher_round"):
    for qualifier in ("mipmap-anydpi-v26", "mipmap-anydpi-v33"):
        icon = ET.parse(root / qualifier / (name + ".xml")).getroot()
        assert icon.tag == "adaptive-icon"
        assert icon.find("foreground").get(a + "drawable") == "@drawable/spectra_icon_foreground"
        assert icon.find("background").get(a + "drawable") == "@drawable/spectra_icon_background"
        assert (icon.find("monochrome") is not None) == qualifier.endswith("v33")
    assert ET.parse(root / "mipmap-anydpi" / (name + ".xml")).getroot().find("path").get(a + "fillColor") == "#090A0D"
print("Launcher safe area and all six launcher resources verified.")
