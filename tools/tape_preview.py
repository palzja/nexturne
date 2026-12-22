"""Preview of the ReChord-style tape deck composition, drawn from the reference's own formulas.

Portrait (TapeDeckStage / ReelsGeometry):
  r = min(0.40 w, 0.50 h), shrinking by 3 % until the two reels are at least 2.04 r apart
  supply = (0.80 w, r), take-up = (0.18 w, h - r), hub = 0.34 r
  tape path: supply pack -> two steel rollers and a guide in the open corner -> take-up pack

Landscape (ReelLayout.CROPPED):
  supply = (0.18 w, 0.30 h), take-up = (0.62 w, 0.72 h)
  r = min(distance(supply, take-up) / 2.04, w - take-up.x - 0.02 w)
  transport: guide roller, capstan and pinch roller below the reels

Run: python tools/tape_preview.py <out.png> <w> <h> <portrait|landscape> [progress]
"""
import math
import sys
from PIL import Image, ImageDraw

HUB = 0.34
CORE = 0.455
FULL = 0.93
WINDOW_INNER = 0.43
WINDOW_OUTER = 0.95
WOUND_LAYERS = 28
TAPE_THICKNESS = (FULL - CORE) / WOUND_LAYERS
WRAP_DEGREES = 359.0


def beside(along, out, r, supply, take_up, supply_side):
    dx, dy = take_up[0] - supply[0], take_up[1] - supply[1]
    length = max(math.hypot(dx, dy), 1.0)
    mx, my = (supply[0] + take_up[0]) / 2.0, (supply[1] + take_up[1]) / 2.0
    return (
        mx + dx * (along * r / length) + (-dy / length) * (supply_side * out * r),
        my + dy * (along * r / length) + (dx / length) * (supply_side * out * r),
    )


def geometry(w, h, portrait):
    if portrait:
        r = min(w * 0.40, h * 0.50)
        while True:
            s = (w * 0.80, r)
            t = (w * 0.18, h - r)
            if math.dist(s, t) >= r * 2.04 or r <= w * 0.18:
                break
            r *= 0.97
        r = max(r, 0.0)
        supply, take_up = s, t
    else:
        s = (w * 0.18, h * 0.30)
        t = (w * 0.62, h * 0.72)
        r = max(min(math.dist(s, t) / 2.04, w - t[0] - w * 0.02), 0.0)
        supply, take_up = s, t
    supply_side = 1.0 if supply[0] > take_up[0] else -1.0
    g = {
        "w": w,
        "h": h,
        "r": r,
        "supply": supply,
        "take_up": take_up,
        "supply_side": supply_side,
        "hub": r * HUB,
        "portrait": portrait,
    }
    if portrait:
        roller_radius = r * 0.06
        guide_radius = r * 0.055
        guide = beside(0.0, 0.78, r, supply, take_up, supply_side)
        rollers = [
            beside(-0.75, 1.07, r, supply, take_up, supply_side),
            beside(0.5, 0.95, r, supply, take_up, supply_side),
        ]
        dx, dy = guide[0] - rollers[0][0], guide[1] - rollers[0][1]
        length = max(math.hypot(dx, dy), 1.0)
        ux, uy = dx / length, dy / length
        corner = (-uy * supply_side, ux * supply_side)
        lean = max(0.0, min((roller_radius + guide_radius) / length, 1.0))
        root = math.sqrt(max(1.0 - lean * lean, 0.0))
        vx = ux * lean + corner[0] * root
        vy = uy * lean + corner[1] * root
        run_from = (rollers[0][0] + vx * roller_radius, rollers[0][1] + vy * roller_radius)
        run_to = (guide[0] - vx * guide_radius, guide[1] - vy * guide_radius)
        g.update(
            {
                "has_transport": False,
                "part_unit": r * 0.72,
                "roller_radius": roller_radius,
                "guide_radius": guide_radius,
                "capstan_radius": 0.0,
                "pinch_radius": 0.0,
                "guide": guide,
                "rollers": rollers,
                "capstan": None,
                "pinch": None,
                "pad_side": -supply_side,
                "run": (run_from, run_to),
                "nodes": [
                    (rollers[0], roller_radius),
                    (guide, guide_radius),
                    (rollers[1], roller_radius),
                ],
            }
        )
    else:
        bottom = h
        left_roller_x = max(supply[0] - r * 0.5, r * 0.08)
        capstan_gap_x = take_up[0] - r * 1.12
        run_len = max(capstan_gap_x - left_roller_x, 0.0)
        vertical_supply_room = max(bottom - supply[1] - r, 0.0) / 0.44
        vertical_take_up_room = max(bottom - take_up[1], 0.0) / 0.22
        u = max(min(r, run_len * 0.95, vertical_supply_room, vertical_take_up_room), 0.0)
        part_unit = u
        roller_radius = u * 0.06
        guide_radius = r * 0.055
        capstan_radius = u * 0.032
        pinch_radius = u * 0.075
        corner_y = max(take_up[1], supply[1] + r + u * 0.22)
        run_y = corner_y + roller_radius
        first_roller = (left_roller_x, corner_y)
        gap = (capstan_gap_x, run_y)
        capstan = (gap[0], gap[1] - capstan_radius)
        pinch = (gap[0], gap[1] + pinch_radius)
        g.update(
            {
                "has_transport": True,
                "part_unit": part_unit,
                "roller_radius": roller_radius,
                "guide_radius": guide_radius,
                "capstan_radius": capstan_radius,
                "pinch_radius": pinch_radius,
                "guide": (0.0, 0.0),
                "rollers": [first_roller],
                "capstan": capstan,
                "pinch": pinch,
                "pad_side": 1.0,
                "run": ((left_roller_x, run_y), gap),
                "nodes": [(first_roller, roller_radius), (gap, 0.0)],
            }
        )
    g["sensor_along"] = 0.26 if not portrait else 0.2
    g["head_along"] = 0.62
    return g


def reel_pack_fraction(progress):
    p = max(0.0, min(1.0, progress))
    core2 = CORE * CORE
    full2 = FULL * FULL
    return math.sqrt(core2 + (full2 - core2) * (1.0 - p))


def supply_pack(g, progress):
    return g["r"] * reel_pack_fraction(progress)


def take_up_pack(g, progress):
    return g["r"] * reel_pack_fraction(1.0 - progress)


def angle_around(center, point):
    return math.degrees(math.atan2(point[1] - center[1], point[0] - center[0]))


def tangent_points(center, radius, toward):
    dx, dy = toward[0] - center[0], toward[1] - center[1]
    dist = math.hypot(dx, dy)
    if dist <= radius:
        return None
    a = math.atan2(dy, dx)
    b = math.acos(max(-1.0, min(1.0, radius / dist)))
    return (
        (center[0] + math.cos(a + b) * radius, center[1] + math.sin(a + b) * radius),
        (center[0] + math.cos(a - b) * radius, center[1] + math.sin(a - b) * radius),
    )


def tangent_point(center, radius, toward, away_from):
    pts = tangent_points(center, radius, toward)
    if pts is None:
        return toward
    p1, p2 = pts
    return p1 if math.dist(p1, away_from) >= math.dist(p2, away_from) else p2


def pack_tangent(center, radius, other, leaving):
    pts = tangent_points(center, radius, other)
    if pts is None:
        return other
    p1, p2 = pts

    def agrees(p):
        ox, oy = p[0] - center[0], p[1] - center[1]
        if leaving:
            tx, ty = other[0] - p[0], other[1] - p[1]
        else:
            tx, ty = p[0] - other[0], p[1] - other[1]
        return oy * tx - ox * ty > 0.0

    return p1 if agrees(p1) else p2


def shortest_turn(a, b):
    d = (b - a) % 360.0
    if d > 180.0:
        d -= 360.0
    if d < -180.0:
        d += 360.0
    return d


def arc_points(center, radius, start, sweep, step=2.0):
    n = max(2, int(abs(sweep) / step))
    return [
        (
            center[0] + math.cos(math.radians(start + sweep * i / n)) * radius,
            center[1] + math.sin(math.radians(start + sweep * i / n)) * radius,
        )
        for i in range(n + 1)
    ]


def tape_path(g, sp, tp):
    pts = []
    nodes = g["nodes"]
    start = pack_tangent(g["supply"], sp, nodes[0][0], True)
    end = pack_tangent(g["take_up"], tp, nodes[-1][0], False)
    pts.extend(arc_points(g["supply"], sp, angle_around(g["supply"], start) + WRAP_DEGREES, -WRAP_DEGREES))
    pts.append(start)
    previous = start
    for i, (c, nr) in enumerate(nodes):
        nxt = nodes[i + 1][0] if i + 1 < len(nodes) else end
        if nr < 0.5:
            pts.append(c)
            previous = c
            continue
        dp = (previous[0] - c[0], previous[1] - c[1])
        lp = max(math.hypot(*dp), 0.001)
        to_prev = (dp[0] / lp, dp[1] / lp)
        dn = (nxt[0] - c[0], nxt[1] - c[1])
        ln = max(math.hypot(*dn), 0.001)
        to_next = (dn[0] / ln, dn[1] / ln)
        inside = (
            c[0] + (to_prev[0] + to_next[0]) * g["r"] * 4.0,
            c[1] + (to_prev[1] + to_next[1]) * g["r"] * 4.0,
        )
        entry = tangent_point(c, nr, previous, inside)
        exit_ = tangent_point(c, nr, nxt, inside)
        pts.append(entry)
        frm = angle_around(c, entry)
        pts.extend(arc_points(c, nr, frm, shortest_turn(frm, angle_around(c, exit_)), 4.0))
        pts.append(exit_)
        previous = exit_
    pts.append(end)
    pts.extend(arc_points(g["take_up"], tp, angle_around(g["take_up"], end), -WRAP_DEGREES))
    return pts


def run_point(g, along, across=0.0):
    frm, to = g["run"]
    dx, dy = to[0] - frm[0], to[1] - frm[1]
    length = max(math.hypot(dx, dy), 1.0)
    nx, ny = -dy / length, dx / length
    return (
        frm[0] + dx * along + nx * (g["pad_side"] * across),
        frm[1] + dy * along + ny * (g["pad_side"] * across),
    )


def run_along(g, along, x, y):
    frm, to = g["run"]
    dx, dy = to[0] - frm[0], to[1] - frm[1]
    length = max(math.hypot(dx, dy), 1.0)
    ux, uy = dx / length, dy / length
    nx, ny = -uy * g["pad_side"], ux * g["pad_side"]
    at = run_point(g, along, 0.0)
    u = g["part_unit"]
    return at[0] + (ux * x + nx * y) * u, at[1] + (uy * x + ny * y) * u


def disc(d, c, r, fill, outline=None, width=1):
    if r <= 0:
        return
    d.ellipse([c[0] - r, c[1] - r, c[0] + r, c[1] + r], fill=fill, outline=outline, width=max(1, int(width)))


def lerp_color(a, b, t):
    t = max(0.0, min(1.0, t))
    return tuple(int(round(a[i] + (b[i] - a[i]) * t)) for i in range(3))


def polar(c, r, degrees):
    rad = math.radians(degrees)
    return c[0] + math.cos(rad) * r, c[1] + math.sin(rad) * r


def window_polygon(c, r, angle, index):
    a0 = angle + index * 120.0 - 90.0 - 42.0
    a1 = a0 + 84.0
    outer = [polar(c, r * WINDOW_OUTER, a0 + (a1 - a0) * k / 16.0) for k in range(17)]
    inner = [polar(c, r * WINDOW_INNER, a1 - (a1 - a0) * k / 16.0) for k in range(17)]
    return outer + inner


def draw_wound_pack(d, c, r, pack, angle, onto):
    if pack <= 0:
        return
    core = r * CORE
    layer = r * TAPE_THICKNESS
    disc(d, c, pack, (58, 38, 25))
    radius = core + layer * 0.5
    i = 0
    while radius <= pack + 0.01:
        tone = ((i * 37) % 100) / 100.0
        col = lerp_color((23, 16, 11), (143, 102, 70), 0.28 + 0.45 * tone)
        disc(d, c, radius, None, col, max(1, int(round(layer))))
        for k in range(3):
            start = angle * (1.0 if not onto else -1.0) + ((i * 97 + k * 131) % 360)
            sweep = 35 + ((i * 53 + k * 29) % 75)
            arc_col = (143, 102, 70) if k % 2 == 0 else (23, 16, 11)
            d.arc(
                [c[0] - radius, c[1] - radius, c[0] + radius, c[1] + radius],
                start,
                start + sweep,
                fill=arc_col,
                width=max(1, int(layer * 0.8)),
            )
        radius += layer
        i += 1
    tape_w = r * TAPE_THICKNESS
    if pack > tape_w / 2:
        disc(d, c, pack - tape_w / 2, None, (11, 11, 13), max(1, int(tape_w * 1.5)))
        disc(d, c, pack - tape_w / 2, None, (143, 102, 70), max(1, int(tape_w)))


def draw_reel_base(d, c, r, pack, angle, onto):
    if r <= 0 or pack <= 0:
        return
    disc(d, c, r * 1.10, (18, 24, 21))
    disc(d, c, r, (11, 11, 13))
    disc(d, (c[0], c[1] + max(1.0, r * 0.012)), pack + max(2.0, r * 0.024), (0, 0, 0))
    draw_wound_pack(d, c, r, pack, angle, onto)


def draw_reel_front(img, d, c, r, angle, blank_hub):
    if r <= 0:
        return
    mask = Image.new("L", img.size, 0)
    md = ImageDraw.Draw(mask)
    disc(md, c, r, 255)
    for i in range(3):
        md.polygon(window_polygon(c, r, angle, i), fill=0)
    metal = Image.new("RGB", img.size, (169, 174, 182))
    mdraw = ImageDraw.Draw(metal)
    # Brushed sweep: alternating soft bands stay put while the flange turns.
    for i in range(8):
        col = (196, 201, 209) if i % 2 == 0 else (145, 150, 158)
        a0 = i * 45.0
        mdraw.pieslice([c[0] - r, c[1] - r, c[0] + r, c[1] + r], a0, a0 + 22.5, fill=col)
    disc(mdraw, (c[0] - r * 0.35, c[1] - r * 0.45), r * 0.9, None, (225, 228, 233), max(1, int(r * 0.03)))
    img.paste(metal, (0, 0), mask)
    for i in range(3):
        poly = window_polygon(c, r, angle, i)
        d.line(poly + [poly[0]], fill=(225, 228, 232), width=max(1, int(r * 0.012)))
    disc(d, c, r - max(1.0, r * 0.006), None, (233, 235, 239), max(1, int(r * 0.012)))
    disc(d, c, r * 0.985, None, (40, 42, 46), max(1, int(r * 0.012)))
    if blank_hub:
        hub = r * HUB
        disc(d, c, hub, (169, 174, 182), (120, 124, 130), max(1, int(r * 0.012)))
        disc(d, c, hub * 0.62, (60, 62, 66))


def paste_art(img, c, r, art):
    if r <= 0 or art is None:
        return
    size = max(2, int(round(r * 2)))
    resized = art.resize((size, size), Image.LANCZOS)
    mask = Image.new("L", (size, size), 0)
    ImageDraw.Draw(mask).ellipse([0, 0, size - 1, size - 1], fill=255)
    img.paste(resized, (int(round(c[0] - r)), int(round(c[1] - r))), mask)


def draw_hub_fittings(d, c, r, angle):
    if r <= 0:
        return
    hub = r * HUB
    disc(d, c, hub * 1.03, None, (169, 174, 182), max(1, int(hub * 0.09)))
    disc(d, c, hub * 0.2, (0, 0, 0))
    disc(d, c, hub * 0.17, (196, 201, 209), (94, 99, 107), max(1, int(hub * 0.05)))
    for i in range(3):
        a = math.radians(angle + i * 120.0 - 90.0)
        end = (c[0] + math.cos(a) * hub * 0.17, c[1] + math.sin(a) * hub * 0.17)
        d.line([c, end], fill=(94, 99, 107), width=max(1, int(hub * 0.05)))
    disc(d, c, hub * 0.05, (17, 18, 21))


def draw_steel_roller(d, c, r, angle=0.0):
    if r <= 0:
        return
    disc(d, (c[0], c[1] + r * 0.3), r * 1.25, (18, 24, 21))
    disc(d, c, r, (169, 174, 182), (94, 99, 107), max(1, int(r * 0.12)))
    for i in range(3):
        a = math.radians(angle + i * 120.0)
        x = c[0] + math.cos(a) * r * 0.64
        y = c[1] + math.sin(a) * r * 0.64
        disc(d, (x, y), r * 0.13, (94, 99, 107))
    disc(d, c, r * 0.3, (26, 27, 31))


def box_on_run(d, g, along, l, t, w, h, fill):
    pts = [
        run_along(g, along, l, t),
        run_along(g, along, l + w, t),
        run_along(g, along, l + w, t + h),
        run_along(g, along, l, t + h),
    ]
    d.polygon(pts, fill=fill)


def dot_on_run(d, g, along, x, y, r, fill):
    cx, cy = run_along(g, along, x, y)
    disc(d, (cx, cy), r, fill)


def draw_head_and_pad(d, g):
    u = g["part_unit"]
    if u <= 0:
        return
    along = g["head_along"]
    box_on_run(d, g, along, -0.175, 0.03, 0.35, 0.115, (50, 52, 56))
    box_on_run(d, g, along, -0.17, 0.035, 0.34, 0.09, (32, 35, 40))
    box_on_run(d, g, along, -0.17, 0.105, 0.34, 0.025, (169, 174, 182))
    box_on_run(d, g, along, -0.17, 0.03, 0.022, 0.1, (140, 146, 155))
    box_on_run(d, g, along, 0.148, 0.03, 0.022, 0.1, (140, 146, 155))
    spring = [run_along(g, along, -0.145, 0.095), run_along(g, along, 0.0, 0.055), run_along(g, along, 0.145, 0.095)]
    d.line(spring, fill=(201, 139, 74), width=max(1, int(0.016 * u)), joint="curve")
    box_on_run(d, g, along, -0.075, 0.0, 0.15, 0.07, (214, 198, 164))
    for i in range(12):
        x = -0.062 + (i % 6) * 0.025 + (i // 6) * 0.008
        y = 0.03 + (i // 6) * 0.02 + (i % 2) * 0.006
        dot_on_run(d, g, along, x, y, max(1.0, 0.0055 * u), (140, 122, 86))
    box_on_run(d, g, along, -0.135, -0.165, 0.27, 0.17, (50, 52, 56))
    box_on_run(d, g, along, -0.13, -0.17, 0.26, 0.15, (120, 126, 136))
    box_on_run(d, g, along, -0.1, -0.055, 0.2, 0.055, (210, 214, 220))
    gap = [run_along(g, along, 0.0, -0.055), run_along(g, along, 0.0, 0.0)]
    d.line(gap, fill=(26, 27, 31), width=max(1, int(0.01 * u)))
    for sx in (-0.085, 0.085):
        dot_on_run(d, g, along, sx, -0.125, max(1.0, 0.016 * u), (233, 235, 239))
        dot_on_run(d, g, along, sx, -0.125, max(1.0, 0.007 * u), (58, 60, 66))


def draw_tape_sensor(d, g):
    u = g["part_unit"]
    if u <= 0:
        return
    along = g["sensor_along"]
    w = 0.13
    box_on_run(d, g, along, -w * 0.54, -0.135, w * 1.08, 0.235, (30, 32, 36))
    box_on_run(d, g, along, -w / 2, -0.14, w, 0.11, (69, 71, 78))
    box_on_run(d, g, along, -w / 2, 0.03, w, 0.06, (69, 71, 78))
    for y in (-0.036, 0.036):
        dot_on_run(d, g, along, 0.0, y, max(1.0, 0.014 * u), (122, 43, 43))
    dot_on_run(d, g, along, 0.0, -0.095, max(1.0, 0.07 * u), (38, 74, 52))
    dot_on_run(d, g, along, 0.0, -0.095, max(1.0, 0.02 * u), (124, 247, 163))


def draw_deck(d, g, travel=0.0):
    if g["r"] <= 1:
        return
    draw_head_and_pad(d, g)
    draw_tape_sensor(d, g)
    roller_angle = -travel * g["r"] / max(g["roller_radius"], 0.5) * 180.0 / math.pi
    for c in g["rollers"]:
        draw_steel_roller(d, c, g["roller_radius"], roller_angle)
    if not g["has_transport"]:
        guide_angle = travel * g["r"] / max(g["guide_radius"], 0.5) * 180.0 / math.pi
        draw_steel_roller(d, g["guide"], g["guide_radius"], guide_angle)
        return
    pinch = g["pinch"]
    if pinch is not None and g["pinch_radius"] > 0:
        r = g["pinch_radius"]
        disc(d, (pinch[0], pinch[1] + r * 0.25), r * 1.15, (18, 24, 21))
        disc(d, pinch, r, (58, 59, 64), (24, 24, 27), max(1, int(r * 0.12)))
        draw_steel_roller(d, pinch, r * 0.38, travel * g["r"] / max(r, 0.5) * 180.0 / math.pi)
    if g["capstan"] is not None:
        draw_steel_roller(d, g["capstan"], g["capstan_radius"])


def draw_tape(d, g, sp, tp, travel=0.0):
    if g["r"] <= 1:
        return
    tw = g["r"] * TAPE_THICKNESS
    s_turn = max(sp - tw / 2.0, 0.5)
    t_turn = max(tp - tw / 2.0, 0.5)
    pts = tape_path(g, s_turn, t_turn)
    d.line(pts, fill=(0, 0, 0), width=max(2, int(round(tw * 1.5))), joint="curve")
    d.line(pts, fill=(143, 102, 70), width=max(1, int(round(tw))), joint="curve")
    # Soft glints running along the tape with travel.
    period = g["r"] * 0.55
    glint = g["r"] * 0.22
    if period > 0.5:
        acc = 0.0
        for a, b in zip(pts, pts[1:]):
            seg = math.dist(a, b)
            phase = (acc - travel * g["r"]) % period
            if phase < glint and seg > 0:
                d.line([a, b], fill=(190, 166, 140), width=max(1, int(round(tw * 0.4))))
            acc += seg


def main():
    if len(sys.argv) < 5:
        print("usage: python tools/tape_preview.py <out.png> <w> <h> <portrait|landscape> [progress]")
        raise SystemExit(2)
    out, w, h = sys.argv[1], int(sys.argv[2]), int(sys.argv[3])
    portrait = sys.argv[4] == "portrait"
    progress = float(sys.argv[5]) if len(sys.argv) > 5 else 0.35
    img = Image.new("RGB", (w, h), (26, 38, 33))
    d = ImageDraw.Draw(img)
    g = geometry(w, h, portrait)
    r, s, t = g["r"], g["supply"], g["take_up"]
    art = Image.new("RGB", (256, 256), (90, 190, 190))
    ad = ImageDraw.Draw(art)
    for i in range(0, 256, 32):
        ad.rectangle([i, 0, i + 16, 256], fill=(40, 120, 120))
    sp = supply_pack(g, progress)
    tp = take_up_pack(g, progress)
    draw_deck(d, g, progress * 4.0)
    draw_reel_base(d, t, r, tp, -12.0, True)
    draw_reel_base(d, s, r, sp, 12.0, False)
    draw_tape(d, g, sp, tp, progress * 4.0)
    draw_reel_front(img, d, t, r, -12.0, True)
    draw_reel_front(img, d, s, r, 12.0, False)
    paste_art(img, s, g["hub"], art)
    draw_hub_fittings(d, s, r, 12.0)
    img.save(out)
    print(
        f"{out}  r={r:.0f}  supply=({s[0]:.0f},{s[1]:.0f})  takeUp=({t[0]:.0f},{t[1]:.0f})  "
        f"hub={g['hub']:.0f}  rollers={len(g['rollers'])}  nodes={len(g['nodes'])}  "
        f"partUnit={g['part_unit']:.1f}  progress={progress:.2f}"
    )


if __name__ == "__main__":
    main()
