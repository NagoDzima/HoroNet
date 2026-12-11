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


def polys(model):
    texs = model["textures"]
    out = []
    for e in model["elements"]:
        rf = rot_fn(e.get("rotation"))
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


def render(name, hit):
    with open(os.path.join(ASSETS, "models", "block", name + ".json"), encoding="utf-8") as fh:
        model = json.load(fh)
    ps = polys(model)
    ps.sort(key=lambda p: p[0])
    scale = 8.5
    img = Image.new("RGBA", (TILE, TILE), (52, 56, 64, 255))
    dr = ImageDraw.Draw(img)
    cx, cy = TILE / 2, TILE / 2 + 5
    tf = lambda p: (cx + p[0] * scale, cy + p[1] * scale)
    for a, b in box_edges((0, 0, 0, 16, 16, 16)):
        dr.line([tf(proj(a)), tf(proj(b))], fill=(90, 96, 108, 255))
    for _, pts, col in ps:
        dr.polygon([tf(p) for p in pts], fill=col, outline=col)
    for h in hit:
        for a, b in box_edges(h):
            dr.line([tf(proj(a)), tf(proj(b))], fill=(255, 60, 60, 255))
    dr.text((6, TILE - 14), name, fill=(240, 240, 240, 255))
    return img


def main(only):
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
