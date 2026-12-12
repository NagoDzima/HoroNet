"""HoroNet 0.16 custom block models, described as cuboids. Used by gen_assets.py (JSON, blockstates, Java hit boxes,
Blockbench files) and preview_models.py (contact sheet).

Coordinates are model pixels (0..16). HORIZONTAL / FACING models face north (front at z = 0, seen as the texture is
drawn), ATTACH and FACE models stand on the floor (pointing up). Faces use vanilla auto-UV unless a box gives an
explicit uv.

FACE (flat network gear) and ATTACH (sensors, repeater) blocks sit on floors, walls and ceilings. The blockstate
rotates the floor model (see orientations()); a block whose plain rotation looks wrong there gets its own "wall" /
"ceiling" model, drawn facing north (on a wall the support is behind it, at z = 16) and only turned around Y.
"""

FACES = ("north", "south", "east", "west", "up", "down")


def auto_uv(face, f, t):
    x1, y1, z1 = f
    x2, y2, z2 = t
    c = lambda v: max(0.0, min(16.0, v))
    uv = {
        "down": [x1, 16 - z2, x2, 16 - z1],
        "up": [x1, z1, x2, z2],
        "north": [16 - x2, 16 - y2, 16 - x1, 16 - y1],
        "south": [x1, 16 - y2, x2, 16 - y1],
        "west": [z1, 16 - y2, z2, 16 - y1],
        "east": [16 - z2, 16 - y2, 16 - z1, 16 - y1],
    }[face]
    return [round(c(v), 4) for v in uv]


class Box:
    def __init__(self, f, t, tex, faces=None, skip=(), rot=None, uv=None, name=None):
        """tex: default texture name; faces: {face: name}; uv: {face: [u0,v0,u1,v1]}; rot: (axis, angle, origin)."""
        self.f, self.t, self.tex = list(f), list(t), tex
        self.faces = faces or {}
        self.skip = set(skip)
        self.rot = rot
        self.uv = uv or {}
        self.name = name

    def face_list(self):
        out = {}
        for fc in FACES:
            if fc in self.skip:
                continue
            out[fc] = (self.faces.get(fc, self.tex), self.uv.get(fc) or auto_uv(fc, self.f, self.t))
        return out


class Door:
    """A hinged front lid. boxes: the door (and its latch) in the CLOSED position, in the same coordinates as the body.
    pivot: (x, z) of the vertical hinge axis in model pixels (north frame, front at z = 0). The hinge sits on the door's
    outer front edge, in the middle of the door thickness, so the door never cuts through the body's side wall.
    The door swings towards -z (out of the front); sign is -1 when the door extends towards -x from the hinge."""

    def __init__(self, boxes, pivot):
        self.boxes, self.pivot = boxes, pivot
        cx = sum((b.f[0] + b.t[0]) / 2 for b in boxes) / len(boxes)
        self.sign = -1 if cx < pivot[0] else 1


class Part:
    """A sliding part (assembler arm): boxes at the rest position, moved by a renderer along `axis` by up to `travel` px."""

    def __init__(self, name, boxes, axis="x", travel=4.5):
        self.name, self.boxes, self.axis, self.travel = name, boxes, axis, travel


class Model:
    def __init__(self, block, kind, mount, boxes, hit, door=None, alt=None, ao=True, particle=None, parts=None,
                 wall=None, ceiling=None):
        """wall / ceiling: (boxes, hit) replacing the rotated floor model there (FACE / ATTACH only).
        door: Door (lid); parts: [Part] moving parts; alt: {suffix: {old texture: new texture}} extra variants.

        Model files per block: <block> = body + closed door + parts at rest (items, GUI, preview, Blockbench),
        and when something moves also <block>_body (static chunk model: the blockstate uses it for every state),
        <block>_door and <block>_<part.name> (standalone models drawn by a block entity renderer)."""
        self.block, self.kind, self.mount = block, kind, mount
        self.boxes, self.hit, self.door, self.alt = boxes, hit, door, alt or {}
        self.parts = parts or []
        self.wall, self.ceiling = wall, ceiling
        self.ao = ao
        self.particle = particle

    @property
    def lid(self):
        return self.door is not None

    def moving(self):
        """(suffix, boxes) of every animated piece."""
        out = []
        if self.door:
            out.append(("door", self.door.boxes))
        for p in self.parts:
            out.append((p.name, p.boxes))
        return out

    def full(self):
        return self.boxes + [b for _, bx in self.moving() for b in bx]

    def variants(self):
        """(model name, boxes) for every model file of this block."""
        out = [(self.block, self.full())]
        if self.moving():
            out.append((self.block + "_body", self.boxes))
            for suffix, bx in self.moving():
                out.append((f"{self.block}_{suffix}", bx))
        for suffix, own in (("_wall", self.wall), ("_ceiling", self.ceiling)):
            if own:
                out.append((self.block + suffix, own[0]))
        for suffix, remap in self.alt.items():
            bx = []
            for b in self.boxes:
                nb = Box(b.f, b.t, remap.get(b.tex, b.tex), {k: remap.get(v, v) for k, v in b.faces.items()},
                         b.skip, b.rot, b.uv, b.name)
                bx.append(nb)
            out.append((self.block + suffix, bx))
        return out


HORIZONTAL_Y = {"north": 0, "east": 90, "south": 180, "west": 270}


def orientations(m):
    """(blockstate key, model suffix, x, y, hit boxes) of every placed state of a FACE / ATTACH model.
    net/DeviceLook.java applies the same table to the hit boxes: change both together."""
    def one(key, face, d):
        yaw = HORIZONTAL_Y.get(d, 0)
        own = {"wall": m.wall, "ceiling": m.ceiling}.get(face)
        if own:
            return key, "_" + face, 0, yaw, own[1]
        x = {"floor": 0, "wall": 90, "ceiling": 180}[face]
        if m.mount == "FACE" and face == "ceiling":
            yaw = (yaw + 180) % 360  # x 180 also turns the front around: turn it back to the player
        return key, "", x, yaw, m.hit

    if m.mount == "FACE":
        return [one(f"face={face},facing={d}", face, d)
                for face in ("floor", "wall", "ceiling") for d in HORIZONTAL_Y]
    faces = {"up": "floor", "down": "ceiling"}
    return [one(f"facing={d}", faces.get(d, "wall"), d) for d in ("up", "down", *HORIZONTAL_Y)]


def moved(boxes, dx=0, dy=0, dz=0, straighten=()):
    """Translated copies that keep their texture mapping. straighten: names of boxes that lose their tilt."""
    out = []
    for b in boxes:
        d = (dx, dy, dz)
        rot = None if b.rot is None or b.name in straighten else (
            b.rot[0], b.rot[1], tuple(b.rot[2][i] + d[i] for i in range(3)))
        out.append(Box([b.f[i] + d[i] for i in range(3)], [b.t[i] + d[i] for i in range(3)], b.tex, b.faces, b.skip,
                       rot, {fc: uv for fc, (_, uv) in b.face_list().items()}, b.name))
    return out


def brackets(y, z0, drop=4):
    """Two shelf brackets under a device hung on a wall: its underside is at height y, its front at z0."""
    out = []
    for x in (3, 12):
        out.append(Box((x, y - 1, z0 + 2), (x + 1, y, 16), "m_metal", name="bracket"))
        out.append(Box((x, y - drop, 15), (x + 1, y - 1, 16), "m_metal", skip=("up",), name="bracket_plate"))
    return out


def feet(xs, zs, h=1, tex="m_rubber", w=1):
    return [Box((x, 0, z), (x + w, h, z + w), tex, skip=("down",)) for x in xs for z in zs]


def tower(name):
    body = [
        *feet((4, 11), (3, 13)),
        Box((3, 1, 2), (13, 15, 15), "m_perforated",
            faces={"north": name + "_side", "up": "server_top", "down": "m_graphite", "south": "server_back"}),
    ]
    # hinge: east edge of the door (x = 13), middle of its 1 px thickness (z = 1.5)
    door = Door([
        Box((3, 1, 1), (13, 15, 2), "m_graphite_dark", faces={"north": name + "_door"}, name="door"),
        Box((4, 6, 0), (5, 10, 1), "m_metal", skip=("south",), name="latch"),
    ], pivot=(13, 1.5))
    return body, door


def rack(inside, door, side, top="me_top", back="me_rack_back"):
    body = [Box((0, 0, 1), (16, 16, 16), side, faces={"north": inside, "up": top, "down": "me_top", "south": back})]
    # hinge: east edge of the door (x = 15), middle of its thickness (z = 0.5)
    door = Door([Box((1, 1, 0), (15, 15, 1), "m_graphite_dark", faces={"north": door}, name="door"),
                 Box((2, 7, -0.5), (3, 10, 0), "m_metal", skip=("south",), uv={f: [0, 0, 1, 3] for f in FACES},
                     name="handle")], pivot=(15, 0.5))
    return body, door


def sensor_base(sid, x0=4, x1=12, h=2):
    return Box((x0, 0, x0), (x1, h, x1), sid + "_base", faces={"up": "m_graphite", "down": "m_graphite"})


# Server cabinet: shelves and patch panel (north frame, pixels). gen_assets.py writes these numbers to
# net/cabinet/CabinetLayoutData.java (hit test, highlight and cord ends use them).
CABINET = {
    "PORT_X0": 2.5, "PORT_DX": 2.2,      # centre of device port n: X0 + DX * n
    "SHELF_Y0": 13.0, "SHELF_DY": 3.0,   # centre height of shelf n (0 = top): Y0 - DY * n
    "UPLINK_X0": 3.5, "UPLINK_DX": 3.0, "UPLINK_Y": 1.7,
    "HIT_W": 1.1, "HIT_H": 1.1,          # half size of the clickable area of a port
}
CABINET_UNITS = ("router", "switch", "dhcp_server", "dns_server")
CABLE_COLORS = ("white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray", "light_gray", "cyan",
                "purple", "blue", "brown", "green", "red", "black")


def cabinet():
    wall = {"faces": {"west": "cabinet_side", "east": "cabinet_side", "up": "cabinet_top", "down": "cabinet_top",
                      "north": "m_graphite", "south": "m_graphite"}}
    body = [
        Box((0, 0, 1), (1, 16, 16), "cabinet_inside", **wall),
        Box((15, 0, 1), (16, 16, 16), "cabinet_inside", **wall),
        Box((1, 0, 1), (15, 1, 16), "cabinet_inside", faces={"down": "cabinet_top", "north": "m_graphite",
                                                             "south": "m_graphite"}, skip=("east", "west")),
        Box((1, 15, 1), (15, 16, 16), "cabinet_inside", faces={"up": "cabinet_top", "north": "m_graphite",
                                                               "south": "m_graphite"}, skip=("east", "west")),
        Box((1, 1, 15), (15, 15, 16), "cabinet_inside", faces={"south": "cabinet_back"},
            skip=("east", "west", "up", "down")),
        *[Box((1, y, 1.5), (15, y + 0.5, 15), "m_metal", skip=("east", "west", "south"), name="shelf")
          for y in (2.5, 5.5, 8.5, 11.5)],
    ]
    # hinge: east edge of the door (x = 16), middle of its thickness (z = 0.5); the door covers the whole front
    door = Door([Box((0, 0, 0), (16, 16, 1), "m_graphite_dark", faces={"north": "cabinet_door", "south": "cabinet_door"},
                     name="door"),
                 Box((1, 7, -0.5), (2, 10, 0), "m_metal", skip=("south",), uv={f: [0, 0, 1, 3] for f in FACES},
                     name="handle")], pivot=(16, 0.5))
    return Model("cabinet", None, "HORIZONTAL", body, hit=[(0, 0, 0, 16, 16, 16)], door=door, ao=False,
                 particle="cabinet_side")


def cabinet_extras():
    """(model name, boxes) of the pieces the cabinet renderer places: rack units (at the top shelf), the jack and
    the uplink jacks (around x = 8, y = 8 on the back face)."""
    out = []
    for kind in CABINET_UNITS:
        face = "cabinet_unit_" + kind
        out.append(("cabinet_unit_" + kind, [
            Box((2, 12, 2), (14, 14.4, 13), "m_graphite", faces={"north": face, "up": "m_vent"},
                uv={"north": [0, 0, 12, 2.4]}),
            Box((1, 12.4, 2), (2, 14, 2.5), "m_metal", skip=("east", "south")),
            Box((14, 12.4, 2), (15, 14, 2.5), "m_metal", skip=("west", "south")),
        ]))
    jack = Box((7.1, 7.1, 15.9), (8.9, 8.9, 16.2), "m_graphite_dark", faces={"south": "cabinet_jack"},
               skip=("north",), uv={"south": [0, 0, 8, 8]})
    out.append(("cabinet_jack", [jack]))
    for c in CABLE_COLORS:
        out.append(("cabinet_uplink_" + c, [
            jack,
            Box((7.1, 6.2, 15.9), (8.9, 6.9, 16.15), "cable_" + c, skip=("north",)),
        ]))
    return out


def build():
    M = [cabinet()]
    # ---------------------------------------------------------------- network
    ap = [
        Box((3, 0, 4), (13, 3, 11), "m_light", faces={"north": "access_point_front", "up": "access_point_top"}),
        Box((10.5, 3, 9), (12.5, 4, 11), "m_graphite", skip=("down",)),
        Box((7, 3, 9), (9, 4, 11), "m_graphite", skip=("down",)),
        Box((3.5, 3, 9), (5.5, 4, 11), "m_graphite", skip=("down",)),
        Box((11, 4, 9.5), (12, 12, 10.5), "m_rubber", rot=("z", -22.5, (11.5, 4, 10))),
        Box((7.5, 4, 9.5), (8.5, 12, 10.5), "m_rubber", rot=("x", 22.5, (8, 4, 10)), name="mid_antenna"),
        Box((4, 4, 9.5), (5, 12, 10.5), "m_rubber", rot=("z", 22.5, (4.5, 4, 10))),
    ]
    # on a wall: hung with its back to the wall, antennas up (the middle one straight, not leaning into the wall)
    M.append(Model("access_point", "ACCESS_POINT", "FACE", ap,
                   hit=[(3, 0, 4, 13, 3, 11), (3, 3, 9, 13, 10, 13)],
                   wall=(moved(ap, dy=4, dz=5, straighten=("mid_antenna",)),
                         [(3, 4, 9, 13, 7, 16), (3, 7, 13, 13, 16, 16)])))

    router = [
        Box((1, 1, 2), (15, 7, 14), "m_vent", faces={"north": "router_front", "up": "router_top",
                                                     "south": "router_back", "down": "m_graphite"}),
        Box((0, 1, 2), (1, 7, 3), "m_metal"),
        Box((15, 1, 2), (16, 7, 3), "m_metal"),
        Box((0, 5, 1.5), (1, 6, 2), "m_copper", skip=("south",)),
        Box((15, 5, 1.5), (16, 6, 2), "m_copper", skip=("south",)),
    ]
    M.append(Model("router", "ROUTER", "FACE", [*feet((2, 13), (3, 12)), *router], hit=[(0, 0, 2, 16, 7, 14)],
                   wall=(moved(router, dy=4, dz=2) + brackets(5, 4), [(0, 5, 4, 16, 11, 16)])))

    switch = [
        Box((0, 1, 3), (16, 5, 13), "m_vent", faces={"north": "switch_front", "up": "switch_top",
                                                     "south": "switch_back", "down": "m_graphite"}),
    ]
    M.append(Model("switch", "SWITCH", "FACE", [*feet((1, 14), (4, 11)), *switch], hit=[(0, 0, 3, 16, 5, 13)],
                   wall=(moved(switch, dy=5, dz=3) + brackets(6, 6), [(0, 6, 6, 16, 10, 16)])))

    repeater = [
        Box((3, 0, 3), (13, 1, 13), "m_metal"),
        Box((4, 1, 4), (12, 5, 12), "m_light", faces={"north": "repeater_front", "up": "repeater_top"}, skip=("down",)),
        Box((7, 5, 7), (9, 6, 9), "m_graphite", skip=("down",)),
        Box((7.5, 6, 7.5), (8.5, 14, 8.5), "m_rubber", skip=("down",)),
        Box((7.25, 13, 7.25), (8.75, 14, 8.75), "m_rubber", skip=("down",)),
    ]
    # on a wall it stands on two brackets, so the antenna stays upright
    M.append(Model("repeater", "WIFI_REPEATER", "ATTACH", repeater,
                   hit=[(3, 0, 3, 13, 5, 13), (7, 5, 7, 9, 14, 9)],
                   wall=(moved(repeater, dy=2, dz=3) + brackets(2, 6, drop=2),
                         [(3, 2, 6, 13, 7, 16), (7, 7, 10, 9, 16, 12)])))

    for n, kind in (("dhcp_server", "DHCP_SERVER"), ("dns_server", "DNS_SERVER")):
        body, lid = tower(n)
        M.append(Model(n, kind, "HORIZONTAL", body, hit=[(3, 0, 1, 13, 15, 15)], door=lid))

    M.append(Model("pc", "PC", "HORIZONTAL", [
        Box((1, 5, 10), (15, 15, 12), "m_graphite", faces={"north": "pc_side", "south": "pc_back"}),
        Box((7, 1, 11), (9, 5, 12), "m_graphite_dark", skip=("down", "up")),
        Box((5, 0, 10), (11, 1, 13), "m_graphite_dark"),
        Box((4, 0, 2), (14, 1, 7), "m_graphite", faces={"up": "pc_keyboard"}),
        Box((1, 0, 3), (3, 1, 5), "m_light"),
    ], hit=[(1, 0, 10, 15, 15, 13), (1, 0, 2, 14, 1, 7)]))

    M.append(Model("terminal", "TERMINAL", "HORIZONTAL", [
        Box((1, 1, 12), (15, 15, 16), "m_graphite", faces={"north": "terminal_screen", "up": "m_vent"}),
        Box((3, 1, 9), (13, 2, 12), "m_graphite", faces={"up": "terminal_keys"}, skip=("south",)),
    ], hit=[(1, 1, 12, 15, 15, 16), (3, 1, 9, 13, 2, 12)]))

    M.append(Model("storage_interface", "STORAGE_INTERFACE", "FACING", [
        Box((1, 1, 0), (15, 15, 2), "m_copper", faces={"north": "storage_interface_front", "south": "m_graphite"}),
        Box((3, 3, 2), (13, 13, 12), "storage_interface_side", skip=("north",)),
        Box((5, 5, 12), (11, 11, 16), "m_graphite", faces={"south": "port_back"}, skip=("north",)),
    ], hit=[(1, 1, 0, 15, 15, 2), (3, 3, 2, 13, 13, 12), (5, 5, 12, 11, 11, 16)]))

    M.append(Model("scenario_controller", "SCENARIO", "HORIZONTAL", [
        Box((1, 0, 7), (15, 1, 15), "m_metal"),
        Box((2, 1, 8), (14, 15, 14), "m_graphite", faces={"north": "scenario_controller_side", "up": "m_vent"},
            skip=("down",)),
        Box((4, 1, 5), (12, 2, 8), "m_graphite_dark", faces={"up": "terminal_keys"}, skip=("down", "south")),
    ], hit=[(1, 0, 7, 15, 15, 15), (4, 0, 5, 12, 2, 8)],
        alt={"_on": {"scenario_controller_side": "scenario_controller_side_on"}}))

    # ---------------------------------------------------------------- actuators
    M.append(Model("relay", "RELAY", "FACE", [
        Box((2, 0, 2), (14, 1, 14), "m_graphite_dark"),
        Box((3, 1, 3), (13, 7, 11), "m_graphite", faces={"north": "relay_front", "up": "relay_top"}, skip=("down",)),
        Box((4, 1, 12), (6, 3, 14), "m_copper", skip=("down",)),
        Box((7, 1, 12), (9, 3, 14), "m_copper", skip=("down",)),
        Box((10, 1, 12), (12, 3, 14), "m_copper", skip=("down",)),
        Box((10, 7, 5), (12, 8, 7), "m_led_red", skip=("down",)),
    ], hit=[(2, 0, 2, 14, 8, 14)]))

    M.append(Model("activator", "ACTIVATOR", "FACING", [
        Box((1, 1, 0), (15, 15, 3), "m_wood", faces={"north": "activator_front", "south": "m_wood"}),
        Box((6, 6, 3), (10, 10, 6), "m_metal", skip=("north", "south")),
        Box((2, 2, 6), (14, 14, 16), "activator_side", faces={"south": "port_back", "north": "m_graphite"}),
    ], hit=[(1, 1, 0, 15, 15, 3), (6, 6, 3, 10, 10, 6), (2, 2, 6, 14, 14, 16)]))

    # ---------------------------------------------------------------- sensors (on the floor, pointing up)
    S = []
    S.append(("smoke_sensor", [
        Box((4, 0, 3), (12, 2, 13), "m_white"), Box((3, 0, 4), (13, 2, 12), "m_white"),
        Box((5, 2, 5), (11, 3, 11), "m_white", faces={"up": "smoke_sensor_cap"}, skip=("down",)),
    ], [(3, 0, 3, 13, 3, 13)]))
    S.append(("motion_sensor", [
        Box((4, 0, 4), (12, 2, 12), "m_white"),
        Box((5, 2, 5), (11, 4, 11), "m_white", skip=("down",)),
        Box((6, 4, 6), (10, 6, 10), "m_lens", skip=("down",)),
        Box((7, 6, 7), (9, 7, 9), "m_lens", skip=("down",)),
        Box((10, 2, 4), (11, 3, 5), "m_led_red", skip=("down",)),
    ], [(4, 0, 4, 12, 7, 12)]))
    S.append(("rain_sensor", [
        sensor_base("rain_sensor", 5, 11, 1),
        Box((6, 1, 6), (10, 5, 10), "rain_sensor_body", skip=("down", "up")),
        Box((5, 5, 5), (11, 6, 11), "m_light", skip=("up",)),
        Box((4, 6, 4), (12, 8, 12), "m_light", faces={"up": "rain_sensor_funnel"}),
    ], [(4, 0, 4, 12, 8, 12)]))
    S.append(("light_sensor", [
        sensor_base("light_sensor"),
        Box((5, 2, 5), (11, 4, 11), "m_glass_yellow", skip=("down",)),
        Box((6, 4, 6), (10, 5, 10), "m_glass_yellow", skip=("down",)),
    ], [(4, 0, 4, 12, 5, 12)]))
    S.append(("sound_sensor", [
        sensor_base("sound_sensor", 5, 11, 1),
        Box((7, 1, 7), (9, 4, 9), "m_metal", skip=("down", "up")),
        Box((6, 4, 6), (10, 9, 10), "m_grille"),
        Box((5.5, 6, 5.5), (10.5, 7, 10.5), "m_graphite_dark"),
    ], [(5, 0, 5, 11, 9, 11)]))
    S.append(("temperature_sensor", [
        Box((5, 0, 6), (11, 2, 10), "temperature_sensor_base", faces={"up": "m_graphite", "down": "m_graphite"}),
        Box((6, 2, 6), (10, 4, 10), "m_led_red", skip=("down",)),
        Box((7, 4, 7), (9, 12, 9), "temperature_sensor_tube", faces={"up": "m_white"}, skip=("down",)),
    ], [(5, 0, 6, 11, 12, 10)]))
    S.append(("water_sensor", [
        sensor_base("water_sensor", 4, 12, 1),
        Box((5, 1, 5), (11, 4, 11), "m_graphite", faces={"up": "water_sensor_top"}, skip=("down",)),
        Box((6, 4, 7), (7, 9, 8), "m_copper", skip=("down",)),
        Box((9, 4, 7), (10, 9, 8), "m_copper", skip=("down",)),
    ], [(4, 0, 4, 12, 9, 12)]))
    S.append(("player_sensor", [
        sensor_base("player_sensor"),
        Box((5, 2, 5), (11, 5, 11), "m_graphite_dark", skip=("down",)),
        Box((6, 5, 6), (10, 6, 10), "m_screen", faces={"up": "player_sensor_lens"}, skip=("down",)),
    ], [(4, 0, 4, 12, 6, 12)]))
    S.append(("redstone_sensor", [
        Box((4, 0, 4), (12, 2, 12), "redstone_sensor_base",
            faces={"up": "redstone_sensor_socket", "down": "m_graphite"}),
        Box((6.5, 2, 6.5), (9.5, 7, 9.5), "m_redstone", rot=("y", 45, (8, 2, 8)), skip=("down",)),
        Box((7.25, 7, 7.25), (8.75, 8, 8.75), "m_redstone", rot=("y", 45, (8, 2, 8)), skip=("down",)),
    ], [(4, 0, 4, 12, 8, 12)]))
    # the thermometer and the rain gauge stay upright on walls and ceilings
    own = {sid: boxes for sid, boxes, _ in S}
    temp, rain = own["temperature_sensor"], own["rain_sensor"]
    upright = {
        "temperature_sensor": dict(
            wall=(moved(temp, dy=2, dz=6) + [Box((5, 1, 15), (11, 15, 16), "m_white", name="board")],
                  [(5, 1, 12, 11, 15, 16)]),
            ceiling=(moved(temp, dy=3) + [Box((7.5, 15, 7.5), (8.5, 16, 8.5), "m_metal", skip=("down",),
                                              name="hanger")],
                     [(5, 3, 6, 11, 16, 10)])),
        "rain_sensor": dict(
            wall=(moved(rain, dy=4, dz=4) + [Box((7, 3, 10), (9, 4, 16), "m_metal", name="arm"),
                                             Box((6, 1, 15), (10, 3, 16), "m_metal", skip=("up",), name="plate")],
                  [(4, 4, 8, 12, 12, 16), (6, 1, 10, 10, 4, 16)]),
            ceiling=(moved(rain, dy=5) + [
                Box((4, 13, 7.5), (5, 15, 8.5), "m_metal", skip=("down", "up"), name="strut"),
                Box((11, 13, 7.5), (12, 15, 8.5), "m_metal", skip=("down", "up"), name="strut"),
                Box((4, 15, 7), (12, 16, 9), "m_metal", name="plate")],
                     [(4, 5, 4, 12, 13, 12), (4, 13, 7, 12, 16, 9)])),
    }
    for sid, boxes, hit in S:
        M.append(Model(sid, sid.upper(), "ATTACH", boxes, hit=hit, **upright.get(sid, {})))

    # ---------------------------------------------------------------- ME
    body, lid = rack("me_controller_side", "me_controller_door", "me_rack_side", top="me_controller_top")
    M.append(Model("me_controller", "ME_CONTROLLER", "HORIZONTAL", body, hit=[(0, 0, 0, 16, 16, 16)], door=lid))
    for t in ("1k", "4k", "16k", "64k"):
        body, lid = rack("me_crafting_cpu_" + t + "_side", "me_crafting_cpu_" + t + "_door",
                         "me_crafting_cpu_" + t + "_rack")
        M.append(Model("me_crafting_cpu_" + t, "ME_CRAFTING_CPU", "HORIZONTAL", body, hit=[(0, 0, 0, 16, 16, 16)],
                       door=lid))
    # hinge: east edge of the door (x = 16), middle of its thickness (z = 0.5); swings out 0.5 px past the cell
    M.append(Model("me_drive", "ME_DRIVE", "FACING", [
        Box((0, 0, 1), (16, 16, 16), "me_rack_side", faces={"north": "me_drive_bays", "up": "me_top", "down": "me_top",
                                                            "south": "me_drive_back"}),
    ], hit=[(0, 0, 0, 16, 16, 16)], door=Door(
        [Box((0, 0, 0), (16, 16, 1), "m_metal", faces={"north": "me_drive_door"}, name="door")], pivot=(16, 0.5))))
    M.append(Model("me_terminal", "ME_TERMINAL", "HORIZONTAL", [
        Box((1, 1, 12), (15, 15, 16), "m_graphite", faces={"north": "me_terminal_side", "up": "m_vent"}),
    ], hit=[(1, 1, 12, 15, 15, 16)]))
    M.append(Model("me_crafting_terminal", "ME_CRAFTING_TERMINAL", "HORIZONTAL", [
        Box((1, 1, 12), (15, 15, 16), "m_graphite", faces={"north": "me_crafting_terminal_side", "up": "m_vent"}),
        Box((4, 1, 9), (12, 3, 12), "m_wood", faces={"north": "me_crafting_pad", "up": "me_crafting_pad_top"},
            skip=("south",)),
    ], hit=[(1, 1, 12, 15, 15, 16), (4, 1, 9, 12, 3, 12)]))
    M.append(Model("me_import_bus", "ME_IMPORT_BUS", "FACING", [
        Box((2, 2, 0), (14, 14, 1), "m_glow_me", faces={"north": "me_import_bus_front"}),
        Box((3, 3, 1), (13, 13, 3), "m_graphite", skip=("north",)),
        Box((4, 4, 3), (12, 12, 5), "m_graphite_dark", skip=("north",)),
        Box((5, 5, 5), (11, 11, 8), "m_graphite", skip=("north",)),
        Box((6, 6, 8), (10, 10, 16), "m_graphite_dark", faces={"south": "port_back"}, skip=("north",)),
    ], hit=[(2, 2, 0, 14, 14, 3), (4, 4, 3, 12, 12, 8), (6, 6, 8, 10, 10, 16)]))
    M.append(Model("me_export_bus", "ME_EXPORT_BUS", "FACING", [
        Box((5, 5, 0), (11, 11, 2), "m_glow_me", faces={"north": "me_export_bus_front"}),
        Box((4, 4, 2), (12, 12, 4), "m_graphite"),
        Box((3, 3, 4), (13, 13, 6), "m_graphite_dark"),
        Box((2, 2, 6), (14, 14, 8), "m_graphite"),
        Box((6, 6, 8), (10, 10, 16), "m_graphite_dark", faces={"south": "port_back"}, skip=("north",)),
    ], hit=[(5, 5, 0, 11, 11, 2), (2, 2, 2, 14, 14, 8), (6, 6, 8, 10, 10, 16)]))
    M.append(Model("me_pattern_provider", "ME_PATTERN_PROVIDER", "FACING", [
        Box((0, 0, 0), (16, 16, 2), "m_graphite", faces={"north": "me_pattern_provider_front"}),
        Box((2, 2, 2), (14, 14, 14), "me_pattern_provider_side", skip=("north",)),
        Box((4, 4, 14), (12, 12, 16), "m_graphite", faces={"south": "port_back"}, skip=("north",)),
    ], hit=[(0, 0, 0, 16, 16, 2), (2, 2, 2, 14, 14, 14), (4, 4, 14, 12, 12, 16)]))
    M.append(Model("me_assembler", "ME_ASSEMBLER", "NONE", [
        Box((0, 0, 0), (16, 3, 16), "me_assembler_base", faces={"up": "me_assembler_bed", "down": "me_top"}),
        Box((0, 13, 0), (16, 16, 16), "m_casing", faces={"up": "me_assembler_top", "down": "me_assembler_bed"}),
        *[Box((x, 3, z), (x + 2, 13, z + 2), "m_metal", skip=("up", "down")) for x in (0, 14) for z in (0, 14)],
        Box((4, 3, 4), (12, 4, 12), "m_wood", faces={"up": "me_assembler_grid"}, skip=("down",)),
        Box((1, 12, 7), (15, 13, 9), "m_metal", skip=("up",), name="rail"),
    ], hit=[(0, 0, 0, 16, 16, 16)], ao=False, parts=[
        # the arm slides along the rail (x) while the assembler crafts: carriage, shaft and the glowing head
        Part("arm", [
            Box((6, 11, 6.5), (10, 13, 9.5), "m_graphite", skip=("up",), name="carriage"),
            Box((7, 7, 7), (9, 11, 9), "m_graphite_dark", skip=("up", "down"), name="shaft"),
            Box((6, 6, 6), (10, 7, 10), "m_glow_me", name="head"),
        ], axis="x", travel=4.5),
    ]))
    return M
