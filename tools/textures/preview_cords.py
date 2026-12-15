"""Draws the 0.17.1 patch cords (a Python mirror of client/PatchCord.java) to branding/models/preview_cords.png:
back view and side view of (A) two ports on one shelf, (B) ports on adjacent shelves, (C) two cabinets 3 blocks apart.
Cabinets face north; the back face is at z = 1. Edit both files together.

Run:  python tools/textures/preview_cords.py
"""
import math
import os

import numpy as np
from PIL import Image, ImageDraw

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
OUT = os.path.join(ROOT, "branding", "models", "preview_cords.png")
PX = 1 / 16
RINGS, SIDES = 24, 4
CABLE = 0.5 * PX
PLUG = (0x2E, 0x32, 0x38)
PORT_X0, PORT_DX, SHELF_Y0, SHELF_DY, UP_X0, UP_DX, UP_Y = 2.5, 2.2, 13.0, 3.0, 3.5, 3.0, 1.7


def v(*a):
    return np.array(a, float)


def box(quads, p, n, s, u, n0, n1, w, h, color):
    c = []
    for i in range(8):
        dn = n0 if i & 1 == 0 else n1
        ds = -w / 2 if i & 2 == 0 else w / 2
        du = -h / 2 if i & 4 == 0 else h / 2
        c.append(p + n * dn * PX + s * ds * PX + u * du * PX)
    faces = [([0, 2, 6, 4], -n), ([1, 3, 7, 5], n), ([0, 1, 3, 2], -u), ([4, 5, 7, 6], u), ([0, 1, 5, 4], -s), ([2, 3, 7, 6], s)]
    for idx, o in faces:
        quads.append(([c[i] for i in idx], o, color))


def plug(quads, p, n):
    up = v(0, 1, 0)
    side = np.cross(n, up)
    side /= np.linalg.norm(side)
    box(quads, p, n, side, up, 0, 1, 1.8, 1.4, PLUG)
    return p + n * PX


def keep_out(p, lo, hi, back):
    if not (np.all(p > lo + .01) and np.all(p < hi - .01)):
        return p
    p = p.copy()
    if abs(back[0]) > .5:
        p[0] = hi[0] + CABLE if back[0] > 0 else lo[0] - CABLE
    elif abs(back[2]) > .5:
        p[2] = hi[2] + CABLE if back[2] > 0 else lo[2] - CABLE
    else:
        p[1] = hi[1] + CABLE if back[1] > 0 else lo[1] - CABLE
    return p


def cord(quads, p0, n0, p3, n3, bodies, color):
    p0 = plug(quads, p0, n0)
    p3 = plug(quads, p3, n3)
    length = np.linalg.norm(p0 - p3)
    lead = 0.1
    m0, m1 = n0 * lead, n3 * -lead
    sag = min(0.8, 0.07 + 0.11 * length)
    bow = (n0 + n3) * 0.5 * 0.02
    floor = min(b[0][1] for b in bodies) + CABLE
    pts = []
    for k in range(RINGS + 1):
        t = k / RINGS
        t2, t3 = t * t, t ** 3
        q = p0 * (2 * t3 - 3 * t2 + 1) + m0 * (t3 - 2 * t2 + t) + p3 * (-2 * t3 + 3 * t2) + m1 * (t3 - t2)
        s = math.sin(math.pi * t) ** 1.5
        h = q + v(0, -sag * s, 0) + bow * s
        h = keep_out(keep_out(h, *bodies[0], n0), *bodies[1], n3)
        if h[1] < floor:
            h[1] = floor
        pts.append(h)
    ring, nor, nrm = [], [], None
    for k in range(RINGS + 1):
        t = pts[min(k + 1, RINGS)] - pts[max(k - 1, 0)]
        t /= np.linalg.norm(t)
        nrm = (v(0, 1, 0) - t * t[1]) if nrm is None else nrm - t * nrm.dot(t)
        nrm /= np.linalg.norm(nrm)
        b = np.cross(t, nrm)
        b /= np.linalg.norm(b)
        r, nn = [], []
        for j in range(SIDES):
            phi = (j + .5) * 2 * math.pi / SIDES
            r.append(pts[k] + (nrm * math.cos(phi) + b * math.sin(phi)) * CABLE * math.sqrt(2))
            nn.append(nrm * math.cos(phi + math.pi / SIDES) + b * math.sin(phi + math.pi / SIDES))
        ring.append(r)
        nor.append(nn)
    for k in range(RINGS):
        for j in range(SIDES):
            j2 = (j + 1) % SIDES
            quads.append(([ring[k][j], ring[k][j2], ring[k + 1][j2], ring[k + 1][j]], nor[k][j], color))


def muted(c):
    return tuple(int(c[i] * .6 + (0x4B, 0x50, 0x58)[i] * .4) for i in range(3))


def port(shift, slot, p):
    x, y = PORT_X0 + PORT_DX * p, SHELF_Y0 - SHELF_DY * slot
    return v(x / 16, y / 16, 16.2 / 16) + shift


def uplink(shift, i):
    return v((UP_X0 + UP_DX * i) / 16, UP_Y / 16, 16.2 / 16) + shift


def scene(kind):
    quads, back = [], v(0, 0, 1)
    cab = lambda s: (s, s + v(1, 1, 1))
    zero = v(0, 0, 0)
    if kind == "A":
        bodies, ends = [cab(zero)] * 2, (port(zero, 0, 0), port(zero, 0, 3))
        col = muted((0x4B, 0x50, 0x58))
    elif kind == "B":
        bodies, ends = [cab(zero)] * 2, (port(zero, 0, 1), port(zero, 1, 1))
        col = muted((0x4B, 0x50, 0x58))
    else:
        sh = v(3, 0, 0)
        bodies = [cab(zero), cab(sh)]
        ends = (uplink(zero, 2), uplink(sh, 2))
        col = muted((0x3A, 0x8F, 0x3A))
    cord(quads, ends[0], back, ends[1], back, bodies, col)
    return quads, bodies


def render(d, quads, bodies, view, ox, oy, scale):
    def proj(p):
        x, y, z = p
        return (ox + x * scale, oy - y * scale, z) if view == "back" else (ox + (z - 1) * scale + 0.5 * scale, oy - y * scale, x)

    # cabinet bodies (grey)
    for lo, hi in bodies:
        if view == "back":
            d.rectangle([proj(lo)[0], proj(hi)[1], proj(hi)[0], proj(lo)[1]], fill=(70, 74, 82), outline=(30, 32, 36))
        else:
            a, b = proj(lo), proj(hi)
            d.rectangle([min(a[0], b[0]), b[1], max(a[0], b[0]), a[1]], fill=(70, 74, 82), outline=(30, 32, 36))
    ground = proj(v(0, 0, 0))[1]
    d.line([0, ground, 10000, ground], fill=(110, 90, 60), width=2)
    light = v(0.3, 0.8, 0.5)
    light /= np.linalg.norm(light)
    items = []
    for pts, n, col in quads:
        n = n / np.linalg.norm(n)
        sh = 0.55 + 0.45 * max(0, n.dot(light))
        depth = sum((p[2] if view == "back" else -p[0]) for p in pts) / 4
        items.append((depth, [proj(p)[:2] for p in pts], tuple(int(c * sh) for c in col)))
    for _, poly, col in sorted(items, key=lambda i: i[0]):
        d.polygon(poly, fill=col)


def main():
    H = 380
    img = Image.new("RGB", (1500, 3 * H), (150, 170, 190))
    d = ImageDraw.Draw(img)
    for row, kind in enumerate("ABC"):
        quads, bodies = scene(kind)
        sc = 110 if kind == "C" else 340
        render(d, quads, bodies, "back", 30, row * H + 365, sc)
        render(d, quads, bodies, "side", 1000, row * H + 365, 340)
        d.text((10, row * H + 5), {"A": "A same shelf", "B": "B adjacent shelves", "C": "C two cabinets 3 blocks apart"}[kind], fill=(0, 0, 0))
    img.save(OUT)
    print(OUT)


if __name__ == "__main__":
    main()
