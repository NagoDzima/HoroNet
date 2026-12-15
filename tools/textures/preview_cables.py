"""Draws the 0.17.1 cable geometry (a Python mirror of net/CableGeometry.java) to branding/models/preview_cables.png:
bundle cross-sections (1, 2, 4, 9, 16 strands), a corner, a T, and the plug on every device kind (red = the strand
plugged in, others pass by). Also checks the layout: no two colours share a lane on any axis, and no coplanar,
equally facing, overlapping faces of different colours (z-fighting). Prints PROBLEMS if any.

Run:  python tools/textures/preview_cables.py
"""
import math
import os
import sys

from PIL import Image, ImageDraw

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import cable_layout as L  # noqa: E402
import models16  # noqa: E402
from gen_textures import DYE  # noqa: E402

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
OUT = os.path.join(ROOT, "branding", "models", "preview_cables.png")

DOWN, UP, NORTH, SOUTH, WEST, EAST = range(6)
AXIS = [1, 1, 2, 2, 0, 0]
STEP = [-1, 1, -1, 1, -1, 1]
PLUG_HALF, PLUG_LEN = 1.5, 2.0


def rgb(o):
    h = DYE[L.COLORS[o]]
    return tuple(int(h[i:i + 2], 16) for i in (0, 2, 4))


# ------------------------------------------------------------------ mirror of CableGeometry.build

def build(strands, devices, bundles=0, hitbox=False):
    """strands: {colour ordinal: mask}; devices: {direction: [device boxes, local px]}. Returns [(ord, box, metal)]."""
    out = []
    single = len(strands) == 1
    for o, mask in strands.items():
        p = [L.SINGLE] * 3
        h = 2.0 if hitbox else L.CELL / 2
        if not single:
            p = list(L.slot(o))
            h = L.half(o)
        add(out, o, [p[0] - h, p[1] - h, p[2] - h], [p[0] + h, p[1] + h, p[2] + h], False)
        for d in range(6):
            if not mask >> d & 1:
                continue
            a = AXIS[d]
            if d not in devices:
                pos = STEP[d] > 0
                if single and bundles >> d & 1:
                    jog(out, o, p, h, d)
                else:
                    run(out, o, p, h, a, p[a] + h if pos else 0, 16 if pos else p[a] - h, False)
            else:
                plug(out, o, p, h, d, devices[d])
    return out


def jog(out, o, p, h, d):
    a = AXIS[d]
    u, v = (a + 1) % 3, (a + 2) % 3
    s = STEP[d]
    lane = L.slot(o)
    bend = 4.0
    along(out, o, p, h, a, s, h, bend + h, False)
    c = list(p)
    c[a] = 8 + s * bend
    lateral(out, o, c, h, u, lane[u])
    c[u] = lane[u]
    lateral(out, o, c, h, v, lane[v])
    target = list(p)
    target[u], target[v] = lane[u], lane[v]
    along(out, o, target, L.half(o), a, s, bend, 8, False)


def plug(out, o, p, h, d, boxes):
    a = AXIS[d]
    u, v = (a + 1) % 3, (a + 2) % 3
    s = STEP[d]
    depth, tu, tv, best = 0.0, p[u], p[v], 1e18
    for b in boxes:
        mn, mx = b[:3], b[3:]
        bd = mn[a] if s > 0 else 16 - mx[a]
        bu, bv = into(p[u], mn[u], mx[u]), into(p[v], mn[v], mx[v])
        score = 3 * (abs(bu - p[u]) + abs(bv - p[v])) + bd
        if score < best:
            best, depth, tu, tv = score, bd, bu, bv
    start = (p[a] - 8) * s + h
    surface = 8 + depth
    end = surface - PLUG_LEN
    target = list(p)
    target[u], target[v] = tu, tv
    if abs(tu - p[u]) < 1e-3 and abs(tv - p[v]) < 1e-3:
        along(out, o, target, h, a, s, start, end, False)
    else:
        bend = max(start, end - h)
        along(out, o, p, h, a, s, start, bend + h, False)
        c = list(p)
        c[a] = 8 + s * bend
        lateral(out, o, c, h, u, tu)
        c[u] = tu
        lateral(out, o, c, h, v, tv)
        along(out, o, target, h, a, s, bend + h, end, False)
    boot = end + PLUG_LEN * 0.6
    along(out, o, target, PLUG_HALF, a, s, end, boot, False)
    along(out, o, target, PLUG_HALF * 0.75, a, s, boot, surface + 0.05, True)


def into(value, mn, mx):
    m = min(PLUG_HALF, (mx - mn) / 2)
    return max(mn + m, min(mx - m, value))


def along(out, o, c, h, axis, sign, frm, to, metal):
    if to - frm > 1e-3:
        x, y = 8 + sign * frm, 8 + sign * to
        run(out, o, c, h, axis, min(x, y), max(x, y), metal)


def lateral(out, o, c, h, axis, to):
    if abs(to - c[axis]) > 1e-3:
        run(out, o, c, h, axis, min(c[axis], to) - h, max(c[axis], to) + h, False)


def run(out, o, c, h, axis, frm, to, metal):
    mn = [c[0] - h, c[1] - h, c[2] - h]
    mx = [c[0] + h, c[1] + h, c[2] + h]
    mn[axis], mx[axis] = frm, to
    add(out, o, mn, mx, metal)


def add(out, o, mn, mx, metal):
    if all(mx[i] > mn[i] for i in range(3)):
        out.append((o, tuple(mn) + tuple(mx), metal))


# ------------------------------------------------------------------ checks

def problems_of(parts, label):
    bad = []
    for i, (oa, a, ma) in enumerate(parts):
        for ob, b, mb in parts[i + 1:]:
            if oa == ob:
                continue
            for ax in range(3):
                o1, o2 = (ax + 1) % 3, (ax + 2) % 3
                ov = min(a[3 + o1], b[3 + o1]) - max(a[o1], b[o1]) > 1e-6 and \
                    min(a[3 + o2], b[3 + o2]) - max(a[o2], b[o2]) > 1e-6
                if not ov:
                    continue
                if abs(a[3 + ax] - b[3 + ax]) < 1e-6 or abs(a[ax] - b[ax]) < 1e-6:
                    bad.append(f"{label}: coplanar faces of {L.COLORS[oa]} and {L.COLORS[ob]} on axis {ax}")
    return bad


def lane_check():
    bad = []
    for axis in range(3):
        seen = {}
        for o in range(16):
            p = L.slot(o)
            key = tuple(p[i] for i in range(3) if i != axis)
            if key in seen:
                bad.append(f"colours {L.COLORS[o]} and {L.COLORS[seen[key]]} share a lane on axis {axis}")
            seen[key] = o
    return bad


# ------------------------------------------------------------------ rendering

SHADE = {"up": 1.0, "down": 0.55, "north": 0.8, "south": 0.8, "east": 0.65, "west": 0.65}
D = (0.7, 0.8, -1.0)
n = math.sqrt(sum(c * c for c in D))
D = tuple(c / n for c in D)
R = (-D[2], 0.0, D[0])
n = math.sqrt(R[0] ** 2 + R[2] ** 2)
R = (R[0] / n, 0.0, R[2] / n)
U = (R[1] * D[2] - R[2] * D[1], R[2] * D[0] - R[0] * D[2], R[0] * D[1] - R[1] * D[0])


def proj(p, ox=0.0, oy=0.0, oz=0.0, c=(8, 8, 8)):
    q = (p[0] + ox - c[0], p[1] + oy - c[1], p[2] + oz - c[2])
    return (sum(a * b for a, b in zip(q, R)), -sum(a * b for a, b in zip(q, U)), sum(a * b for a, b in zip(q, D)))


def faces(b):
    x1, y1, z1, x2, y2, z2 = b
    return {
        "up": [(x1, y2, z1), (x2, y2, z1), (x2, y2, z2), (x1, y2, z2)],
        "down": [(x1, y1, z1), (x2, y1, z1), (x2, y1, z2), (x1, y1, z2)],
        "north": [(x1, y1, z1), (x2, y1, z1), (x2, y2, z1), (x1, y2, z1)],
        "south": [(x1, y1, z2), (x2, y1, z2), (x2, y2, z2), (x1, y2, z2)],
        "west": [(x1, y1, z1), (x1, y1, z2), (x1, y2, z2), (x1, y2, z1)],
        "east": [(x2, y1, z1), (x2, y1, z2), (x2, y2, z2), (x2, y2, z1)],
    }


NORMAL = {"north": (0, 0, -1), "south": (0, 0, 1), "west": (-1, 0, 0), "east": (1, 0, 0), "up": (0, 1, 0),
          "down": (0, -1, 0)}


def scene(parts, devices=(), size=300, scale=9.0, center=(8, 8, 8), offset=(0, 0, 0), cell=True):
    """parts: [(colour, box, metal)]; devices: boxes drawn as light grey ghosts (already shifted)."""
    im = Image.new("RGBA", (size, size), (34, 36, 42, 255))
    dr = ImageDraw.Draw(im, "RGBA")
    todo = []
    for b in devices:
        for f, pts in faces(b).items():
            if sum(a * c for a, c in zip(NORMAL[f], D)) <= 0:
                continue
            pr = [proj(p, c=center) for p in pts]
            todo.append((sum(p[2] for p in pr) / 4 - 1000, pr, (150, 158, 170, 255), True))
    for o, b, metal in parts:
        col = (170, 175, 185) if metal else rgb(o)
        for f, pts in faces(b).items():
            if sum(a * c for a, c in zip(NORMAL[f], D)) <= 0:
                continue
            pr = [proj(p, c=center) for p in pts]
            k = SHADE[f]
            todo.append((sum(p[2] for p in pr) / 4 - 0.001 * (b[0] + b[1] + b[2]),
                         pr, tuple(int(c * k) for c in col) + (255,), False))
    todo.sort(key=lambda t: -t[0])
    cx = cy = size / 2
    for _, pr, col, ghost in todo:
        dr.polygon([(cx + p[0] * scale, cy + p[1] * scale) for p in pr], fill=col,
                   outline=(0, 0, 0, 120) if not ghost else (90, 96, 108, 255))
    if cell:
        for (x1, y1, z1, x2, y2, z2) in [(0, 0, 0, 16, 16, 16)]:
            edges = []
            c = [(x, y, z) for x in (x1, x2) for y in (y1, y2) for z in (z1, z2)]
            for i in range(8):
                for j in range(i + 1, 8):
                    if sum(1 for a in range(3) if c[i][a] != c[j][a]) == 1:
                        edges.append((c[i], c[j]))
            for p, q in edges:
                a, b = proj(p, c=center), proj(q, c=center)
                dr.line([(cx + a[0] * scale, cy + a[1] * scale), (cx + b[0] * scale, cy + b[1] * scale)],
                        fill=(110, 116, 130, 200), width=1)
    return im


def section(order, size=300):
    """Looking down the x axis at a straight run along x: lane rectangles in y/z."""
    strands = {o: 1 << WEST | 1 << EAST for o in order}
    parts = build(strands, {})
    im = Image.new("RGBA", (size, size), (34, 36, 42, 255))
    dr = ImageDraw.Draw(im)
    s = size / 18.0
    ox = oy = s
    dr.rectangle([ox, oy, ox + 16 * s, oy + 16 * s], outline=(110, 116, 130))
    for o, b, metal in parts:
        if b[0] > 0.01 or b[3] > 15.9:      # one arm of each strand: the lane cross-section
            continue
        z1, y1, z2, y2 = b[2], b[1], b[5], b[4]
        dr.rectangle([ox + z1 * s, oy + (16 - y2) * s, ox + z2 * s, oy + (16 - y1) * s], fill=rgb(o) + (255,),
                     outline=(0, 0, 0))
    # the 8x8 core
    dr.rectangle([ox + 4 * s, oy + 4 * s, ox + 12 * s, oy + 12 * s], outline=(255, 255, 255, 90))
    return im


def mask(*dirs):
    m = 0
    for d in dirs:
        m |= 1 << d
    return m


def bundles_for(strands, neighbour_counts):
    """bundle-side mask for a block: a bit for every connected side whose neighbour has >= 2 strands."""
    if len(strands) != 1:
        return 0
    m = next(iter(strands.values()))
    return sum(1 << d for d in range(6) if m >> d & 1 and neighbour_counts.get(d, 0) > 1)


def face_section(parts, axis, high):
    """{colour: (min u, min v, max u, max v)} of the pieces that reach the face of the block on axis."""
    u, v = (axis + 1) % 3, (axis + 2) % 3
    out = {}
    for o, b, metal in parts:
        if metal:
            continue
        if (high and b[3 + axis] >= 16 - 1e-6) or (not high and b[axis] <= 1e-6):
            out[o] = (b[u], b[v], b[3 + u], b[3 + v])
    return out


def pair_check(name, strands_a, mask_a, strands_b, mask_b, axis=0, count_a=None, count_b=None):
    """Two blocks side by side along axis (b after a): the arms must meet on the shared face. Returns
    (list of problems, parts of a, parts of b)."""
    d_up = axis * 2 + (4 if axis == 0 else 0) if False else None
    plus = {0: EAST, 1: UP, 2: SOUTH}[axis]
    minus = {0: WEST, 1: DOWN, 2: NORTH}[axis]
    sa = {o: m | 1 << plus for o, m in strands_a.items()}
    sb = {o: m | 1 << minus for o, m in strands_b.items()}
    pa = build(sa, {}, bundles_for(sa, {plus: len(sb)}))
    pb = build(sb, {}, bundles_for(sb, {minus: len(sa)}))
    fa, fb = face_section(pa, axis, True), face_section(pb, axis, False)
    bad = []
    for o in set(sa) & set(sb):
        if o not in fa or o not in fb:
            bad.append(f"{name}: {L.COLORS[o]} has no arm on the shared face")
            continue
        diff = max(abs(x - y) for x, y in zip(fa[o], fb[o]))
        if diff > 0.2:
            bad.append(f"{name}: {L.COLORS[o]} arms differ by {diff:.2f} px on the shared face")
    return bad, pa, pb


def pair_scene(pa, pb, axis=0):
    shift = [0, 0, 0]
    shift[axis] = 16
    pb2 = [(o, tuple(b[i] + (shift[i % 3] if True else 0) for i in range(6)), m) for o, b, m in pb]
    c = [8 + shift[0] / 2, 8 + shift[1] / 2, 8 + shift[2] / 2]
    return scene(list(pa) + pb2, center=tuple(c), scale=7.5, cell=False)


def device_models():
    out = []
    for m in models16.build():
        if m.block in ("cabinet",):
            continue
        out.append((m.block, [tuple(b) for b in m.hit]))
    return out


def label(im, text):
    ImageDraw.Draw(im).text((6, 4), text, fill=(235, 235, 240))
    return im


def main():
    bad = lane_check()
    tiles = []
    # cross-sections
    for count in (1, 2, 4, 9, 16):
        order = [7, 14, 5, 10, 0, 2, 11, 4, 13, 1, 3, 6, 8, 9, 12, 15][:count]
        tiles.append(label(section(order), f"{count} strand(s), seen along the run"))
    # corner, T, crossing, full bundle in a straight run
    full = list(range(16))
    for name, masks in (
            ("corner, 16 strands", mask(EAST, UP)),
            ("T, 16 strands", None),
            ("3-way pass-by, 3 strands", None)):
        if name.startswith("corner"):
            strands = {o: masks for o in full}
        elif name.startswith("T,"):
            strands = {o: mask(WEST, EAST, UP) for o in full}
        else:
            strands = {7: mask(WEST, EAST), 14: mask(NORTH, SOUTH), 5: mask(UP, DOWN)}
        parts = build(strands, {})
        bad += problems_of(parts, name)
        tiles.append(label(scene(parts), name))
    # a single strand corner
    p1 = build({7: mask(WEST, UP)}, {})
    tiles.append(label(scene(p1), "single strand, corner"))
    # plugs
    for block, hit in device_models():
        dev = {EAST: [h for h in hit]}
        shifted = [(h[0] + 16, h[1], h[2], h[3] + 16, h[4], h[5]) for h in hit]
        strands = {14: mask(WEST, EAST), 5: mask(NORTH, SOUTH), 7: mask(UP, DOWN)}
        parts = build(strands, dev)
        bad += problems_of(parts, block + " plug")
        im = scene(parts, shifted, center=(16, 8, 8), scale=7.5)
        tiles.append(label(im, block + " (bundle)"))
        parts1 = build({14: mask(WEST, EAST)}, dev)
        tiles.append(label(scene(parts1, shifted, center=(16, 8, 8), scale=7.5), block + " (single)"))
    # runs over two blocks: the arms must meet on the shared face
    x = mask(WEST, EAST)
    pairs = [
        ("single -> bundle", {7: x}, {7: x, 14: x, 5: x}),
        ("bundle -> single", {7: x, 14: x, 5: x}, {7: x}),
        ("bundle -> bundle", {o: x for o in (7, 14, 5, 0, 11)}, {o: x for o in (7, 14, 5, 2, 9)}),
        ("single corner -> bundle", {7: mask(UP)}, {7: x, 14: x}),
        ("full bundle -> single", {o: x for o in full}, {14: x}),
        ("single -> full bundle", {14: x}, {o: x for o in full}),
    ]
    for name, sa, sb in pairs:
        b, pa, pb = pair_check(name, sa, 0, sb, 0)
        bad += b
        bad += problems_of(pa, name + " (a)") + problems_of(pb, name + " (b)")
        tiles.append(label(pair_scene(pa, pb), name + " (2 blocks)"))
    cols = 5
    rows = (len(tiles) + cols - 1) // cols
    sheet = Image.new("RGBA", (cols * 300, rows * 300), (20, 20, 24, 255))
    for i, t in enumerate(tiles):
        sheet.paste(t, ((i % cols) * 300, (i // cols) * 300))
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    sheet.convert("RGB").save(OUT)
    print("saved", OUT, f"({len(tiles)} tiles)")
    print("PROBLEMS:" if bad else "no problems", *sorted(set(bad))[:40], sep="\n")


if __name__ == "__main__":
    main()
