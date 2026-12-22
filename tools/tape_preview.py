"""Preview of the ReChord-style tape deck composition, drawn from the reference's own formulas.

Portrait (from TapeDeck.kt ReelsGeometry, ReelLayout.PORTRAIT):
  bottom = min(h * 0.62, h)
  r = min(w * 0.40, bottom * 0.5), shrinking by 3 % until the two reels are at least 2.04 r apart
  supply = (0.80 w, r), take-up = (0.18 w, bottom - r), hub = 0.34 r

Landscape (ReelLayout.CROPPED):
  supply = (0.18 w, 0.30 bottom), take-up = (0.62 w, 0.72 bottom)
  r = min(distance(supply, take-up) / 2.04, w - take-up.x - 0.02 w)

Run: python tools/tape_preview.py <out.png> <w> <h> <portrait|landscape>
"""
import math
import sys
from PIL import Image, ImageDraw

HUB = 0.34
WINDOW_INNER = 0.43
WINDOW_OUTER = 0.95
FULL = 0.93


def geometry(w, h, portrait):
    if portrait:
        bottom = min(h * 0.62, h)
        r = min(w * 0.40, bottom * 0.5)
        while True:
            s = (w * 0.80, r)
            t = (w * 0.18, bottom - r)
            if math.dist(s, t) >= r * 2.04 or r <= w * 0.18:
                break
            r *= 0.97
        return r, s, t, bottom
    s = (w * 0.18, h * 0.30)
    t = (w * 0.62, h * 0.72)
    r = min(math.dist(s, t) / 2.04, w - t[0] - w * 0.02)
    return r, s, t, h


def disc(d, c, r, fill, outline=None, width=1):
    d.ellipse([c[0] - r, c[1] - r, c[0] + r, c[1] + r], fill=fill, outline=outline, width=width)


def reel(d, c, r, rotation, art):
    # flange
    disc(d, c, r, (58, 60, 64), (86, 89, 94), 3)
    # windows: six wedges between WINDOW_INNER and WINDOW_OUTER
    for i in range(6):
        a0 = rotation + i * 60 + 6
        a1 = a0 + 42
        pts = []
        for a in (a0, a1):
            rad = math.radians(a)
            pts.append((c[0] + math.cos(rad) * r * WINDOW_OUTER, c[1] + math.sin(rad) * r * WINDOW_OUTER))
        for a in (a1, a0):
            rad = math.radians(a)
            pts.append((c[0] + math.cos(rad) * r * WINDOW_INNER, c[1] + math.sin(rad) * r * WINDOW_INNER))
        d.polygon(pts, fill=(30, 31, 33))
    # tape pack
    disc(d, c, r * FULL, (24, 25, 27))
    disc(d, c, r * FULL, None, (40, 42, 45), 2)
    # hub (album art on the supply reel)
    hr = r * HUB
    if art is not None:
        art = art.resize((int(hr * 2), int(hr * 2)))
        mask = Image.new("L", art.size, 0)
        ImageDraw.Draw(mask).ellipse([0, 0, art.size[0], art.size[1]], fill=255)
        d._image.paste(art, (int(c[0] - hr), int(c[1] - hr)), mask)
    disc(d, c, hr, None, (120, 124, 130), 3)
    disc(d, c, r * 0.075, (12, 12, 14))


def main():
    out, w, h = sys.argv[1], int(sys.argv[2]), int(sys.argv[3])
    portrait = sys.argv[4] == "portrait"
    img = Image.new("RGB", (w, h), (26, 38, 33))
    d = ImageDraw.Draw(img)
    d._image = img
    r, s, t, bottom = geometry(w, h, portrait)
    art = Image.new("RGB", (256, 256), (90, 190, 190))
    ad = ImageDraw.Draw(art)
    for i in range(0, 256, 32):
        ad.rectangle([i, 0, i + 16, 256], fill=(40, 120, 120))
    for c in (t, s):
        pass
    reel(d, t, r, 12, None)
    reel(d, s, r, 200, art)
    # tape path: a lane between the packs, roughly along the line joining the reels
    ang = math.atan2(t[1] - s[1], t[0] - s[0])
    n = (-math.sin(ang), math.cos(ang))
    off = r * 0.78
    p1 = (s[0] + n[0] * off, s[1] + n[1] * off)
    p2 = (t[0] + n[0] * off, t[1] + n[1] * off)
    d.line([p1, p2], fill=(14, 15, 17), width=max(2, int(r * 0.06)))
    img.save(out)
    print(f"{out}  r={r:.0f}  supply=({s[0]:.0f},{s[1]:.0f})  takeUp=({t[0]:.0f},{t[1]:.0f})  bottom={bottom:.0f}")


main()
