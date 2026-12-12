"""Renders every HoroNet device block model (both lid states) isometrically from the generated JSON and textures and
saves a contact sheet to branding/models/preview.png. Red lines = Java hit box, grey lines = the block cell.

Run:  python tools/textures/preview_models.py [name ...]   (after gen_textures.py and gen_assets.py)
"""
import json
import math
import os
import sys

from PIL import Image, ImageDraw

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import models16  # noqa: E402

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
ASSETS = os.path.join(ROOT, "src", "main", "resources", "assets", "horonet")
OUT = os.path.join(ROOT, "branding", "models", "preview.png")

SHADE = {"up": 1.0, "down": 0.5, "north": 0.8, "south": 0.8, "east": 0.6, "west": 0.6}
TILE = 300
_tex_cache = {}


def texture(ref):
    ns, path = ref.split(":")
    if path not in _tex_cache:
        im = Image.open(os.path.join(ASSETS, "textures", path + ".png")).convert("RGBA")
        _tex_cache[path] = im.crop((0, 0, 16, 16))
    return _tex_cache[path]


def face_frame(face, f, t):
    x1, y1, z1 = f
    x2, y2, z2 = t
    return {
        "north": ((x2, y2, z1), (x1, y2, z1), (x2, y1, z1)),
        "south": ((x1, y2, z2), (x2, y2, z2), (x1, y1, z2)),
        "west": ((x1, y2, z1), (x1, y2, z2), (x1, y1, z1)),
        "east": ((x2, y2, z2), (x2, y2, z1), (x2, y1, z2)),
        "up": ((x1, y2, z1), (x2, y2, z1), (x1, y2, z2)),
        "down": ((x1, y1, z2), (x2, y1, z2), (x1, y1, z1)),
    }[face]


NORMAL = {"north": (0, 0, -1), "south": (0, 0, 1), "west": (-1, 0, 0), "east": (1, 0, 0), "up": (0, 1, 0),
          "down": (0, -1, 0)}


def rot_fn(rot):
    if not rot:
        return lambda p: p
    axis, angle, origin = rot["axis"], math.radians(rot["angle"]), rot["origin"]
    c, s = math.cos(angle), math.sin(angle)

    def f(p):
        x, y, z = (p[0] - origin[0], p[1] - origin[1], p[2] - origin[2])
        if axis == "x":
            y, z = y * c - z * s, y * s + z * c
        elif axis == "y":
            z, x = z * c - x * s, z * s + x * c
        else:
            x, y = x * c - y * s, x * s + y * c
        return (x + origin[0], y + origin[1], z + origin[2])
    return f


def norm(v):
    n = math.sqrt(sum(a * a for a in v))
    return tuple(a / n for a in v)


D = norm((0.75, 0.8, -1.0))       # towards the camera: front (north), a bit of the east side, above
F = tuple(-a for a in D)
R = norm((-F[2], 0.0, F[0]))
U = (R[1] * F[2] - R[2] * F[1], R[2] * F[0] - R[0] * F[2], R[0] * F[1] - R[1] * F[0])


def proj(p):
    q = (p[0] - 8, p[1] - 8, p[2] - 8)
    return (sum(a * b for a, b in zip(q, R)), -sum(a * b for a, b in zip(q, U)), sum(a * b for a, b in zip(q, D)))


def polys(model, post=None):
    texs = model["textures"]
    out = []
    for e in model["elements"]:
        rf0 = rot_fn(e.get("rotation"))
        rf = (lambda p: post(rf0(p))) if post else rf0
        for face, fd in e["faces"].items():
            n = rf((8 + NORMAL[face][0], 8 + NORMAL[face][1], 8 + NORMAL[face][2]))
            o = rf((8, 8, 8))
            nv = (n[0] - o[0], n[1] - o[1], n[2] - o[2])
            if sum(a * b for a, b in zip(nv, D)) <= 1e-6:
                continue
            ref = texs[fd["texture"][1:]]
            while ref.startswith("#"):
                ref = texs[ref[1:]]
            img = texture(ref)
            u0, v0, u1, v1 = fd["uv"]
            tl, tr, bl = face_frame(face, e["from"], e["to"])
            nu = max(1, int(math.ceil(abs(u1 - u0) - 1e-6)))
            nv_ = max(1, int(math.ceil(abs(v1 - v0) - 1e-6)))
            eu = [(tr[i] - tl[i]) / nu for i in range(3)]
            ev = [(bl[i] - tl[i]) / nv_ for i in range(3)]
            for j in range(nv_):
                for i in range(nu):
                    uu = u0 + (u1 - u0) * (i + 0.5) / nu
                    vv = v0 + (v1 - v0) * (j + 0.5) / nv_
                    px = img.getpixel((min(15, max(0, int(uu))), min(15, max(0, int(vv)))))
                    if px[3] < 26:
                        continue
                    k = SHADE[face]
                    col = tuple(int(c * k) for c in px[:3]) + (255,)
                    p0 = [tl[a] + eu[a] * i + ev[a] * j for a in range(3)]
                    pts = [p0, [p0[a] + eu[a] for a in range(3)],
                           [p0[a] + eu[a] + ev[a] for a in range(3)], [p0[a] + ev[a] for a in range(3)]]
                    pr = [proj(rf(p)) for p in pts]
                    depth = sum(p[2] for p in pr) / 4
                    out.append((depth, [(p[0], p[1]) for p in pr], col))
    return out


def box_edges(b):
    x1, y1, z1, x2, y2, z2 = b
    c = [(x, y, z) for x in (x1, x2) for y in (y1, y2) for z in (z1, z2)]
    out = []
    for i in range(8):
        for j in range(i + 1, 8):
            if sum(1 for a in range(3) if c[i][a] != c[j][a]) == 1:
                out.append((c[i], c[j]))
    return out


def load(name):
    with open(os.path.join(ASSETS, "models", "block", name + ".json"), encoding="utf-8") as fh:
        return json.load(fh)


def render(name, hit, ps=None, label=None, scale=8.5):
    if ps is None:
        ps = polys(load(name))
    ps.sort(key=lambda p: p[0])
    img = Image.new("RGBA", (TILE, TILE), (52, 56, 64, 255))
    dr = ImageDraw.Draw(img)
    cx, cy = TILE / 2, TILE / 2 + 5
    tf = lambda p: (cx + p[0] * scale, cy + p[1] * scale)
    for a, b in box_edges((0, 0, 0, 16, 16, 16)):
        dr.line([tf(proj(a)), tf(proj(b))], fill=(90, 96, 108, 255))
    for _, pts, col in ps:
        dr.polygon([tf(p) for p in pts], fill=col, outline=col)
    for h in hit if label is None else ():
        for a, b in box_edges(h):
            dr.line([tf(proj(a)), tf(proj(b))], fill=(255, 60, 60, 255))
    dr.text((6, TILE - 14), label or name, fill=(240, 240, 240, 255))
    return img


def swing(pivot, sign, deg):
    """Point transform of the renderer: rotate about the vertical hinge by -sign*... (door opens towards -z)."""
    phi = math.radians(-deg * (-sign))        # see client/DoorRenderer: yaw = -sign * angle ... verified below
    c, s = math.cos(phi), math.sin(phi)

    def f(p):
        dx, dz = p[0] - pivot[0], p[2] - pivot[1]
        return (pivot[0] + dx * c + dz * s, p[1], pivot[1] - dx * s + dz * c)
    return f


def inside(p, boxes, eps=0.02):
    return any(all(b.f[i] + eps < p[i] < b.t[i] - eps for i in range(3)) for b in boxes)


def clip_check(m, deg_list=(0, 15, 30, 45, 60, 75, 90, 95)):
    """Samples the closed door volume, swings it and reports points inside a body box."""
    d = m.door
    worst = {}
    for deg in deg_list:
        f = swing(d.pivot, d.sign, deg)
        bad = 0
        for b in d.boxes:
            n = [max(2, int((b.t[i] - b.f[i]) / 0.5) + 1) for i in range(3)]
            for i in range(n[0]):
                for j in range(n[1]):
                    for k in range(n[2]):
                        p = [b.f[a] + (b.t[a] - b.f[a]) * (i, j, k)[a] / (n[a] - 1) for a in range(3)]
                        if inside(f(p), m.boxes):
                            bad += 1
        worst[deg] = bad
    return worst


def doors_sheet():
    models = [m for m in models16.build() if m.door]
    angles = (0, 30, 60, 90)
    sheet = Image.new("RGBA", (len(angles) * TILE, (len(models) + 1) * TILE), (30, 32, 36, 255))
    for r, m in enumerate(models):
        res = clip_check(m)
        print(m.block, "clipping samples per angle:", res)
        for c, deg in enumerate(angles):
            ps = polys(load(m.block + "_body")) + polys(load(m.block + "_door"), swing(m.door.pivot, m.door.sign, deg))
            sheet.paste(render(m.block, [], ps, f"{m.block} door {deg} deg", 7.0), (c * TILE, r * TILE))
    m = next(x for x in models16.build() if x.parts)
    p = m.parts[0]
    for c, off in enumerate((-p.travel, 0, p.travel)):
        arm = lambda q, o=off: (q[0] + o, q[1], q[2])
        ps = polys(load(m.block + "_body")) + polys(load(m.block + "_" + p.name), arm)
        sheet.paste(render(m.block, [], ps, f"{m.block} {p.name} {off:+.1f} px", 8.5), (c * TILE, len(models) * TILE))
    out = os.path.join(ROOT, "branding", "models", "preview_doors.png")
    sheet.save(out)
    print(out)


def cabinet_sheet():
    """The filled cabinet as the game draws it: front closed / open, back without and with jacks."""
    m = next(x for x in models16.build() if x.block == "cabinet")
    lay = models16.CABINET
    contents = []                                      # (model, offset)
    for slot, kind in enumerate(models16.CABINET_UNITS):
        contents.append(("cabinet_unit_" + kind, (0, -lay["SHELF_DY"] * slot)))
        for port in range(6 if kind in ("router", "switch") else 1):
            contents.append(("cabinet_jack", (lay["PORT_X0"] + lay["PORT_DX"] * port - 8,
                                              lay["SHELF_Y0"] - lay["SHELF_DY"] * slot - 8)))
    for i, colour in enumerate(("red", "lime", "light_blue", "yellow")):
        contents.append(("cabinet_uplink_" + colour, (lay["UPLINK_X0"] + lay["UPLINK_DX"] * i - 8,
                                                      lay["UPLINK_Y"] - 8)))

    def scene(door_deg, turn):
        back = (lambda q: (16 - q[0], q[1], 16 - q[2])) if turn else (lambda q: q)
        out = polys(load("cabinet_body"), back)
        hinge = swing(m.door.pivot, m.door.sign, door_deg)
        out += polys(load("cabinet_door"), lambda q: back(hinge(q)))
        for name, (dx, dy) in contents:
            out += polys(load(name), lambda q, dx=dx, dy=dy: back((q[0] + dx, q[1] + dy, q[2])))
        return out

    views = (("front, door closed", scene(0, False)), ("front, door open", scene(95, False)),
             ("back (patch panel)", scene(0, True)))
    sheet = Image.new("RGBA", (len(views) * TILE, TILE), (30, 32, 36, 255))
    for i, (label, ps) in enumerate(views):
        sheet.paste(render("cabinet", [], ps, label, 10.0), (i * TILE, 0))
    out = os.path.join(ROOT, "branding", "models", "preview_cabinet.png")
    sheet.resize((sheet.width * 2, sheet.height * 2), Image.NEAREST).save(out)
    print(out, "door clipping:", clip_check(m))


def main(only):
    if only == ["cabinet"]:
        cabinet_sheet()
        return
    if only == ["doors"]:
        doors_sheet()
        return
    items = []
    for m in models16.build():
        for name, _ in m.variants():
            if not only or any(o in name for o in only):
                items.append((name, m.hit))
    cols = 8
    rows = (len(items) + cols - 1) // cols
    sheet = Image.new("RGBA", (cols * TILE, rows * TILE), (30, 32, 36, 255))
    for i, (name, hit) in enumerate(items):
        sheet.paste(render(name, hit), ((i % cols) * TILE, (i // cols) * TILE))
    out = OUT if not only else OUT.replace("preview.png", "preview_part.png")
    os.makedirs(os.path.dirname(out), exist_ok=True)
    sheet.save(out)
    print(out, len(items))


if __name__ == "__main__":
    main(sys.argv[1:])
