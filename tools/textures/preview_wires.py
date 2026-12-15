"""Draws the 0.18 free wires (a Python mirror of the geometry in client/WireMesh.java) to branding/models/preview_wires.png:
(A) a straight run between two routers, (B) a run with a waypoint corner, (C) a run hugging a wall (1/16 off it),
(D) a run from a cabinet shelf port on the back of a cabinet. Each scene is drawn from an oblique view and from above.
Edit both files together.

Run:  python tools/textures/preview_wires.py
"""
import math
import os

import numpy as np
from PIL import Image, ImageDraw

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
OUT = os.path.join(ROOT, "branding", "models", "preview_wires.png")
PX = 1 / 16
HALF = PX
PLUG = (0x2E, 0x32, 0x38)
RED = (0xB0, 0x2E, 0x26)


def v(*a):
    return np.array(a, float)


def rotate(x, axis, ang):
    c, s = math.cos(ang), math.sin(ang)
    return x * c + np.cross(axis, x) * s + axis * axis.dot(x) * (1 - c)


def tube(pts, color):
    """Quads (4 points, outward normal, colour) of the mitred 2x2 px tube through pts (blocks)."""
    quads = []
    n = len(pts)
    d = [(pts[i + 1] - pts[i]) / np.linalg.norm(pts[i + 1] - pts[i]) for i in range(n - 1)]
    ref = v(1, 0, 0) if abs(d[0][1]) > .95 else v(0, 1, 0)
    u = np.cross(d[0], ref)
    u /= np.linalg.norm(u)
    w = np.cross(d[0], u)
    w /= np.linalg.norm(w)
    corner = [(-1, -1), (1, -1), (1, 1), (-1, 1)]
    off = [u * a * HALF + w * b * HALF for a, b in corner]
    start = [[None] * 4 for _ in d]
    end = [[None] * 4 for _ in d]
    for k in range(4):
        start[0][k] = pts[0] + off[k]
    for i in range(len(d)):
        if i == len(d) - 1:
            for k in range(4):
                end[i][k] = pts[i + 1] + off[k]
            break
        mv = d[i] + d[i + 1]
        nxt = []
        if np.linalg.norm(mv) < 0.8:
            axis = np.cross(d[i], d[i + 1])
            ang = math.acos(max(-1, min(1, d[i].dot(d[i + 1]))))
            for k in range(4):
                end[i][k] = pts[i + 1] + off[k]
                nk = off[k] if np.linalg.norm(axis) < 1e-9 else rotate(off[k], axis / np.linalg.norm(axis), ang)
                nxt.append(nk)
                start[i + 1][k] = pts[i + 1] + nk
        else:
            mh = mv / np.linalg.norm(mv)
            dm = d[i].dot(mh)
            for k in range(4):
                t = off[k].dot(mh) / dm
                r = pts[i + 1] + off[k] - d[i] * t
                end[i][k] = r
                start[i + 1][k] = r
                nxt.append(off[k] - mh * 2 * off[k].dot(mh))
        off = nxt
    for i in range(len(d)):
        for k in range(4):
            k2 = (k + 1) % 4
            c = (start[i][k] + start[i][k2]) / 2
            axis = pts[i] + d[i] * (c - pts[i]).dot(d[i])
            quads.append(([start[i][k], start[i][k2], end[i][k2], end[i][k]], c - axis, color))
    return quads


def plug(quads, e, n):
    w = 1.2 * PX
    lo, hi = e - w, e + w
    ax = int(np.argmax(np.abs(n)))
    if n[ax] > 0:
        lo[ax], hi[ax] = e[ax] - PX, e[ax]
    else:
        lo[ax], hi[ax] = e[ax], e[ax] + PX
    c = [v(hi[0] if i & 1 else lo[0], hi[1] if i & 2 else lo[1], hi[2] if i & 4 else lo[2]) for i in range(8)]
    faces = [([0, 4, 6, 2], v(-1, 0, 0)), ([1, 3, 7, 5], v(1, 0, 0)), ([0, 1, 5, 4], v(0, -1, 0)),
             ([2, 6, 7, 3], v(0, 1, 0)), ([0, 2, 3, 1], v(0, 0, -1)), ([4, 5, 7, 6], v(0, 0, 1))]
    for idx, o in faces:
        quads.append(([c[i] for i in idx], o, PLUG))


def box(quads, lo, hi, color):
    lo, hi = v(*lo), v(*hi)
    c = [v(hi[0] if i & 1 else lo[0], hi[1] if i & 2 else lo[1], hi[2] if i & 4 else lo[2]) for i in range(8)]
    faces = [([0, 4, 6, 2], v(-1, 0, 0)), ([1, 3, 7, 5], v(1, 0, 0)), ([0, 1, 5, 4], v(0, -1, 0)),
             ([2, 6, 7, 3], v(0, 1, 0)), ([0, 2, 3, 1], v(0, 0, -1)), ([4, 5, 7, 6], v(0, 0, 1))]
    for idx, o in faces:
        quads.append(([c[i] for i in idx], o, color))


def px(*a):
    return v(*a) * PX


def scene(kind):
    q, solids = [], []
    if kind == "A":
        box(solids, (0, 0, 0), (1, 1, 1), (88, 92, 100))
        box(solids, (6, 0, 0), (7, 1, 1), (88, 92, 100))
        e0, e1 = v(1 + PX, .5, .5), v(6 - PX, .5, .5)
        q += tube([e0, e1], RED)
        plug(q, e0, v(1, 0, 0))
        plug(q, e1, v(-1, 0, 0))
    elif kind == "B":
        box(solids, (0, 0, 0), (1, 1, 1), (88, 92, 100))
        box(solids, (5, 0, 4), (6, 1, 5), (88, 92, 100))
        e0, e1 = v(1 + PX, .5, .5), v(5 + .5, .5, 4 - PX)
        mid = v(5.5, .5, .5)
        q += tube([e0, mid, e1], (0x2A, 0x6F, 0xB0))
        plug(q, e0, v(1, 0, 0))
        plug(q, e1, v(0, 0, -1))
    elif kind == "C":
        box(solids, (0, 0, 0), (1, 1, 1), (88, 92, 100))
        box(solids, (0, 0, 5), (1, 1, 6), (88, 92, 100))
        box(solids, (1, 0, 1), (2, 1, 5), (120, 120, 120))  # the wall
        e0, e1 = v(.5, .5, 1 + PX), v(.5, .5, 5 - PX)
        a, b = v(2 + PX, .5, 1 + PX), v(2 + PX, .5, 5 - PX)
        q += tube([e0, v(.5, .5, 1 + 2 * PX), v(2 + PX, .5, 1 + 2 * PX), v(2 + PX, .5, 5 - 2 * PX), v(.5, .5, 5 - 2 * PX), e1],
                  (0x3E, 0x9B, 0x3E))
        plug(q, e0, v(0, 0, 1))
        plug(q, e1, v(0, 0, -1))
    elif kind == "E":
        # close-up of a corner and of a bend over a wall edge (mitre check)
        q += tube([v(0, 0, 0), v(1, 0, 0), v(1, 0, 1), v(1, 0.6, 1.6)], (0x2A, 0x6F, 0xB0))
    else:
        box(solids, (0, 0, 0), (1, 1, 1), (70, 74, 82))
        box(solids, (3, 0, 0), (4, 1, 1), (88, 92, 100))
        e0 = px(2.5 + 2.2 * 1, 13, 16) + v(0, 0, PX)
        e1 = v(3.5, .5, 1 + PX)
        q += tube([e0, e0 + v(0, 0, 3 * PX), v(e0[0], 0.62, 1.5), v(3.5, .62, 1.5), v(3.5, .5, 1 + 3 * PX), e1], (0xC8, 0xB0, 0x20))
        plug(q, e0, v(0, 0, 1))
        plug(q, e1, v(0, 0, 1))
    return q, solids


def view_matrix(name):
    if name == "top":
        return np.array([[1, 0, 0], [0, 0, 1], [0, 1, 0]], float)
    yaw, pitch = math.radians(35), math.radians(28)
    ry = np.array([[math.cos(yaw), 0, -math.sin(yaw)], [0, 1, 0], [math.sin(yaw), 0, math.cos(yaw)]])
    rx = np.array([[1, 0, 0], [0, math.cos(pitch), -math.sin(pitch)], [0, math.sin(pitch), math.cos(pitch)]])
    return rx @ ry


def draw(img, quads, name, ox, oy, scale, w, h):
    m = view_matrix(name)
    light = v(0.4, 0.8, 0.45)
    light /= np.linalg.norm(light)
    items = []
    for pts, nrm, col in quads:
        nrm = nrm / np.linalg.norm(nrm)
        vn = m @ nrm
        if name != "top" and vn[2] > 0.001:  # back face (camera looks down +z in view space)
            continue
        if name == "top" and nrm[1] < -0.001:
            continue
        pp = [m @ p for p in pts]
        depth = sum(p[2] for p in pp) / 4
        shade = 0.7 + 0.3 * max(0, nrm.dot(light))
        items.append((depth if name != "top" else -sum(p[2] for p in pts) / 4 * 0 + sum(p[1] for p in pts) / 4 * -1, pp, tuple(int(c * shade) for c in col)))
    items.sort(key=lambda t: -t[0] if name != "top" else t[0])
    d = ImageDraw.Draw(img)
    for _, pp, col in items:
        poly = [(ox + p[0] * scale, oy - p[1] * scale) if name != "top" else (ox + p[0] * scale, oy + p[1] * scale) for p in pp]
        d.polygon(poly, fill=col)


def main():
    scenes = ["A", "B", "C", "D", "E"]
    cw, ch = 520, 360
    img = Image.new("RGB", (cw * 2, ch * len(scenes)), (200, 214, 230))
    d = ImageDraw.Draw(img)
    for r, k in enumerate(scenes):
        q, solids = scene(k)
        # centre of the scene
        allp = [p for qq in q + solids for p in qq[0]]
        lo = np.min(allp, axis=0)
        hi = np.max(allp, axis=0)
        c = (lo + hi) / 2
        for ci, name in enumerate(["obl", "top"]):
            ext = hi - lo
            scale = min(cw / (max(ext[0], ext[2]) + 1.5), ch / (max(ext[0], ext[2]) + 1.5)) * (1.15 if name == "obl" else 0.9)
            m = view_matrix(name)
            cc = m @ c
            ox = ci * cw + cw / 2 - cc[0] * scale
            oy = r * ch + ch / 2 + (cc[1] * scale if name != "top" else -cc[1] * scale)
            sub = Image.new("RGB", img.size, (0, 0, 0))
            draw(img, [(p, n, col) for p, n, col in solids] + q, name, ox, oy, scale, cw, ch)
        d.text((8, r * ch + 6), {"A": "A straight run", "B": "B waypoint corner", "C": "C wall hugging (1/16 off)", "D": "D cabinet shelf port", "E": "E corner close-up"}[k], fill=(20, 20, 20))
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    img.save(OUT)
    print("wrote", OUT)


if __name__ == "__main__":
    main()
