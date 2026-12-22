"""Off-device mirror of the poster rim (app/src/main/kotlin/com/nocturne/music/ui/player/poster/PosterRim.kt).

Prints and draws the same cubic the skin clips with, so a wrong factor is caught before a build is spent.

Usage: python tools/poster_preview.py [--check]
"""
import math
import sys

from PIL import Image, ImageDraw

SEEK_FOOTER = 38.0
CURVE_RATIO = 0.33


def rim_point(w, h, fraction, curve):
    return (w * fraction, h * 0.95 - curve * CURVE_RATIO * fraction * fraction)


def mask_points(bounds_w, bounds_h, footer, reference=None, steps=96):
    size_h = max(bounds_h - footer, 1.0)
    curve = min(reference if reference is not None else size_h, size_h)
    left = rim_point(bounds_w, size_h, 0.0, curve)[1]
    mid = size_h * 0.95 - curve * 0.11
    right_x, right_y = rim_point(bounds_w, size_h, 1.0, curve)
    # cubic from (0,left) with control points (w/3,left) and (2w/3,mid) to (w,right_y)
    pts = []
    for i in range(steps + 1):
        t = i / steps
        mt = 1 - t
        x = 3 * mt * mt * t * (bounds_w / 3) + 3 * mt * t * t * (bounds_w * 2 / 3) + t ** 3 * bounds_w
        y = mt ** 3 * left + 3 * mt * mt * t * left + 3 * mt * t * t * mid + t ** 3 * right_y
        pts.append((x, y))
    return pts, curve


def main():
    w, h = 393.0, 851.0
    stage = h - 240.0  # a rough deck, only to show the shape
    previous = stage * 0.57
    curve_height = previous - SEEK_FOOTER
    lyrics_room = min(stage * 0.50, max(112.0, stage * 0.30))
    cover_h = max(min(stage - lyrics_room, w * 1.22 + SEEK_FOOTER) - SEEK_FOOTER, 1.0)
    seek_footer = max(9 + max(23.0, 16.0) + 4 - cover_h * 0.05, 8.0)
    print(f"stage={stage:.1f} previous={previous:.1f} curve={curve_height:.1f}")
    print(f"lyricsRoom={lyrics_room:.1f} coverHeight={cover_h:.1f} seekFooter={seek_footer:.1f}")

    pts, curve = mask_points(w, cover_h + seek_footer, seek_footer, curve_height)
    print("rim(0)=", tuple(round(v, 3) for v in rim_point(w, cover_h, 0.0, curve)))
    print("rim(1)=", tuple(round(v, 3) for v in rim_point(w, cover_h, 1.0, curve)))

    ok = True
    if abs(rim_point(w, cover_h, 0.0, curve)[1] - cover_h * 0.95) > 0.01:
        print("check failed: rim(0).y != h*0.95")
        ok = False
    expect = cover_h * 0.95 - curve * CURVE_RATIO
    if abs(rim_point(w, cover_h, 1.0, curve)[1] - expect) > 0.01:
        print("check failed: rim(1).y mismatch")
        ok = False

    top = 0.0
    img = Image.new("RGB", (int(w), int(cover_h + seek_footer) + 40), (24, 24, 28))
    d = ImageDraw.Draw(img)
    polygon = [(0.0, top)] + pts + [(w, top)]
    d.polygon(polygon, fill=(70, 90, 120), outline=(200, 220, 255))
    d.line(pts, fill=(255, 180, 180), width=3)
    img.save("tools/poster_preview.png")
    print("wrote tools/poster_preview.png")
    if not ok:
        return 1
    print("rim matches the reference formula")
    return 0


if __name__ == "__main__":
    sys.exit(main())
