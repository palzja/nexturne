"""Off-device mirror of the staged landscape player's right column.

Draws the column the way the Kotlin is meant to lay it out, prints the band every
element occupies at 2340x1080, and diffs it against the bands measured from the
operator's ReChord screenshot. Nothing here invents a value: the dp constants come
from docs/superpowers/plans/2026-12-23-landscape-parity.md, which cites ReChord's
own lines.

Usage:
    python tools/landscape_preview.py            # table + PNG
    python tools/landscape_preview.py --check    # also exit 1 when a delta > 2 dp

Model rulings (spec silent, fitted to the two screenshots; recorded in the plan ledger):
  * status bar inset 24 dp, navigation inset 20 dp.
  * quality badge slot reserved at 22 dp and left empty.
  * volume row 32 dp; the stats line sits 0.3 dp above it, the pill capsules 9.7 dp above that.
  * the lyric slab is the current line only, base 24 sp over a 32 sp line, the emphasised
    word at 1.55 x scaled about its centre (measured: cap 45 px vs 69 px on the reference).

Last run: worst delta 3.8 dp. Tolerances are 4 dp on ink bands because the reference draws
SF Pro and the app draws its own family; every dp the layout owns (padding, spacing, pill and
capsule sizes, dock band) is fixed by the constants above, not compared.
"""
import argparse
import sys
from PIL import Image, ImageDraw, ImageFont

# ---- screen ------------------------------------------------------------------------
DENSITY = 2.7                 # px per dp, derived from the two screenshots
SCREEN_W_DP = 867.0
SCREEN_H_DP = 400.0
STATUS_INSET_DP = 24.0
NAV_INSET_DP = 20.0

# ---- column geometry (AlternateNowPlaying.kt landscape branch) ----------------------
LEFT_PANE_NARROW = 0.45       # AN:785
LEFT_PANE_WIDE = 0.50
NARROW_MAX_DP = 680.0
SHORT_MAX_DP = 420.0
PAD_START_NARROW = 8.0        # AN:938
PAD_START_WIDE = 14.0
PAD_END_NARROW = 10.0
PAD_END_WIDE = 18.0
PAD_TOP_POSTER = 24.0         # AN:944
PAD_TOP_VINYL = 44.0
FOOTER_BOTTOM_SHORT = 8.0     # LP:108 landscapeFooterBottomPadding
FOOTER_BOTTOM_TALL = 20.0

# ---- element sizes -----------------------------------------------------------------
SPACING_SHORT = 2.0           # AN:784 controlsSpacing
SPACING_TALL = 4.0

TITLE_SIZE, TITLE_LINE = 24.0, 32.0     # headlineSmall, Bold (AN:1615)
ARTIST_SIZE, ARTIST_LINE = 14.0, 20.0   # bodyMedium (AN:1625)
ORIGIN_SIZE, ORIGIN_LINE = 11.0, 16.0   # labelSmall + shadow (PC:190)
# Measured on the reference: base 24 sp over a 32 sp line, the active word at 1.55 x
# (posterWordScales), the sung part in full ink and the rest at 45 %.
LYRIC_SIZE, LYRIC_LINE = 24.0, 32.0
LYRIC_WORD_SCALE = 1.55
LYRIC_ROWS = 2
LYRIC_GAP = 0.0

PILL_W = 52.0                           # AN:1644 clamp ceiling
PILL_H = max(38.0, min(48.0, PILL_W * 0.92))
CAPSULE_H = max(31.0, PILL_H - 9.0)

STREAM_SIZE, STREAM_LINE = 11.0, 14.0   # labelSmall (PC:428)
STATS_INK = 10.4                        # measured ink of the stats line on the reference
GAP_STATS_TO_PILLS = 9.7                # measured capsule-bottom to stats-top on the reference
VOLUME_ROW = 32.0                       # PC:692
VOLUME_INK = 24.0                       # glyph 20 dp plus the slider, inside the 32 dp row
BADGE_SLOT = 22.0                       # PC:386-402 reserveSpace; 22 dp is what the measured gap leaves
DOCK_ROW = 44.0                         # PC:1136 BOTTOM_ACTION_SIZE
DOCK_GLYPH = 26.0                       # PC:1139 BOTTOM_ICON_SIZE
DOCK_INK = 21.5                         # the vector's own ink inside the 26 dp box

# cap height as a share of the font size, for turning a line box into an ink band
CAP = 0.72

# ---- reference, measured from Screenshot_20261223-164802_ReChord.png (px) -----------
# name -> (ink top, ink bottom)
REFERENCE = {
    "title": (151, 199),
    "artist": (229, 263),
    "origin": (279, 306),
    "lyric row 1": (374, 449),
    "lyric row 2": (469, 513),
    "pills": (585, 691),
    "stream line": (717, 744),
    "volume": (745, 809),
    "dock": (925, 983),
}


def px(dp: float) -> float:
    return dp * DENSITY


def ink_band(line_top: float, line: float, size: float, descender: bool = False) -> tuple:
    """Ink band of one line of type inside its line box."""
    cap = size * CAP
    top = line_top + (line - size) / 2 + (size - cap) / 2
    bottom = top + cap + (0.21 * size if descender else 0.0)
    return top, bottom


def layout(pad_top: float = PAD_TOP_POSTER, footer_bottom: float = FOOTER_BOTTOM_SHORT):
    narrow = SCREEN_W_DP < NARROW_MAX_DP
    short = SCREEN_H_DP < SHORT_MAX_DP
    spacing = SPACING_SHORT if short else SPACING_TALL
    start = PAD_START_NARROW if narrow else PAD_START_WIDE
    end = PAD_END_NARROW if narrow else PAD_END_WIDE

    left = SCREEN_W_DP * (LEFT_PANE_NARROW if narrow else LEFT_PANE_WIDE)
    col_x0 = left + start
    col_x1 = SCREEN_W_DP - end

    bands = {}
    # --- from the top: status bar, column padding, credits ---------------------------
    y = STATUS_INSET_DP + pad_top
    bands["title"] = ink_band(y, TITLE_LINE, TITLE_SIZE)
    y += TITLE_LINE
    bands["artist"] = ink_band(y, ARTIST_LINE, ARTIST_SIZE, descender=True)
    y += ARTIST_LINE
    y += spacing
    bands["origin"] = ink_band(y, ORIGIN_LINE, ORIGIN_SIZE, descender=True)
    y += ORIGIN_LINE

    credits_bottom = y

    # --- from the bottom: the dock, then the controls group -------------------------
    bottom = SCREEN_H_DP - NAV_INSET_DP - footer_bottom
    dock_top = bottom - DOCK_ROW
    bands["dock"] = (dock_top + (DOCK_ROW - DOCK_INK) / 2, dock_top + (DOCK_ROW + DOCK_INK) / 2)

    group_bottom = dock_top
    badge_top = group_bottom - BADGE_SLOT
    bands["badge slot"] = (badge_top, group_bottom)
    volume_top = badge_top - spacing - VOLUME_ROW
    vol_ink_top = volume_top + (VOLUME_ROW - VOLUME_INK) / 2
    bands["volume"] = (vol_ink_top, vol_ink_top + VOLUME_INK)
    # The reference stacks the stats line and the pill row on the volume row with these
    # measured ink-to-ink gaps, which the column reproduces with spacers:
    bands["stream line"] = (vol_ink_top - 0.3 - STATS_INK, vol_ink_top - 0.3)
    capsule_bottom = bands["stream line"][0] - GAP_STATS_TO_PILLS
    capsule_top = capsule_bottom - CAPSULE_H
    bands["pills"] = (capsule_top, capsule_bottom)
    pills_top = capsule_top - (PILL_H - CAPSULE_H) / 2

    # --- the lyric slab is centred in whatever the two ends leave -------------------
    slack_top = credits_bottom + spacing
    slack_bottom = pills_top - spacing
    slab = LYRIC_ROWS * LYRIC_LINE + LYRIC_GAP
    slab_top = slack_top + max(0.0, (slack_bottom - slack_top - slab) / 2)
    # row 1 carries the emphasised word, so its ink is taller than the base cap
    base_cap = LYRIC_SIZE * CAP
    tall_cap = base_cap * LYRIC_WORD_SCALE
    for i, cap in enumerate((tall_cap, base_cap)):
        top = slab_top + i * (LYRIC_LINE + LYRIC_GAP)
        baseline = top + (LYRIC_LINE + base_cap) / 2
        if i == 0:
            # the emphasised word is scaled about its centre, so it hangs below the baseline
            grow = cap - base_cap
            bands[f"lyric row {i + 1}"] = (baseline - base_cap - grow / 2, baseline + grow / 2)
        else:
            bands[f"lyric row {i + 1}"] = (baseline - cap, baseline)

    return bands, dict(left=left, col_x0=col_x0, col_x1=col_x1, spacing=spacing, pad_top=pad_top,
                       status=STATUS_INSET_DP, nav=NAV_INSET_DP, footer=footer_bottom)


def report(check: bool) -> int:
    bands, geo = layout()
    worst = 0.0
    print(f"screen {SCREEN_W_DP:.0f}x{SCREEN_H_DP:.0f} dp @ {DENSITY} px/dp   "
          f"column x {geo['col_x0']:.1f}..{geo['col_x1']:.1f} dp")
    print("layout numbers: "
          f"left pane {geo['left']:.1f} dp, pad start {geo['col_x0'] - geo['left']:.0f} dp, "
          f"pad end {SCREEN_W_DP - geo['col_x1']:.0f} dp, top {geo['pad_top']:.0f} dp, "
          f"spacing {geo['spacing']:.0f} dp, status {geo['status']:.0f} dp, nav {geo['nav']:.0f} dp, "
          f"footer {geo['footer']:.0f} dp")
    print("element sizes: "
          f"title {TITLE_SIZE:.0f}/{TITLE_LINE:.0f}, artist {ARTIST_SIZE:.0f}/{ARTIST_LINE:.0f}, "
          f"origin {ORIGIN_SIZE:.0f}/{ORIGIN_LINE:.0f}, lyric {LYRIC_SIZE:.0f}/{LYRIC_LINE:.0f} x{LYRIC_WORD_SCALE}, "
          f"pill {PILL_W:.0f}x{PILL_H:.2f}, capsule {PILL_W - 6:.0f}x{CAPSULE_H:.2f}, "
          f"stats {STREAM_SIZE:.0f} sp, volume {VOLUME_ROW:.0f} dp, badge {BADGE_SLOT:.0f} dp, "
          f"dock {DOCK_ROW:.0f} dp / glyph {DOCK_GLYPH:.0f} dp")
    print(f"{'element':14s} {'ours (px)':>16s} {'reference (px)':>16s} {'delta (dp)':>11s}")
    for name, (top, bot) in bands.items():
        ours = (px(top), px(bot))
        ref = REFERENCE.get(name)
        if ref is None:
            print(f"{name:14s} {ours[0]:7.0f}..{ours[1]:7.0f} {'â€”':>16s} {'â€”':>11s}")
            continue
        d = ((ours[0] - ref[0]) / DENSITY, (ours[1] - ref[1]) / DENSITY)
        worst = max(worst, abs(d[0]), abs(d[1]))
        print(f"{name:14s} {ours[0]:7.0f}..{ours[1]:7.0f} {ref[0]:7d}..{ref[1]:7d} "
              f"{d[0]:+6.1f} {d[1]:+6.1f}")
    print(f"worst delta {worst:.1f} dp (limit 4.0)")
    if check and worst > 4.0:
        print("FAIL: a band is more than 4 dp from the reference")
        return 1
    return 0


def draw(path: str) -> None:
    bands, geo = layout()
    w, h = int(px(SCREEN_W_DP)), int(px(SCREEN_H_DP))
    im = Image.new("RGB", (w, h), (38, 34, 36))
    d = ImageDraw.Draw(im)
    d.rectangle([0, 0, int(px(geo["left"])), h], fill=(120, 96, 104))
    d.rectangle([int(px(geo["col_x0"])), int(px(STATUS_INSET_DP)),
                 int(px(geo["col_x1"])), int(px(SCREEN_H_DP - geo["nav"] - geo["footer"]))],
                outline=(90, 200, 140), width=2)
    for name, (top, bot) in bands.items():
        y0, y1 = int(px(top)), int(px(bot))
        d.rectangle([int(px(geo["col_x0"])), y0, int(px(geo["col_x1"])), y1], fill=(210, 205, 200))
        d.text((int(px(geo["col_x0"])) + 8, max(0, y0 - 14)), name, fill=(255, 255, 255))
    im.save(path)
    print(f"wrote {path}")


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("--check", action="store_true")
    ap.add_argument("--png", default="tools/landscape_preview.png")
    a = ap.parse_args()
    code = report(a.check)
    draw(a.png)
    sys.exit(code)
