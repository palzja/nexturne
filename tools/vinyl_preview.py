"""Off-device mirror of the vinyl geometry (app/src/main/kotlin/com/nocturne/music/ui/player/vinyl/RecordGeometry.kt).

The plan forbids guessed numbers: this file prints the same values the Kotlin computes and draws them, so a wrong
fraction shows up here before a build takes five minutes.

Usage: python tools/vinyl_preview.py            (prints the table, writes tools/vinyl_preview.png)
       python tools/vinyl_preview.py --check     (exits 1 when a value differs from the expected one)
"""
import math
import sys

from PIL import Image, ImageDraw

RECORD_WIDTH_FRACTION = 0.703
RECORD_HEIGHT_FRACTION = 0.446

EXPECTED = {
    "portrait": {"radius": 393 * RECORD_WIDTH_FRACTION},
    "landscape": {"radius": 640 * 0.56},
}


class Geometry:
    def __init__(self, w, h, inset=0, max_disc_bottom=None, landscape=False, whole_disc=False):
        self.size = (w, h)
        beside = (landscape and whole_disc) or (not landscape and whole_disc)
        if landscape:
            self.radius = min(h * 0.48, w * 0.405) if whole_disc else min(h * 0.56, w * 0.62)
        else:
            width_fraction = 0.405 if whole_disc else RECORD_WIDTH_FRACTION
            base = min(w * width_fraction, h * RECORD_HEIGHT_FRACTION)
            self.radius = min(base, max_disc_bottom / 2) if max_disc_bottom else base
        self.unit = self.radius / RECORD_WIDTH_FRACTION
        self.reach = max(self.radius * (1.24 if (landscape or whole_disc) else 1.39), 1.0)
        self.outer = self.radius * 0.952
        self.inner = self.radius * 0.565
        if beside:
            self.center = (self.radius + w * 0.025, h * 0.50 if landscape else self.radius)
            self.pivot = (
                min(self.center[0] + self.radius * 1.11, w - self.unit * 0.09),
                max(self.center[1] - self.radius * 0.62, self.unit * 0.13),
            )
        elif landscape:
            self.pivot = (
                w * 0.89,
                min(max(h * 0.14, inset + self.unit * 0.088), h * 0.35),
            )
            center_y = h * 0.50
            self.center = (max(w * 0.16, self.pivot[0] - self._max_horizontal(center_y)), center_y)
        else:
            self.pivot = (
                w * 0.895,
                min(max(w * 0.125, inset + self.unit * 0.088), self.radius * 1.6),
            )
            self.center = (max(w * 0.163, self.pivot[0] - self._max_horizontal(self.radius)), self.radius)
        self.distance = dist(self.center, self.pivot)
        self.toward_center = math.atan2(self.center[1] - self.pivot[1], self.center[0] - self.pivot[0])

    def _max_horizontal(self, center_y):
        vertical = center_y - self.pivot[1]
        max_distance = max(self.reach + self.inner - self.radius * 0.02, 0.0)
        return math.sqrt(max(max_distance * max_distance - vertical * vertical, 0.0))

    def angle(self, progress):
        groove = self.outer + (self.inner - self.outer) * clamp(progress, -0.10, 1.0)
        cosine = (self.reach ** 2 + self.distance ** 2 - groove ** 2) / max(2 * self.reach * self.distance, 1.0)
        return self.toward_center - math.acos(clamp(cosine, -1.0, 1.0))

    def tip(self, progress):
        return polar(self.pivot, self.reach, self.angle(progress))

    def fraction(self, angle):
        point = polar(self.pivot, self.reach, clamp(angle, self.angle(0.0), self.angle(1.0)))
        return clamp((self.outer - dist(point, self.center)) / max(self.outer - self.inner, 1.0), 0.0, 1.0)


def clamp(v, lo, hi):
    return max(lo, min(hi, v))


def dist(a, b):
    return math.hypot(a[0] - b[0], a[1] - b[1])


def polar(center, radius, radians):
    return (center[0] + math.cos(radians) * radius, center[1] + math.sin(radians) * radius)


def report(name, g):
    a0, a1 = math.degrees(g.angle(0.0)), math.degrees(g.angle(1.0))
    t0, t1 = g.tip(0.0), g.tip(1.0)
    values = {
        "radius": g.radius,
        "unit": g.unit,
        "reach": g.reach,
        "center": g.center,
        "pivot": g.pivot,
        "tip(0)": t0,
        "tip(1)": t1,
        "arm 0deg": a0,
        "arm 1deg": a1,
        "fraction(angle(0.37))": g.fraction(g.angle(0.37)),
    }
    print(f"== {name} {g.size[0]:.0f}x{g.size[1]:.0f}")
    for k, v in values.items():
        if isinstance(v, tuple):
            print(f"   {k:22} ({v[0]:.3f}, {v[1]:.3f})")
        else:
            print(f"   {k:22} {v:.4f}")
    return values


def draw(name, g, path):
    img = Image.new("RGB", (int(g.size[0]), int(g.size[1])), (20, 20, 23))
    d = ImageDraw.Draw(img)
    cx, cy = g.center
    d.ellipse([cx - g.radius, cy - g.radius, cx + g.radius, cy + g.radius], outline=(220, 220, 224), width=2)
    d.ellipse([cx - g.inner, cy - g.inner, cx + g.inner, cy + g.inner], outline=(120, 120, 130), width=1)
    d.line([g.pivot, g.tip(0.0)], fill=(160, 200, 255), width=3)
    d.line([g.pivot, g.tip(1.0)], fill=(255, 160, 160), width=3)
    d.ellipse([g.pivot[0] - 3, g.pivot[1] - 3, g.pivot[0] + 3, g.pivot[1] + 3], fill=(255, 255, 255))
    img.save(path)


def main():
    portrait = Geometry(393, 851)
    landscape = Geometry(714, 640, landscape=True)
    p = report("portrait", portrait)
    l = report("landscape", landscape)
    draw("portrait", portrait, "tools/vinyl_preview.png")
    print("wrote tools/vinyl_preview.png")

    bad = []
    for name, values, key in (("portrait", p, "portrait"), ("landscape", l, "landscape")):
        want = EXPECTED[key]["radius"]
        if abs(values["radius"] - want) > 0.01:
            bad.append(f"{name}: radius {values['radius']:.4f} != {want:.4f}")
    if bad:
        print("\n".join(bad))
        return 1
    print("geometry matches the reference fractions")
    return 0


if __name__ == "__main__":
    sys.exit(main())
