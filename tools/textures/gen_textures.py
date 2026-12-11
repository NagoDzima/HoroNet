"""Generates HoroNet 0.14 block / item textures (16x16, "network rack" style of router_side.png etc.).

Run from anywhere:  python tools/textures/gen_textures.py
Writes into src/main/resources/assets/horonet/textures/{block,item}. Existing hand-made textures
(router, dhcp_server, dns_server, repeater, terminal, scenario_controller, rack_top) are not touched.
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
    print("textures written to", TEX)
