"""Generates HoroNet 0.14 block / item textures (16x16, "network rack" style of router_side.png etc.).

Run from anywhere:  python tools/textures/gen_textures.py
Writes into src/main/resources/assets/horonet/textures/{block,item}. Hand-made textures (dhcp_server_side,
dns_server_side, scenario_controller_side[_on]) are not touched; textures the 0.16 models no longer use are pruned.
"""
import json
import os
import random

from PIL import Image

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
TEX = os.path.join(ROOT, "src", "main", "resources", "assets", "horonet", "textures")
BLOCK = os.path.join(TEX, "block")
ITEM = os.path.join(TEX, "item")


def hexc(s, a=255):
    s = s.lstrip("#")
    return (int(s[0:2], 16), int(s[2:4], 16), int(s[4:6], 16), a)


# palette taken from the existing rack textures
L = hexc("93a0b0")  # light edge
M = hexc("5f6579")  # casing
D = hexc("443a50")  # recess
K = hexc("1d1922")  # shadow / holes
P = hexc("2a2533")  # panel
G = hexc("d39b3a")  # gold screws
G2 = hexc("f0c060")
W = hexc("e6ecf2")
GREEN = hexc("7fd36a")
GREEN_D = hexc("2f5a35")
AMBER = hexc("f2a83a")
AMBER_D = hexc("5a4020")
RED = hexc("e0503c")
RED_D = hexc("5a2420")
BLUE = hexc("7fb6e8")
BLUE_D = hexc("4a7cc8")
SCREEN = hexc("232838")
CLEAR = (0, 0, 0, 0)


class Canvas:
    def __init__(self, frames=1, fill=M):
        self.frames = [Image.new("RGBA", (16, 16), fill) for _ in range(frames)]
        self.f = 0

    def at(self, f):
        self.f = f
        return self

    def px(self, x, y, c):
        if 0 <= x < 16 and 0 <= y < 16:
            self.frames[self.f].putpixel((x, y), c)

    def rect(self, x0, y0, x1, y1, c):
        for y in range(y0, y1 + 1):
            for x in range(x0, x1 + 1):
                self.px(x, y, c)

    def all(self, fn):
        """Draws fn(canvas) on every frame."""
        for i in range(len(self.frames)):
            self.f = i
            fn(self)
        self.f = 0

    def save(self, path, frametime=None, interpolate=False):
        if len(self.frames) == 1:
            img = self.frames[0]
        else:
            img = Image.new("RGBA", (16, 16 * len(self.frames)))
            for i, fr in enumerate(self.frames):
                img.paste(fr, (0, 16 * i))
        img.save(path)
        meta = path + ".mcmeta"
        if len(self.frames) > 1:
            with open(meta, "w", encoding="utf-8") as fh:
                json.dump({"animation": {"frametime": frametime or 4, "interpolate": interpolate}}, fh, indent=2)
                fh.write("\n")
        elif os.path.exists(meta):
            os.remove(meta)


def frame(c, label=None, screws=True):
    """The common casing: light top/left edge, dark bottom/right edge, optional coloured label bottom-left."""
    c.rect(0, 0, 15, 15, M)
    c.rect(0, 0, 14, 0, L)
    c.rect(0, 0, 0, 14, L)
    c.rect(1, 15, 15, 15, K)
    c.rect(15, 1, 15, 15, K)
    c.px(15, 0, M)
    c.px(0, 15, M)
    if screws:
        for (x, y) in ((1, 1), (14, 1), (1, 14), (14, 14)):
            c.px(x, y, G)
    if label:
        c.rect(2, 14, 5, 14, label)


def recess(c, x0, y0, x1, y1, fill=P):
    """A sunken panel: dark top/left lip, light bottom/right lip."""
    c.rect(x0, y0, x1, y1, fill)
    c.rect(x0, y0, x1, y0, K)
    c.rect(x0, y0, x0, y1, K)
    c.rect(x0 + 1, y1, x1, y1, L)
    c.rect(x1, y0 + 1, x1, y1, L)


def port(c, x, y):
    """An RJ45 socket 3x3 with gold pins."""
    c.rect(x, y, x + 2, y + 2, K)
    c.rect(x, y + 2, x + 2, y + 2, D)
    c.px(x + 1, y, G)


def top_plate(c, label=None):
    frame(c, label)
    for y in (4, 7, 10):
        c.rect(3, y, 12, y, D)


# ---------------------------------------------------------------------------------------------------- devices

def switch():
    n = 8
    c = Canvas(n)
    rnd = random.Random(7)
    pattern = [[rnd.random() for _ in range(6)] for _ in range(n)]
    for f in range(n):
        c.at(f)
        frame(c, hexc("4fb3a9"))
        recess(c, 2, 2, 14, 12)
        i = 0
        for row, ly in ((0, 3), (1, 8)):
            for px in (3, 7, 11):
                on = pattern[f][i] > 0.35
                led = (GREEN if pattern[f][i] > 0.55 else AMBER) if on else GREEN_D
                c.px(px + 1, ly, led)
                port(c, px, ly + 1)
                i += 1
        c.px(12, 14, GREEN if f % 2 == 0 else GREEN_D)  # power / activity
    c.save(os.path.join(BLOCK, "switch_side.png"), frametime=3)

    t = Canvas()
    top_plate(t, hexc("4fb3a9"))
    t.save(os.path.join(BLOCK, "switch_top.png"))


def access_point():
    n = 4
    c = Canvas(n)
    for f in range(n):
        c.at(f)
        frame(c, hexc("5fc8d8"), screws=False)
        # two antennas standing on the casing
        for ax in (2, 13):
            c.rect(ax, 1, ax, 6, K)
            c.px(ax, 1, L)
            c.px(ax, 7, G)
        recess(c, 2, 8, 13, 12)
        # wave arcs light up one after another
        cols = [BLUE if f >= k else hexc("3a4a60") for k in (1, 2, 3)]
        c.px(7, 3, W)
        c.px(8, 3, W)
        c.rect(6, 2, 6, 4, cols[0]); c.rect(9, 2, 9, 4, cols[0])
        c.rect(5, 1, 5, 5, cols[1]); c.rect(10, 1, 10, 5, cols[1])
        c.px(4, 2, cols[2]); c.px(4, 4, cols[2]); c.px(11, 2, cols[2]); c.px(11, 4, cols[2])
        # status LEDs
        c.px(4, 10, GREEN)
        c.px(6, 10, GREEN if f % 2 == 0 else GREEN_D)
        c.px(8, 10, AMBER if f == 3 else AMBER_D)
        c.rect(10, 10, 12, 10, hexc("6a7088"))
    c.save(os.path.join(BLOCK, "access_point_side.png"), frametime=5)

    t = Canvas()
    top_plate(t, hexc("5fc8d8"))
    for ax in (2, 13):
        t.rect(ax - 1, 1, ax + 1, 3, K)
        t.px(ax, 2, G)
    t.save(os.path.join(BLOCK, "access_point_top.png"))


def pc():
    n = 2
    c = Canvas(n)
    for f in range(n):
        c.at(f)
        frame(c, hexc("8fa0d8"), screws=False)
        # monitor
        c.rect(1, 1, 14, 10, K)
        c.rect(2, 2, 13, 9, SCREEN)
        c.rect(3, 3, 8, 3, BLUE)      # title bar
        c.rect(3, 5, 10, 5, hexc("6a8ab0"))
        c.rect(3, 7, 6, 7, GREEN)     # C:\> prompt
        if f == 0:
            c.px(8, 7, W)             # blinking cursor
        c.px(13, 9, hexc("3a4058"))
        # stand and base
        c.rect(7, 11, 8, 11, D)
        c.rect(5, 12, 10, 12, D)
        # case strip with drive and power LED
        c.rect(9, 14, 11, 14, hexc("3a3346"))
        c.px(13, 14, GREEN)
    c.save(os.path.join(BLOCK, "pc_side.png"), frametime=10)

    t = Canvas()
    top_plate(t, hexc("8fa0d8"))
    t.save(os.path.join(BLOCK, "pc_top.png"))


def storage_interface():
    front = Canvas()
    frame(front, hexc("b07a3a"))
    recess(front, 3, 3, 12, 12)
    # round connector lens
    front.rect(5, 4, 10, 11, hexc("8a5a2a"))
    front.rect(4, 5, 11, 10, hexc("8a5a2a"))
    front.rect(5, 5, 10, 10, G)
    front.rect(6, 6, 9, 9, hexc("2f9a8a"))
    front.rect(7, 7, 8, 8, hexc("9ff0e0"))
    front.px(6, 6, hexc("c8fff4"))
    front.save(os.path.join(BLOCK, "storage_interface_front.png"))

    side = Canvas()
    frame(side, hexc("b07a3a"))
    recess(side, 2, 5, 13, 10)
    for x in range(3, 13, 3):
        side.rect(x, 7, x + 1, 8, G)
    side.rect(3, 2, 12, 2, D)
    side.rect(3, 12, 12, 12, D)
    side.save(os.path.join(BLOCK, "storage_interface_side.png"))

    back = Canvas()
    frame(back, hexc("b07a3a"))
    recess(back, 3, 4, 12, 10)
    port(back, 6, 6)
    back.px(5, 5, GREEN)
    back.px(10, 5, AMBER)
    back.save(os.path.join(BLOCK, "storage_interface_back.png"))


def relay():
    c = Canvas()
    frame(c, RED)
    recess(c, 2, 2, 13, 12)
    # coil
    c.rect(4, 4, 9, 10, hexc("b46a3a"))
    for y in range(4, 11, 2):
        c.rect(4, y, 9, y, hexc("d8925a"))
    c.rect(3, 6, 3, 8, D)
    c.rect(10, 6, 10, 8, D)
    # contact and redstone lamp
    c.rect(11, 4, 12, 5, hexc("9aa4b4"))
    c.rect(11, 8, 12, 10, RED_D)
    c.px(11, 8, RED)
    c.px(12, 9, hexc("ff7a5a"))
    c.save(os.path.join(BLOCK, "relay_side.png"))

    t = Canvas()
    top_plate(t, RED)
    t.save(os.path.join(BLOCK, "relay_top.png"))


def activator():
    front = Canvas()
    frame(front, RED, screws=False)
    # pusher plate (like a piston head)
    front.rect(1, 1, 14, 14, hexc("9c7a48"))
    front.rect(1, 1, 14, 1, hexc("c4a06a"))
    front.rect(1, 1, 1, 14, hexc("c4a06a"))
    front.rect(2, 14, 14, 14, hexc("6a5030"))
    front.rect(14, 2, 14, 14, hexc("6a5030"))
    for y in (4, 8, 12):
        front.rect(2, y, 13, y, hexc("8a6a3c"))
    front.rect(6, 6, 9, 9, hexc("8a96a8"))
    front.rect(7, 7, 8, 8, K)
    front.px(6, 6, W)
    front.save(os.path.join(BLOCK, "activator_front.png"))

    side = Canvas()
    frame(side, RED)
    recess(side, 2, 5, 13, 10)
    side.rect(3, 7, 12, 8, hexc("8a96a8"))
    side.rect(3, 7, 12, 7, hexc("b8c2d0"))
    side.rect(11, 6, 12, 9, hexc("9c7a48"))
    side.px(4, 3, RED)
    side.save(os.path.join(BLOCK, "activator_side.png"))

    back = Canvas()
    frame(back, RED)
    recess(back, 3, 4, 12, 10)
    port(back, 6, 6)
    back.px(5, 5, GREEN)
    back.save(os.path.join(BLOCK, "activator_back.png"))


# ---------------------------------------------------------------------------------------------------- sensors

SENSOR_LABEL = {
    "smoke_sensor": hexc("c8c8c8"),
    "sound_sensor": hexc("2f8a9a"),
    "motion_sensor": hexc("e0e0a0"),
    "rain_sensor": hexc("4a7cc8"),
    "light_sensor": hexc("f2d23a"),
    "water_sensor": hexc("3a6ae0"),
    "temperature_sensor": hexc("e0603c"),
    "player_sensor": hexc("5ab04a"),
    "redstone_sensor": hexc("c02020"),
}


def sensor_base(c, sid):
    frame(c, SENSOR_LABEL[sid])
    recess(c, 3, 3, 12, 12, hexc("3a3346"))


def sensors():
    # shared top / bottom plate
    t = Canvas()
    frame(t)
    recess(t, 4, 4, 11, 11, hexc("3a3346"))
    t.rect(6, 6, 9, 9, D)
    t.save(os.path.join(BLOCK, "sensor_top.png"))

    # smoke: vents on the sides, a white dome on the bottom (mount it on a ceiling)
    s = Canvas()
    frame(s, SENSOR_LABEL["smoke_sensor"])
    for y in (4, 6, 8, 10):
        s.rect(3, y, 12, y, K)
    s.px(12, 2, RED)
    s.save(os.path.join(BLOCK, "smoke_sensor_side.png"))
    b = Canvas()
    frame(b)
    b.rect(4, 3, 11, 12, hexc("e8e8e4"))
    b.rect(3, 4, 12, 11, hexc("e8e8e4"))
    b.rect(5, 5, 10, 10, hexc("cfcfca"))
    for (x, y) in ((6, 6), (9, 6), (6, 9), (9, 9), (7, 7), (8, 8)):
        b.px(x, y, hexc("8a8a86"))
    b.px(4, 4, W)
    b.px(11, 11, hexc("a8a8a4"))
    b.px(10, 4, RED)
    b.save(os.path.join(BLOCK, "smoke_sensor_bottom.png"))

    # sound: round microphone grille
    s = Canvas()
    sensor_base(s, "sound_sensor")
    for y in range(4, 12):
        for x in range(4, 12):
            dx, dy = x - 7.5, y - 7.5
            if dx * dx + dy * dy <= 14:
                s.px(x, y, hexc("8a96a8") if (x + y) % 2 == 0 else K)
    s.px(7, 7, hexc("2f8a9a"))
    s.px(8, 8, hexc("2f8a9a"))
    s.save(os.path.join(BLOCK, "sound_sensor_side.png"))

    # motion: faceted PIR lens
    s = Canvas()
    sensor_base(s, "motion_sensor")
    s.rect(5, 4, 10, 11, hexc("e8e4d0"))
    s.rect(4, 5, 11, 10, hexc("e8e4d0"))
    for x in (5, 8):
        s.rect(x, 5, x, 10, hexc("c8c4b0"))
    for y in (7,):
        s.rect(5, y, 10, y, hexc("c8c4b0"))
    s.px(5, 4, W)
    s.px(11, 12, RED)
    s.save(os.path.join(BLOCK, "motion_sensor_side.png"))

    # rain: funnel on top, drops on the sides
    s = Canvas()
    sensor_base(s, "rain_sensor")
    for (x, y) in ((5, 5), (9, 4), (7, 8), (10, 9), (5, 10)):
        s.px(x, y, BLUE)
        s.px(x, y + 1, BLUE_D)
    s.save(os.path.join(BLOCK, "rain_sensor_side.png"))
    t = Canvas()
    frame(t, SENSOR_LABEL["rain_sensor"])
    t.rect(2, 2, 13, 13, hexc("8a96a8"))
    t.rect(3, 3, 12, 12, hexc("6a7488"))
    t.rect(5, 5, 10, 10, hexc("4a5266"))
    t.rect(7, 7, 8, 8, BLUE_D)
    t.px(7, 7, BLUE)
    t.save(os.path.join(BLOCK, "rain_sensor_top.png"))

    # light: sun on the sides, photodiode on top
    s = Canvas()
    sensor_base(s, "light_sensor")
    s.rect(6, 6, 9, 9, hexc("f2d23a"))
    s.px(6, 6, hexc("fff0a0"))
    for (x, y) in ((7, 4), (8, 4), (7, 11), (8, 11), (4, 7), (4, 8), (11, 7), (11, 8),
                   (5, 5), (10, 5), (5, 10), (10, 10)):
        s.px(x, y, hexc("c8a020"))
    s.save(os.path.join(BLOCK, "light_sensor_side.png"))
    t = Canvas()
    frame(t, SENSOR_LABEL["light_sensor"])
    recess(t, 3, 3, 12, 12, K)
    t.rect(5, 5, 10, 10, hexc("3a2a1a"))
    t.rect(6, 6, 9, 9, hexc("f2d23a"))
    t.rect(7, 7, 8, 8, hexc("fff0a0"))
    t.save(os.path.join(BLOCK, "light_sensor_top.png"))

    # water: two gold probes and a drop
    s = Canvas()
    sensor_base(s, "water_sensor")
    s.rect(5, 4, 5, 11, G)
    s.rect(10, 4, 10, 11, G)
    s.px(5, 4, G2)
    s.px(10, 4, G2)
    s.px(7, 6, BLUE); s.px(8, 6, BLUE)
    s.rect(7, 7, 8, 9, BLUE_D)
    s.px(7, 7, BLUE)
    s.save(os.path.join(BLOCK, "water_sensor_side.png"))

    # temperature: thermometer
    s = Canvas()
    sensor_base(s, "temperature_sensor")
    s.rect(7, 4, 8, 9, hexc("d8e4ee"))
    s.rect(7, 7, 8, 9, RED)
    s.rect(6, 10, 9, 11, RED)
    s.px(6, 10, hexc("ff8a6a"))
    for y in (4, 6, 8):
        s.px(10, y, hexc("8a96a8"))
    s.save(os.path.join(BLOCK, "temperature_sensor_side.png"))

    # player detector: an eye
    s = Canvas()
    sensor_base(s, "player_sensor")
    s.rect(5, 6, 10, 9, W)
    s.rect(4, 7, 11, 8, W)
    s.rect(6, 6, 9, 9, hexc("5ab04a"))
    s.rect(7, 7, 8, 8, K)
    s.px(6, 6, hexc("a0e090"))
    s.save(os.path.join(BLOCK, "player_sensor_side.png"))

    # redstone input: a dust cross into a socket
    s = Canvas()
    sensor_base(s, "redstone_sensor")
    s.rect(4, 7, 11, 8, hexc("8a1010"))
    s.rect(7, 4, 8, 11, hexc("8a1010"))
    s.rect(6, 6, 9, 9, RED)
    s.px(6, 6, hexc("ff8a6a"))
    s.save(os.path.join(BLOCK, "redstone_sensor_side.png"))


# ---------------------------------------------------------------------------------------------------- cable

DYE = {
    "white": "f9fffe", "orange": "f9801d", "magenta": "c74ebd", "light_blue": "3ab3da",
    "yellow": "fed83d", "lime": "80c71f", "pink": "f38baa", "gray": "474f52",
    "light_gray": "9d9d97", "cyan": "169c9c", "purple": "8932b8", "blue": "3c44aa",
    "brown": "835432", "green": "5e7c16", "red": "b02e26", "black": "1d1d21",
}


def shade(c, k):
    return tuple(max(0, min(255, int(v * k))) for v in c[:3]) + (255,)


def cable():
    """One texture per dye colour. The 4px tube uses rows/columns 6..9: 6 and 9 are its dark edges."""
    for name, h in DYE.items():
        base = hexc(h)
        if name in ("gray", "black", "brown", "blue", "green"):
            base = shade(base, 1.25)
        rnd = random.Random(sum(map(ord, name)))
        img = Canvas(fill=base)
        for y in range(16):
            for x in range(16):
                k = 1.0 + (rnd.random() - 0.5) * 0.12
                if x in (6, 9) or y in (6, 9):
                    k *= 0.62
                elif x == 7 or y == 7:
                    k *= 1.18
                img.px(x, y, shade(base, k))
        # the core: a little metal collar
        img.rect(6, 6, 9, 9, hexc("6a7080"))
        img.rect(7, 7, 8, 8, shade(base, 1.0))
        img.px(6, 6, hexc("a0a8b8"))
        img.save(os.path.join(BLOCK, f"cable_{name}.png"))


# ---------------------------------------------------------------------------------------------------- items

def tablet():
    c = Canvas(fill=CLEAR)
    c.rect(3, 1, 12, 14, hexc("2a2533"))
    c.rect(4, 0, 11, 0, hexc("2a2533"))
    c.rect(4, 15, 11, 15, hexc("1d1922"))
    c.rect(3, 1, 3, 14, hexc("4a4458"))
    c.rect(12, 2, 12, 14, K)
    c.rect(4, 2, 11, 12, SCREEN)
    c.rect(5, 3, 10, 3, BLUE)
    c.rect(5, 5, 6, 6, GREEN)
    c.rect(8, 5, 9, 6, AMBER)
    c.rect(5, 8, 6, 9, BLUE_D)
    c.rect(8, 8, 9, 9, hexc("c86ad8"))
    c.px(10, 11, BLUE)  # wi-fi bars
    c.px(9, 11, hexc("4a6a90"))
    c.px(7, 13, hexc("b87333"))
    c.px(8, 13, hexc("b87333"))
    c.px(4, 2, hexc("6a8ab0"))
    c.save(os.path.join(ITEM, "tablet.png"))


def cable_item():
    c = Canvas(fill=CLEAR)
    body = hexc("5a6266")
    hi = hexc("8a9498")
    lo = hexc("33393c")
    # a coil: four stacked loops seen from the side
    for k in range(4):
        cy = 4 + 2.5 * k
        for y in range(16):
            for x in range(16):
                e = ((x - 7) / 5.5) ** 2 + ((y - cy) / 2.2) ** 2
                if 0.55 <= e <= 1.25:
                    col = hi if y < cy else (body if e < 1.0 else lo)
                    c.px(x, y, col)
    # the lead and an RJ45 plug
    c.rect(11, 10, 12, 11, body)
    c.rect(12, 12, 13, 12, body)
    c.rect(12, 13, 15, 15, hexc("d8e4ee"))
    c.rect(13, 13, 15, 13, G)
    c.px(12, 15, hexc("a8b4c0"))
    c.save(os.path.join(ITEM, "cable.png"))


# ---------------------------------------------------------------------------------------------------- ME storage (0.15)

ME = hexc("3fc8d0")      # ME teal label / glow
ME_D = hexc("1f5a60")
ME_HI = hexc("b8fbff")


def me_top():
    c = Canvas()
    top_plate(c, ME)
    c.save(os.path.join(BLOCK, "me_top.png"))


def me_controller():
    # pulsing crystal core on every side
    n = 8
    side = Canvas(n)
    for f in range(n):
        side.at(f)
        frame(side, ME)
        recess(side, 3, 3, 12, 12)
        glow = [ME_D, ME, ME_HI, ME, ME_D, ME_D, ME, ME_D][f]
        side.rect(6, 4, 9, 11, ME_D)
        side.rect(5, 5, 10, 10, ME_D)
        side.rect(6, 5, 9, 10, glow)
        side.rect(7, 6, 8, 9, ME_HI if glow != ME_D else ME)
        side.px(4, 4, G)
        side.px(11, 11, G)
    side.save(os.path.join(BLOCK, "me_controller_side.png"), frametime=5, interpolate=True)
    top = Canvas()
    frame(top, ME)
    recess(top, 2, 2, 13, 13)
    for x in (4, 7, 10):
        port(top, x, 6)
    top.save(os.path.join(BLOCK, "me_controller_top.png"))


def me_drive():
    # 2 x 5 bays: x 2..7 and 9..14, rows of 2 px starting at y = 2 + 3r (the renderer adds the LEDs at x 6 / 13)
    front = Canvas()
    frame(front, ME, screws=False)
    front.rect(1, 1, 14, 14, D)
    for r in range(5):
        y = 2 + 3 * r
        for x0 in (2, 9):
            front.rect(x0, y, x0 + 5, y + 1, K)
            front.rect(x0, y + 1, x0 + 5, y + 1, P)
            front.px(x0 + 4, y, hexc("2a2a2a"))
    front.save(os.path.join(BLOCK, "me_drive_front.png"))
    side = Canvas()
    frame(side, ME)
    for y in (3, 6, 9, 12):
        side.rect(2, y, 13, y, D)
    side.save(os.path.join(BLOCK, "me_drive_side.png"))
    back = Canvas()
    frame(back, ME)
    recess(back, 3, 4, 12, 10)
    port(back, 4, 6)
    port(back, 9, 6)
    back.save(os.path.join(BLOCK, "me_drive_back.png"))


def me_terminal(name, crafting):
    n = 6
    c = Canvas(n)
    for f in range(n):
        c.at(f)
        frame(c, ME)
        recess(c, 2, 2, 13, 11, SCREEN)
        # item grid on the screen, one cell blinking
        for gy in range(3):
            for gx in range(4):
                col = ME if (gx + gy * 4) % 5 != f % 5 else ME_HI
                c.px(4 + gx * 2, 4 + gy * 2, col)
        if crafting:
            c.rect(3, 13, 5, 13, G)
            c.rect(7, 12, 9, 14, hexc("8a6a3a"))
            c.px(8, 13, hexc("c8a060"))
        else:
            c.rect(6, 13, 9, 13, D)
    c.save(os.path.join(BLOCK, name + "_side.png"), frametime=8)


def me_bus(name, arrow_in):
    front = Canvas()
    frame(front, ME)
    recess(front, 3, 3, 12, 12)
    front.rect(5, 5, 10, 10, ME_D)
    # an arrow: in = pointing into the block (dot in a ring), out = ring with a cross of light
    if arrow_in:
        front.rect(7, 7, 8, 8, ME_HI)
        for (x, y) in ((6, 5), (9, 5), (5, 6), (10, 6), (5, 9), (10, 9), (6, 10), (9, 10)):
            front.px(x, y, ME)
    else:
        front.rect(7, 5, 8, 10, ME)
        front.rect(5, 7, 10, 8, ME)
        front.rect(7, 7, 8, 8, ME_HI)
    front.save(os.path.join(BLOCK, name + "_front.png"))
    side = Canvas()
    frame(side, ME)
    recess(side, 2, 5, 13, 10)
    for x in range(3, 13, 3):
        side.rect(x, 7, x + 1, 8, ME if arrow_in else AMBER)
    side.save(os.path.join(BLOCK, name + "_side.png"))
    back = Canvas()
    frame(back, ME)
    recess(back, 3, 4, 12, 10)
    port(back, 6, 6)
    back.save(os.path.join(BLOCK, name + "_back.png"))


CELL_COLORS = {"1k": hexc("e8e8e8"), "4k": hexc("c86ad8"), "16k": hexc("6ad8e8"), "64k": hexc("e8c86a")}


def me_items():
    for tier, col in CELL_COLORS.items():
        # storage component: a small chip with the tier colour
        c = Canvas(fill=CLEAR)
        c.rect(4, 4, 11, 11, hexc("2f6a3a"))
        c.rect(5, 5, 10, 10, hexc("1d3a22"))
        c.rect(6, 6, 9, 9, col)
        c.px(6, 6, W)
        for k in (5, 7, 9):
            c.px(k, 3, G)
            c.px(k, 12, G)
            c.px(3, k, G)
            c.px(12, k, G)
        c.save(os.path.join(ITEM, "storage_component_" + tier + ".png"))
        # storage cell: a cartridge with a window and the tier stripe
        c = Canvas(fill=CLEAR)
        c.rect(3, 2, 12, 13, M)
        c.rect(3, 2, 12, 2, L)
        c.rect(3, 2, 3, 13, L)
        c.rect(4, 13, 12, 13, K)
        c.rect(12, 3, 12, 13, K)
        c.rect(5, 4, 10, 8, SCREEN)
        c.rect(6, 5, 9, 7, col)
        c.px(6, 5, W)
        c.rect(5, 10, 10, 11, col)
        c.rect(6, 14, 9, 14, G)
        c.save(os.path.join(ITEM, "storage_cell_" + tier + ".png"))


def me_all():
    me_top()
    me_controller()
    me_drive()
    me_terminal("me_terminal", False)
    me_terminal("me_crafting_terminal", True)
    me_bus("me_import_bus", True)
    me_bus("me_export_bus", False)
    me_items()


# ---------------------------------------------------------------------------------------------------- ME autocrafting (0.15, ME-2)

CPU_COLORS = {"1k": hexc("e8e8e8"), "4k": hexc("c86ad8"), "16k": hexc("6ad8e8"), "64k": hexc("e8c86a")}


def me_pattern_provider():
    front = Canvas()
    frame(front, ME)
    recess(front, 2, 2, 13, 13)
    # a 3x3 grid of pattern cards
    for gy in range(3):
        for gx in range(3):
            x, y = 3 + gx * 4, 3 + gy * 4
            front.rect(x, y, x + 2, y + 2, ME_D)
            front.px(x + 1, y + 1, ME_HI)
    front.save(os.path.join(BLOCK, "me_pattern_provider_front.png"))
    side = Canvas()
    frame(side, ME)
    recess(side, 3, 3, 12, 12)
    for y in (5, 8, 11):
        side.rect(5, y - 1, 10, y - 1, ME_D)
    side.px(7, 6, ME)
    side.px(8, 9, ME)
    side.save(os.path.join(BLOCK, "me_pattern_provider_side.png"))
    back = Canvas()
    frame(back, ME)
    recess(back, 3, 4, 12, 10)
    port(back, 6, 6)
    back.save(os.path.join(BLOCK, "me_pattern_provider_back.png"))


def me_assembler():
    n = 6
    c = Canvas(n)
    for f in range(n):
        c.at(f)
        frame(c, ME)
        recess(c, 2, 2, 13, 13, SCREEN)
        # a rotating arm over a small work plate
        c.rect(5, 9, 10, 11, hexc("8a6a3a"))
        c.rect(6, 9, 9, 9, hexc("c8a060"))
        arm = [(7, 4), (9, 5), (10, 7), (9, 8), (6, 8), (5, 6)][f]
        c.rect(7, 6, 8, 7, M)
        c.rect(arm[0], arm[1], arm[0] + 1, arm[1], ME_HI)
        c.px(12, 3, GREEN if f % 2 == 0 else GREEN_D)
    c.save(os.path.join(BLOCK, "me_assembler_side.png"), frametime=4)


def me_crafting_cpu(tier, col):
    n = 4
    c = Canvas(n)
    for f in range(n):
        c.at(f)
        frame(c, ME)
        recess(c, 3, 3, 12, 12)
        c.rect(5, 5, 10, 10, hexc("2f6a3a"))
        c.rect(6, 6, 9, 9, col)
        c.px(6 + f % 4, 6, W)
        for k in (5, 7, 9):
            c.px(k, 4, G)
            c.px(k, 11, G)
            c.px(4, k, G)
            c.px(11, k, G)
        c.rect(2, 14, 5, 14, col)
    c.save(os.path.join(BLOCK, "me_crafting_cpu_" + tier + "_side.png"), frametime=6)


def me_pattern_items():
    for name, lit in (("blank_pattern", False), ("pattern", True)):
        c = Canvas(fill=CLEAR)
        c.rect(3, 2, 12, 13, hexc("2a3540"))
        c.rect(3, 2, 12, 2, ME_D)
        c.rect(3, 13, 12, 13, K)
        c.rect(4, 3, 11, 12, hexc("34505a"))
        for gy in range(3):
            for gx in range(3):
                x, y = 5 + gx * 2, 5 + gy * 2
                c.px(x, y, (ME_HI if (gx + gy) % 2 == 0 else ME) if lit else ME_D)
        c.rect(5, 11, 10, 11, G if lit else D)
        c.save(os.path.join(ITEM, name + ".png"))


def me_craft_all():
    me_pattern_provider()
    me_assembler()
    for tier, col in CPU_COLORS.items():
        me_crafting_cpu(tier, col)
    me_pattern_items()


# ---------------------------------------------------------------------------------------------------- 0.16 models
#
# Textures for the custom-geometry block models of gen_assets.py. Models use vanilla auto-UV (the face's own position
# in the block), so a "part" texture is drawn where its face sits: for a north face at x1..x2 / y1..y2 that is
# u = 16-x2 .. 16-x1, v = 16-y2 .. 16-y1 (as seen from the front); for an up face u = x, v = z. Materials ("m_*") are
# position-independent and can go on any face.

GR = hexc("3d414c")       # graphite plastic
GR_D = hexc("2b2e37")
GR_L = hexc("525766")
GR_HL = hexc("6a7080")
LG = hexc("c4c9d0")       # light grey plastic
LG_D = hexc("9aa1ab")
LG_L = hexc("e1e5ea")
WH = hexc("e8eaec")
MET = hexc("8b939f")
MET_D = hexc("6a717c")
MET_L = hexc("b4bcc6")
RUB = hexc("1e1f25")
CU = hexc("c47a45")
CU_D = hexc("8f5530")
CU_L = hexc("e8a070")
LED_OFF = hexc("2a3a2e")


def noise(c, base, amount=0.05, seed=1):
    rnd = random.Random(seed)
    for y in range(16):
        for x in range(16):
            c.px(x, y, shade(base, 1.0 + (rnd.random() - 0.5) * amount))


def save(c, name, **kw):
    c.save(os.path.join(BLOCK, name + ".png"), **kw)


def materials():
    for name, base, amt in (("m_graphite", GR, 0.06), ("m_graphite_dark", GR_D, 0.06), ("m_light", LG, 0.04),
                            ("m_white", WH, 0.03), ("m_rubber", RUB, 0.08), ("m_casing", M, 0.05)):
        c = Canvas()
        noise(c, base, amt, seed=len(name))
        save(c, name)
    # brushed metal
    c = Canvas()
    rnd = random.Random(5)
    for y in range(16):
        k = 1.0 + (rnd.random() - 0.5) * 0.14
        for x in range(16):
            c.px(x, y, shade(MET, k + (rnd.random() - 0.5) * 0.04))
    save(c, "m_metal")
    # copper
    c = Canvas()
    noise(c, CU, 0.08, seed=9)
    for i in range(16):
        c.px(i, (i * 5) % 16, CU_L)
        c.px((i * 7) % 16, i, CU_D)
    save(c, "m_copper")
    # vented casing: slots every 3 px
    c = Canvas()
    noise(c, GR, 0.05, seed=3)
    for y in range(1, 16, 3):
        c.rect(0, y, 15, y, GR_D)
        c.rect(0, y + 1, 15, y + 1, GR_L)
    save(c, "m_vent")
    # perforated side panel (tower sides)
    c = Canvas()
    noise(c, GR, 0.05, seed=4)
    for y in range(1, 16, 2):
        for x in range((y // 2) % 2, 16, 2):
            c.px(x, y, GR_D)
    save(c, "m_perforated")
    # LEDs and glows
    for name, col, hi in (("m_led_green", GREEN, hexc("c8ffb8")), ("m_led_amber", AMBER, hexc("ffe0a0")),
                          ("m_led_red", RED, hexc("ffb0a0")), ("m_led_blue", BLUE, hexc("d8f0ff")),
                          ("m_led_off", LED_OFF, hexc("3e5444")), ("m_glow_me", ME, ME_HI)):
        c = Canvas(fill=col)
        for y in range(16):
            for x in range(16):
                if (x + y) % 5 == 0:
                    c.px(x, y, hi)
        save(c, name)
    # wood (activator head edges)
    c = Canvas()
    noise(c, hexc("9c7a48"), 0.06, seed=11)
    for y in (3, 8, 13):
        c.rect(0, y, 15, y, hexc("8a6a3c"))
    save(c, "m_wood")
    # redstone crystal
    c = Canvas(fill=hexc("b01818"))
    rnd = random.Random(2)
    for y in range(16):
        for x in range(16):
            r = rnd.random()
            c.px(x, y, hexc("ff4a3a") if r < 0.2 else hexc("e02020") if r < 0.6 else hexc("901010"))
    for (x, y) in ((3, 2), (9, 6), (5, 11), (12, 13)):
        c.px(x, y, hexc("ffc0b0"))
    save(c, "m_redstone")
    # PIR lens: faceted cream
    c = Canvas(fill=hexc("ece6d0"))
    for y in range(16):
        for x in range(16):
            if x % 5 == 0 or y % 5 == 0:
                c.px(x, y, hexc("d2cab0"))
    for (x, y) in ((1, 1), (4, 4), (7, 1), (10, 7)):
        c.px(x, y, W)
    save(c, "m_lens")
    # yellow photodiode glass
    c = Canvas(fill=hexc("f2d23a"))
    for y in range(16):
        for x in range(16):
            if (x * 3 + y) % 7 == 0:
                c.px(x, y, hexc("fff0a0"))
            elif (x + y * 2) % 9 == 0:
                c.px(x, y, hexc("c8a020"))
    save(c, "m_glass_yellow")
    # microphone grille
    c = Canvas(fill=hexc("8a96a8"))
    for y in range(16):
        for x in range(16):
            if (x + y) % 2 == 0:
                c.px(x, y, hexc("3a404c"))
    save(c, "m_grille")
    # dark screen glass
    c = Canvas()
    noise(c, SCREEN, 0.05, seed=12)
    save(c, "m_screen")


def panel_edges(c, u0, v0, u1, v1, light=GR_L, dark=GR_D):
    """Bevel of a face region: light top edge, dark bottom edge."""
    c.rect(u0, v0, u1, v0, light)
    c.rect(u0, v1, u1, v1, dark)


def rj45(c, u, v, w=2, h=2, pin=G):
    c.rect(u, v, u + w - 1, v + h - 1, K)
    c.px(u + w // 2, v + h - 1, pin)


def access_point_parts():
    # front: body x 3..13, y 0..3 -> u 3..12, v 13..15
    n = 4
    c = Canvas(n)
    for f in range(n):
        c.at(f)
        noise(c, LG, 0.04, seed=21)
        panel_edges(c, 3, 13, 12, 15, LG_L, LG_D)
        c.rect(3, 14, 12, 14, LG)
        cols = [BLUE if f != 3 else hexc("3a5a80"), GREEN, GREEN if f % 2 == 0 else GREEN_D, AMBER if f == 1 else AMBER_D]
        for i, u in enumerate((5, 7, 9, 11)):
            c.px(u, 14, cols[i])
        c.px(4, 14, hexc("8a909a"))
    save(c, "access_point_front", frametime=6)
    # top: u = x 3..12, v = z 4..10
    t = Canvas()
    noise(t, LG, 0.04, seed=22)
    for z in (5, 7):
        t.rect(5, z, 11, z, LG_D)
    t.rect(4, 9, 5, 9, hexc("5fc8d8"))   # brand stripe
    t.px(11, 9, W)
    t.rect(3, 4, 12, 4, LG_L)
    save(t, "access_point_top")


def router_parts():
    # front: body x 1..15, y 1..7 -> u 1..14, v 9..14
    n = 6
    rnd = random.Random(17)
    c = Canvas(n)
    for f in range(n):
        c.at(f)
        noise(c, GR, 0.05, seed=31)
        panel_edges(c, 1, 9, 14, 14)
        c.rect(2, 10, 13, 13, GR_D)
        # four RJ45 ports (Gi0/0..3), activity LEDs above
        for i, u in enumerate((3, 5, 7, 9)):
            c.rect(u, 12, u, 13, K)
            c.px(u, 13, G)
            on = rnd.random() > 0.35
            c.px(u, 11, (GREEN if on else GREEN_D))
        # console port (blue) and power
        c.rect(11, 12, 12, 13, hexc("2a4a78"))
        c.px(11, 12, BLUE)
        c.px(13, 11, GREEN)
        c.px(13, 13, AMBER if f % 3 == 0 else AMBER_D)
    save(c, "router_front", frametime=4)
    t = Canvas()
    noise(t, GR, 0.05, seed=32)
    for z in range(4, 13, 2):
        t.rect(3, z, 12, z, GR_D)
    t.rect(1, 2, 14, 2, GR_L)
    t.rect(2, 12, 4, 12, hexc("e07a3a"))  # brand label
    save(t, "router_top")
    b = Canvas()
    noise(b, GR, 0.05, seed=33)
    for u in (3, 6, 9):
        b.rect(u, 10, u + 1, 12, K)
        b.px(u, 12, G)
    b.rect(12, 10, 13, 12, hexc("202020"))   # power socket
    b.px(12, 11, MET)
    save(b, "router_back")


def switch_parts():
    # front: body x 0..16, y 1..5 -> u 0..15, v 11..14
    n = 8
    rnd = random.Random(7)
    pattern = [[rnd.random() for _ in range(6)] for _ in range(n)]
    c = Canvas(n)
    for f in range(n):
        c.at(f)
        noise(c, GR, 0.05, seed=41)
        panel_edges(c, 0, 11, 15, 14)
        for i, u in enumerate((1, 3, 5, 7, 9, 11)):
            p = pattern[f][i]
            c.px(u, 12, (GREEN if p > 0.55 else AMBER) if p > 0.3 else GREEN_D)
            c.rect(u, 13, u + 1, 13, K)
            c.px(u + 1, 12, hexc("4fb3a9") if i % 2 == 0 else GR_L)
        c.px(14, 12, GREEN if f % 2 == 0 else GREEN_D)  # power / sys
        c.px(13, 13, BLUE_D)
    save(c, "switch_front", frametime=3)
    t = Canvas()
    noise(t, GR, 0.05, seed=42)
    for z in (5, 7, 9):
        t.rect(2, z, 13, z, GR_D)
    t.rect(1, 11, 4, 11, hexc("4fb3a9"))
    save(t, "switch_top")
    b = Canvas()
    noise(b, GR, 0.05, seed=43)
    b.rect(2, 12, 3, 13, hexc("202020"))
    for u in range(6, 14, 2):
        b.px(u, 12, GR_D)
        b.px(u, 13, GR_D)
    save(b, "switch_back")


def repeater_parts():
    # front: body x 4..12, y 1..5 -> u 4..11, v 11..14
    n = 6
    c = Canvas(n)
    for f in range(n):
        c.at(f)
        noise(c, LG, 0.04, seed=51)
        panel_edges(c, 4, 11, 11, 14, LG_L, LG_D)
        cols = [BLUE if f >= k and f < k + 3 else hexc("8aa0b8") for k in (0, 1, 2)]
        c.px(7, 12, cols[0])
        c.px(8, 12, cols[0])
        c.px(6, 12, cols[1])
        c.px(9, 12, cols[1])
        c.px(5, 12, cols[2])
        c.px(10, 12, cols[2])
        c.px(10, 13, GREEN if f % 2 == 0 else GREEN_D)
    save(c, "repeater_front", frametime=5)
    t = Canvas()
    noise(t, LG, 0.04, seed=52)
    for (u, v) in ((6, 6), (9, 6), (6, 9), (9, 9)):
        t.px(u, v, LG_D)
    t.rect(6, 5, 9, 5, hexc("5fc8d8"))
    t.rect(6, 10, 9, 10, hexc("5fc8d8"))
    save(t, "repeater_top")


def server_parts():
    # tower body x 3..13, y 1..15, z 2..15; door north face u 3..12, v 1..14
    t = Canvas()
    noise(t, GR, 0.05, seed=61)
    for z in range(4, 14, 2):
        t.rect(5, z, 10, z, GR_D)
    save(t, "server_top")
    b = Canvas()
    noise(b, GR, 0.05, seed=62)
    # fan (u 4..11, v 2..9) and a port block
    for v in range(2, 10):
        for u in range(4, 12):
            d = (u - 7.5) ** 2 + (v - 5.5) ** 2
            if d <= 14:
                b.px(u, v, K if (u + v) % 2 == 0 else GR_D)
    b.px(7, 5, MET)
    b.px(8, 6, MET)
    for u in (5, 8):
        b.rect(u, 11, u + 1, 12, K)
        b.px(u, 12, G)
    b.rect(10, 11, 11, 13, hexc("202020"))
    save(b, "server_back")
    for name, accent in (("dhcp_server", hexc("f2a83a")), ("dns_server", BLUE)):
        d = Canvas()
        noise(d, GR, 0.05, seed=63)
        c = d
        c.rect(3, 1, 12, 1, GR_HL)
        c.rect(3, 1, 3, 14, GR_L)
        c.rect(12, 2, 12, 14, GR_D)
        c.rect(4, 14, 12, 14, GR_D)
        # label strip and a small status window
        c.rect(5, 3, 10, 3, accent)
        c.rect(5, 4, 10, 4, shade(accent, 0.55))
        # mesh
        for v in range(6, 13):
            for u in range(5, 11):
                if (u + v) % 2 == 0:
                    c.px(u, v, GR_D)
        c.px(11, 3, GREEN)
        save(d, name + "_door")


def me_rack_parts():
    side = Canvas()
    noise(side, M, 0.05, seed=71)
    side.rect(0, 0, 15, 0, L)
    side.rect(0, 15, 15, 15, K)
    side.rect(0, 1, 15, 1, ME_D)
    side.rect(0, 14, 15, 14, ME_D)
    for x in range(3, 14, 3):
        side.rect(x, 4, x, 11, D)
        side.rect(x + 1, 4, x + 1, 11, hexc("7a8296"))
    save(side, "me_rack_side")
    back = Canvas()
    frame(back, ME)
    recess(back, 3, 3, 12, 9)
    for u in (4, 7, 10):
        port(back, u, 5)
    back.rect(5, 11, 10, 12, D)
    save(back, "me_rack_back")
    # controller door: dark panel with a glowing vertical slit (pulses)
    n = 8
    c = Canvas(n)
    for f in range(n):
        c.at(f)
        noise(c, GR, 0.05, seed=72)
        c.rect(1, 1, 14, 1, GR_HL)
        c.rect(1, 1, 1, 14, GR_L)
        c.rect(14, 2, 14, 14, GR_D)
        c.rect(2, 14, 14, 14, GR_D)
        glow = [ME_D, ME, ME_HI, ME, ME_D, ME_D, ME, ME_D][f]
        c.rect(7, 3, 8, 12, ME_D)
        c.rect(7, 4, 8, 11, glow)
        c.rect(4, 3, 5, 3, ME)
        c.rect(10, 12, 11, 12, G)
        c.px(3, 8, MET_L)
        c.px(3, 9, MET)
    save(c, "me_controller_door", frametime=5, interpolate=True)
    for tier, col in CPU_COLORS.items():
        d = Canvas(4)
        for f in range(4):
            d.at(f)
            noise(d, GR, 0.05, seed=73)
            d.rect(1, 1, 14, 1, GR_HL)
            d.rect(1, 1, 1, 14, GR_L)
            d.rect(14, 2, 14, 14, GR_D)
            d.rect(2, 14, 14, 14, GR_D)
            d.rect(10, 2, 11, 13, col)
            d.rect(10, 2, 10, 13, shade(col, 1.15))
            d.rect(11, 2, 11, 13, shade(col, 0.75))
            for i in range(4):
                d.px(4 + i, 4, GREEN if (i + f) % 4 != 0 else GREEN_D)
            for v in (7, 9, 11):
                d.rect(4, v, 7, v, GR_D)
            d.px(3, 8, MET_L)
            d.px(3, 9, MET)
        save(d, "me_crafting_cpu_" + tier + "_door", frametime=6)
        s = Canvas()
        noise(s, M, 0.05, seed=74)
        s.rect(0, 0, 15, 0, L)
        s.rect(0, 15, 15, 15, K)
        s.rect(0, 2, 15, 3, col)
        s.rect(0, 3, 15, 3, shade(col, 0.7))
        for x in range(3, 14, 3):
            s.rect(x, 6, x, 12, D)
        save(s, "me_crafting_cpu_" + tier + "_rack")


def me_drive_parts():
    # bays: 2 x 5, rows v = 1 + 3r (2 px), columns u 2..7 / 9..14; MeDriveRenderer puts the LEDs at u 6 / 13, v 1 + 3r
    c = Canvas()
    c.rect(0, 0, 15, 15, D)
    c.rect(0, 0, 15, 0, K)
    for r in range(5):
        v = 1 + 3 * r
        for u0 in (2, 9):
            c.rect(u0, v, u0 + 5, v + 1, K)
            c.rect(u0, v + 1, u0 + 5, v + 1, P)
            c.px(u0 + 4, v, hexc("2a2a2a"))
        c.rect(1, v + 2, 14, v + 2, hexc("3a3346"))
    save(c, "me_drive_bays")
    # door: a frame (cutout), the bays show through
    d = Canvas(fill=CLEAR)
    d.rect(0, 0, 15, 0, MET_L)
    d.rect(0, 0, 0, 15, MET_L)
    d.rect(15, 0, 15, 15, MET_D)
    d.rect(0, 15, 15, 15, MET_D)
    for (x, y) in ((0, 0), (15, 0), (0, 15), (15, 15)):
        d.px(x, y, G)
    d.px(0, 7, ME)
    d.px(0, 8, ME)
    save(d, "me_drive_door")


def terminal_parts():
    # small keyboard shelf (up face x 3..12, z 9..11)
    t = Canvas()
    noise(t, GR, 0.05, seed=81)
    for z in (9, 10, 11):
        for x in range(4, 12):
            if (x + z) % 2 == 0:
                t.px(x, z, LG_D)
    save(t, "terminal_keys")
    # crafting pad: north face x 5..11, y 2..7 -> u 5..10, v 9..13
    g = Canvas()
    noise(g, hexc("6a5030"), 0.05, seed=82)
    g.rect(5, 9, 10, 9, hexc("8a6a3a"))
    for gy in range(3):
        for gx in range(3):
            g.rect(5 + gx * 2, 10 + gy, 5 + gx * 2, 10 + gy, hexc("c8a060"))
    g.rect(5, 13, 10, 13, hexc("4a3820"))
    save(g, "me_crafting_pad")
    # its top (x 4..11, z 9..11): a 3x3 crafting grid seen from above
    gt = Canvas()
    noise(gt, hexc("6a5030"), 0.05, seed=84)
    for gz in range(3):
        for gx in range(3):
            gt.rect(5 + gx * 2, 9 + gz, 5 + gx * 2, 9 + gz, hexc("c8a060"))
    save(gt, "me_crafting_pad_top")


def terminal_screen():
    # wall screen: case x 1..15, y 1..15 -> u 1..14, v 1..14; four storage tiles and a status line, one tile blinks
    n = 4
    c = Canvas(n)
    for f in range(n):
        c.at(f)
        noise(c, GR, 0.05, seed=83)
        c.rect(1, 1, 14, 1, GR_HL)
        c.rect(1, 14, 14, 14, GR_D)
        c.rect(2, 2, 13, 11, SCREEN)
        for i, (u, v) in enumerate(((3, 3), (8, 3), (3, 7), (8, 7))):
            lit = i != f
            c.rect(u, v, u + 3, v + 2, hexc("8a5a2a") if lit else hexc("4a3a2a"))
            c.rect(u, v + 1, u + 3, v + 1, hexc("5a3a1a"))
            c.px(u + 1, v + 1, G2 if lit else G)
            c.px(u + 3, v + 2, GREEN if lit else AMBER)
        c.rect(3, 12, 6, 12, hexc("4fb3a9"))
        c.px(12, 12, GREEN if f % 2 == 0 else GREEN_D)
        c.px(10, 12, BLUE_D)
    save(c, "terminal_screen", frametime=12)


def pc_parts():
    k = Canvas()
    noise(k, GR, 0.05, seed=91)
    # keyboard: up face x 4..13, z 2..6
    for z in (3, 4, 5):
        for x in range(5, 13):
            k.px(x, z, LG if (x + z) % 2 == 0 else LG_D)
    k.rect(7, 6, 10, 6, LG_D)  # space bar row
    save(k, "pc_keyboard")
    b = Canvas()
    noise(b, GR, 0.05, seed=92)
    for v in range(3, 9, 2):
        b.rect(3, v, 12, v, GR_D)
    b.rect(7, 10, 8, 11, K)
    save(b, "pc_back")


def port_back():
    c = Canvas()
    noise(c, GR, 0.05, seed=101)
    c.rect(5, 5, 10, 10, CU_D)
    c.rect(6, 6, 9, 9, K)
    c.rect(6, 9, 9, 9, D)
    c.px(7, 6, G)
    c.px(8, 6, G)
    c.px(5, 5, CU_L)
    save(c, "port_back")


def relay_parts():
    # housing x 3..13, y 1..7 -> front u 3..12, v 9..14
    c = Canvas()
    noise(c, hexc("3a2a2e"), 0.05, seed=111)
    c.rect(3, 9, 12, 9, hexc("6a4a50"))
    c.rect(4, 10, 11, 13, hexc("241a1c"))
    c.rect(5, 11, 8, 13, hexc("b46a3a"))
    for v in (11, 13):
        c.rect(5, v, 8, v, hexc("d8925a"))
    c.rect(9, 11, 10, 11, MET_L)
    c.rect(10, 12, 10, 13, MET)
    save(c, "relay_front")
    t = Canvas()
    noise(t, hexc("3a2a2e"), 0.05, seed=112)
    t.rect(4, 5, 11, 5, hexc("6a4a50"))
    t.rect(4, 9, 7, 9, RED)
    t.px(10, 9, W)
    save(t, "relay_top")


def assembler_parts():
    base = Canvas()
    noise(base, M, 0.05, seed=121)
    base.rect(0, 13, 15, 13, L)
    base.rect(0, 15, 15, 15, K)
    base.rect(5, 14, 10, 14, ME)
    base.px(2, 14, G)
    base.px(13, 14, G)
    save(base, "me_assembler_base")
    bed = Canvas()
    noise(bed, D, 0.05, seed=122)
    for i in (2, 13):
        bed.rect(i, 2, i, 13, P)
        bed.rect(2, i, 13, i, P)
    for (x, y) in ((1, 1), (14, 1), (1, 14), (14, 14)):
        bed.px(x, y, ME)
    save(bed, "me_assembler_bed")
    grid = Canvas()
    noise(grid, hexc("6a5030"), 0.05, seed=123)
    # 3x3 cells over x/z 4..11
    for gz in range(3):
        for gx in range(3):
            x, z = 4 + gx * 3, 4 + gz * 3
            grid.rect(x, z, x + 1, z + 1, hexc("c8a060"))
            grid.px(x, z, hexc("e0c080"))
    save(grid, "me_assembler_grid")
    top = Canvas()
    noise(top, M, 0.05, seed=124)
    top.rect(0, 0, 15, 0, L)
    top.rect(0, 2, 15, 2, K)
    top.rect(4, 6, 11, 9, D)
    top.rect(5, 7, 10, 8, ME_D)
    save(top, "me_assembler_top")


def sensor_parts():
    # smoke cap: up face x 5..10, z 5..10
    s = Canvas()
    noise(s, WH, 0.03, seed=131)
    for (x, z) in ((5, 5), (10, 5), (5, 10), (10, 10)):
        s.px(x, z, hexc("cfcfca"))
    s.rect(6, 6, 9, 9, hexc("d8d8d4"))
    for (x, z) in ((6, 7), (9, 8), (7, 6), (8, 9)):
        s.px(x, z, hexc("9a9a96"))
    s.px(9, 6, RED)
    save(s, "smoke_sensor_cap")
    # rain funnel opening: up face x 4..11, z 4..11
    r = Canvas()
    noise(r, LG, 0.04, seed=132)
    r.rect(5, 5, 10, 10, hexc("4a5266"))
    r.rect(6, 6, 9, 9, hexc("3a4256"))
    r.rect(7, 7, 8, 8, BLUE_D)
    r.px(7, 7, BLUE)
    save(r, "rain_sensor_funnel")
    # rain gauge body: sides y 1..5 -> v 11..14, a blue water column with ticks
    rb = Canvas()
    noise(rb, LG, 0.04, seed=133)
    rb.rect(7, 12, 8, 14, BLUE_D)
    rb.px(7, 12, BLUE)
    for v in (11, 13):
        rb.px(6, v, LG_D)
        rb.px(9, v, LG_D)
    save(rb, "rain_sensor_body")
    # player eye: up face x 6..9, z 6..9
    e = Canvas()
    noise(e, GR_D, 0.05, seed=134)
    e.rect(6, 6, 9, 9, W)
    e.rect(7, 6, 8, 9, hexc("5ab04a"))
    e.rect(6, 7, 9, 8, hexc("5ab04a"))
    e.px(7, 7, K)
    e.px(8, 8, hexc("2f6a2a"))
    e.px(8, 7, hexc("1a3a1a"))
    e.px(7, 8, hexc("1a3a1a"))
    save(e, "player_sensor_lens")
    # redstone socket: up face x 4..11, z 4..11
    rs = Canvas()
    noise(rs, GR, 0.05, seed=135)
    rs.rect(5, 5, 10, 10, hexc("5a1010"))
    rs.rect(6, 6, 9, 9, hexc("2a0a0a"))
    for (x, z) in ((4, 7), (4, 8), (11, 7), (11, 8), (7, 4), (8, 4), (7, 11), (8, 11)):
        rs.px(x, z, hexc("8a1010"))
    save(rs, "redstone_sensor_socket")
    # thermometer tube: sides y 4..12 -> v 4..11; red column in the lower part
    tt = Canvas()
    tt.rect(0, 0, 15, 15, hexc("d8e4ee"))
    tt.rect(0, 0, 15, 4, hexc("e8f0f6"))
    tt.rect(0, 7, 15, 11, RED)
    tt.rect(0, 7, 15, 7, hexc("ff8a6a"))
    for v in (5, 7, 9):
        tt.px(7, v, hexc("8a96a8"))
    save(tt, "temperature_sensor_tube")
    # water sensor housing top: a drop (x 5..10, z 5..10)
    w = Canvas()
    noise(w, hexc("3a6ae0"), 0.05, seed=136)
    w.rect(7, 6, 8, 6, hexc("c8e0ff"))
    w.rect(6, 7, 9, 9, hexc("c8e0ff"))
    w.rect(7, 10, 8, 10, hexc("a0c0f0"))
    w.px(7, 8, BLUE)
    save(w, "water_sensor_top")
    # generic sensor sides: light plastic with a status LED and the type colour band (y 0..2 -> v 14..15)
    for sid, col in SENSOR_LABEL.items():
        c = Canvas()
        noise(c, GR, 0.05, seed=137)
        c.rect(0, 14, 15, 14, col)
        c.rect(0, 15, 15, 15, GR_D)
        c.rect(0, 13, 15, 13, GR_L)
        save(c, sid + "_base")


# full-cube faces of the 0.14 / 0.15 boxes that the 0.16 models no longer use (still drawn above, then removed)
OBSOLETE = ["access_point_side", "activator_back", "light_sensor_side", "light_sensor_top", "me_assembler_side",
            "me_drive_front", "me_drive_side", "me_export_bus_back", "me_export_bus_side", "me_import_bus_back",
            "me_import_bus_side", "me_pattern_provider_back", "motion_sensor_base", "motion_sensor_side", "pc_top",
            "player_sensor_side", "rack_top", "rain_sensor_side", "rain_sensor_top", "redstone_sensor_side",
            "relay_side", "repeater_side", "router_side", "sensor_top", "smoke_sensor_base", "smoke_sensor_bottom",
            "smoke_sensor_side", "sound_sensor_side", "storage_interface_back", "switch_side",
            "temperature_sensor_side", "terminal_side", "terminal_top", "water_sensor_side",
            "m_led_amber", "m_led_blue", "m_led_green", "m_led_off"]


def prune():
    for n in OBSOLETE:
        for ext in (".png", ".png.mcmeta"):
            p = os.path.join(BLOCK, n + ext)
            if os.path.exists(p):
                os.remove(p)


def cabinet_parts():
    """Server cabinet: shell, patch panel, mesh door, jack and the rack units of the four device kinds."""
    c = Canvas()
    noise(c, GR, 0.05, seed=171)
    c.rect(0, 0, 15, 0, GR_HL)
    c.rect(0, 15, 15, 15, GR_D)
    c.rect(0, 1, 0, 14, GR_L)
    c.rect(15, 1, 15, 14, GR_D)
    for y in range(3, 13, 2):
        c.rect(4, y, 11, y, GR_D)
    save(c, "cabinet_side")
    c = Canvas()
    noise(c, GR, 0.05, seed=172)
    c.rect(0, 0, 15, 0, GR_HL)
    c.rect(0, 15, 15, 15, GR_D)
    for x, y in ((1, 1), (14, 1), (1, 14), (14, 14)):
        c.px(x, y, G)
    save(c, "cabinet_top")
    c = Canvas()
    noise(c, GR_D, 0.06, seed=173)
    save(c, "cabinet_inside")
    # patch panel: a separator under every shelf row, a screw at each end of a row
    c = Canvas()
    noise(c, GR, 0.04, seed=174)
    for y in (4, 7, 10, 13):
        c.rect(1, y, 14, y, GR_D)
        c.rect(1, y + 1, 14, y + 1, GR_L)
    for y in (2, 5, 8, 11):
        c.px(0, y, G)
        c.px(15, y, G)
    save(c, "cabinet_back")
    # mesh door: frame plus a perforated sheet you can see through
    c = Canvas(fill=CLEAR)
    for y in range(16):
        for x in range(16):
            if x % 5 == 0 or y % 5 == 0:
                c.px(x, y, GR_D)
    c.rect(0, 0, 15, 0, GR_HL)
    c.rect(0, 1, 0, 15, GR_L)
    c.rect(15, 1, 15, 15, GR_D)
    c.rect(1, 15, 15, 15, GR_D)
    c.rect(1, 1, 1, 14, GR)
    save(c, "cabinet_door")
    # the jack, in the top left 8x8
    c = Canvas(fill=CLEAR)
    c.rect(0, 0, 7, 7, MET)
    c.rect(1, 1, 6, 6, K)
    c.rect(2, 5, 5, 6, D)
    for x in (2, 4):
        c.px(x, 1, G2)
        c.px(x, 2, G)
    save(c, "cabinet_jack")
    # rack units: the face is u 0..12, v 0..2.4 (rows 0..2)
    for n, (name, accent) in enumerate((("router", G), ("switch", hexc("4fb3a9")), ("dhcp_server", hexc("f2a83a")),
                                        ("dns_server", BLUE))):
        frames = 4
        c = Canvas(frames, fill=GR_D)
        rnd = random.Random(180 + n)
        for f in range(frames):
            c.at(f)
            c.rect(0, 0, 15, 0, GR_L)
            c.rect(0, 1, 2, 1, accent)
            c.rect(0, 2, 15, 2, GR_D)
            for x in range(4, 11):
                if name == "router" or name == "switch":
                    c.px(x, 1, K if x % 2 else (GREEN if rnd.random() > 0.3 else GREEN_D))
                else:
                    c.px(x, 1, GR if x % 2 else K)
            c.px(11, 1, GREEN if rnd.random() > 0.2 else GREEN_D)
        save(c, "cabinet_unit_" + name, frametime=5)


def models_all():
    materials()
    cabinet_parts()
    access_point_parts()
    router_parts()
    switch_parts()
    repeater_parts()
    server_parts()
    me_rack_parts()
    me_drive_parts()
    terminal_parts()
    terminal_screen()
    pc_parts()
    port_back()
    relay_parts()
    assembler_parts()
    sensor_parts()


if __name__ == "__main__":
    os.makedirs(BLOCK, exist_ok=True)
    os.makedirs(ITEM, exist_ok=True)
    switch()
    access_point()
    pc()
    storage_interface()
    relay()
    activator()
    sensors()
    cable()
    tablet()
    cable_item()
    me_all()
    me_craft_all()
    models_all()
    prune()
    print("textures written to", TEX)
