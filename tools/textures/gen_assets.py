"""Generates HoroNet blockstates, block / item models, loot tables, recipes and the pickaxe tag.

Run from anywhere:  python tools/textures/gen_assets.py   (after gen_textures.py)
Since 0.16 every device block has a custom-geometry model described as cuboids in models16.py; this script writes
the model JSONs, the blockstates (facing / open / powered variants), the Java hit boxes
(src/main/java/io/github/horonet/net/DeviceLookData.java) and a Blockbench file per block (branding/models/).
Loot tables of the older hand-made blocks are left alone.
"""
import base64
import json
import math
import os
import sys
import uuid

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import models16  # noqa: E402

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
RES = os.path.join(ROOT, "src", "main", "resources")
ASSETS = os.path.join(RES, "assets", "horonet")
DATA = os.path.join(RES, "data", "horonet")
NS = "horonet"

COLORS = ["white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray", "light_gray", "cyan",
          "purple", "blue", "brown", "green", "red", "black"]
SENSORS = ["smoke_sensor", "sound_sensor", "motion_sensor", "rain_sensor", "light_sensor", "water_sensor",
           "temperature_sensor", "player_sensor", "redstone_sensor"]
OLD = ["router", "repeater", "dhcp_server", "dns_server", "terminal", "scenario_controller"]
NEW_SIMPLE = ["switch", "access_point", "pc", "relay"] + SENSORS
DIRECTIONAL = ["storage_interface", "activator"]
ME_SIMPLE = ["me_controller", "me_terminal", "me_crafting_terminal"]
ME_DIRECTIONAL = ["me_drive", "me_import_bus", "me_export_bus"]
ME_TIERS = ["1k", "4k", "16k", "64k"]
# ME-2 autocrafting: assembler and CPUs are plain cubes with one side texture, the provider faces like a bus
ME_CRAFT_PLAIN = ["me_assembler"] + ["me_crafting_cpu_" + t for t in ME_TIERS]
ME_DIRECTIONAL = ME_DIRECTIONAL + ["me_pattern_provider"]
ALL_BLOCKS = OLD + NEW_SIMPLE + DIRECTIONAL + ["cable", "cabinet"] + ME_SIMPLE + ME_DIRECTIONAL + ME_CRAFT_PLAIN
PORTABLE = ["router", "switch", "dhcp_server", "dns_server"]  # their item keeps the config (component horonet:device)


def write(path, obj):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8", newline="\n") as fh:
        json.dump(obj, fh, indent=2, ensure_ascii=False)
        fh.write("\n")


def tex(name):
    return f"{NS}:block/{name}"


def block_model(name, obj):
    write(os.path.join(ASSETS, "models", "block", name + ".json"), obj)


def item_model(name, obj):
    write(os.path.join(ASSETS, "models", "item", name + ".json"), obj)


def blockstate(name, obj):
    write(os.path.join(ASSETS, "blockstates", name + ".json"), obj)


# ------------------------------------------------------------------------------------------------ models

FACING = {"north": {}, "east": {"y": 90}, "south": {"y": 180}, "west": {"y": 270},
          "up": {"x": 270}, "down": {"x": 90}}
HORIZONTAL = {"north": {}, "east": {"y": 90}, "south": {"y": 180}, "west": {"y": 270}}
# ATTACH / FACE (floor, wall, ceiling): models16.orientations()
MOUNT_ROT = {"HORIZONTAL": HORIZONTAL, "FACING": FACING, "NONE": {"": {}}}


def r4(v):
    v = round(v, 4)
    return int(v) if v == int(v) else v


def element_json(b):
    e = {"from": [r4(v) for v in b.f], "to": [r4(v) for v in b.t]}
    if b.rot:
        axis, angle, origin = b.rot
        e["rotation"] = {"angle": angle, "axis": axis, "origin": [r4(v) for v in origin]}
    faces = {}
    for fc, (t, uv) in b.face_list().items():
        f = {"uv": [r4(v) for v in uv], "texture": "#" + t}
        faces[fc] = f
    e["faces"] = faces
    return e


def bbox(boxes):
    lo = [min(b.f[i] for b in boxes) for i in range(3)]
    hi = [max(b.t[i] for b in boxes) for i in range(3)]
    return lo, hi


def model_json(m, boxes):
    texs = sorted({t for b in boxes for t, _ in b.face_list().values()})
    textures = {t: tex(t) for t in texs}
    textures["particle"] = tex(m.particle or main_tex(boxes))
    out = {"parent": "minecraft:block/block", "render_type": "minecraft:cutout"}
    if not m.ao:
        out["ambientocclusion"] = False
    out["textures"] = textures
    out["elements"] = [element_json(b) for b in boxes]
    return out


def main_tex(boxes):
    """The texture of the biggest box (particles)."""
    big = max(boxes, key=lambda b: (b.t[0] - b.f[0]) * (b.t[1] - b.f[1]) * (b.t[2] - b.f[2]))
    return big.tex


def item_display(m):
    lo, hi = bbox([b for b in m.boxes if min(b.f) >= 0 and max(b.t) <= 16])
    size = max(hi[i] - lo[i] for i in range(3))
    s = 0.625 * min(1.6, max(1.0, 13.0 / size))
    cy = (lo[1] + hi[1]) / 2
    ty = round(-s * (cy - 8) * 0.87, 2)
    if s == 0.625 and abs(ty) < 0.5:
        return None
    return {
        "gui": {"rotation": [30, 225, 0], "translation": [0, ty, 0], "scale": [round(s, 3)] * 3},
        "fixed": {"rotation": [0, 0, 0], "translation": [0, ty, 0], "scale": [round(s * 0.8, 3)] * 3},
        "ground": {"rotation": [0, 0, 0], "translation": [0, 3, 0], "scale": [0.4, 0.4, 0.4]},
    }


def blockstate_for(m):
    v = {}
    if m.mount in ("ATTACH", "FACE"):
        for key, suffix, x, y, _ in models16.orientations(m):
            r = {"model": f"{NS}:block/{m.block}{suffix}"}
            if x:
                r["x"] = x
            if y:
                r["y"] = y
            v[key] = r
        return {"variants": v}
    rots = MOUNT_ROT[m.mount]
    # animated pieces (door, arm) are drawn by a block entity renderer, so the chunk model is the static body
    static = m.block + "_body" if m.moving() else m.block
    for d, r in rots.items():
        key = f"facing={d}" if d else ""
        if m.lid:
            for o in ("false", "true"):
                v[(key + "," if key else "") + "open=" + o] = dict({"model": f"{NS}:block/{static}"}, **r)
        elif m.alt:
            v[(key + "," if key else "") + "powered=false"] = dict({"model": f"{NS}:block/{m.block}"}, **r)
            for suffix in m.alt:
                v[(key + "," if key else "") + "powered=true"] = dict({"model": f"{NS}:block/{m.block}{suffix}"}, **r)
        else:
            v[key] = dict({"model": f"{NS}:block/{static}"}, **r)
    return {"variants": v}


def java_data(models):
    seen = {}
    for m in models:
        if m.kind:
            seen.setdefault(m.kind, m)
    lines = []
    def array(hit):
        boxes = ", ".join("{" + ", ".join(str(float(v)) for v in h) + "}" for h in hit)
        return f"new double[][] {{{boxes}}}"

    for kind, m in seen.items():
        args = array(m.hit)
        if m.wall or m.ceiling:
            args += "".join(", " + (array(own[1]) if own else "null") for own in (m.wall, m.ceiling))
        lines.append(f"            Map.entry(Kind.{kind}, new DeviceLook(DeviceLook.Mount.{m.mount}, "
                     f"{'true' if m.lid else 'false'}, {args}))")
    body = ",\n".join(lines)
    src = f"""package io.github.horonet.net;

import java.util.Map;

/** GENERATED by tools/textures/gen_assets.py from tools/textures/models16.py: do not edit by hand. */
final class DeviceLookData {{
    private DeviceLookData() {{}}

    static final DeviceLook FULL = new DeviceLook(DeviceLook.Mount.NONE, false, new double[][] {{{{0, 0, 0, 16, 16, 16}}}});

    static final Map<Kind, DeviceLook> LOOKS = Map.ofEntries(
{body});
}}
"""
    path = os.path.join(ROOT, "src", "main", "java", "io", "github", "horonet", "net", "DeviceLookData.java")
    with open(path, "w", encoding="utf-8", newline="\n") as fh:
        fh.write(src)


def door_data(models):
    """net/AnimData.java: hinge pivots and slide travel for the block entity renderers (client/AnimRenderers)."""
    doors, parts = [], []
    for m in models:
        if m.door:
            px, pz = m.door.pivot
            doors.append(f'            Map.entry("{m.block}", new float[] {{{float(px)}f, {float(pz)}f, {float(m.door.sign)}f}})')
        for p in m.parts:
            parts.append(f'            Map.entry("{m.block}_{p.name}", new float[] {{{float(p.travel)}f}})')
    src = f"""package io.github.horonet.net;

import java.util.Map;

/**
 * GENERATED by tools/textures/gen_assets.py from tools/textures/models16.py: do not edit by hand.
 * DOORS: block name -> {{hinge x, hinge z (model pixels, north frame), swing sign}}; model "<block>_door".
 * PARTS: model name ("<block>_<part>") -> {{travel in pixels}}.
 */
public final class AnimData {{
    private AnimData() {{}}

    public static final Map<String, float[]> DOORS = Map.ofEntries(
{",".join(chr(10) + d for d in doors).lstrip(chr(10))});

    public static final Map<String, float[]> PARTS = Map.ofEntries(
{",".join(chr(10) + d for d in parts).lstrip(chr(10))});
}}
"""
    path = os.path.join(ROOT, "src", "main", "java", "io", "github", "horonet", "net", "AnimData.java")
    with open(path, "w", encoding="utf-8", newline="\n") as fh:
        fh.write(src)


def cabinet_assets(models):
    """The pieces drawn by the cabinet renderer and net/cabinet/CabinetLayoutData.java."""
    cab = next(m for m in models if m.block == "cabinet")
    for name, boxes in models16.cabinet_extras():
        block_model(name, model_json(cab, boxes))
    values = "\n".join(f"    static final double {k} = {float(v)};" for k, v in models16.CABINET.items())
    src = f"""package io.github.horonet.net.cabinet;

/** GENERATED by tools/textures/gen_assets.py from tools/textures/models16.py: do not edit by hand. */
final class CabinetLayoutData {{
    private CabinetLayoutData() {{}}

{values}
}}
"""
    path = os.path.join(ROOT, "src", "main", "java", "io", "github", "horonet", "net", "cabinet",
                        "CabinetLayoutData.java")
    with open(path, "w", encoding="utf-8", newline="\n") as fh:
        fh.write(src)


def prune_models(models):
    """Removes model files of the 0.16.0 lid states (<block>_open) that no blockstate uses any more."""
    for m in models:
        if m.lid:
            for p in (os.path.join(ASSETS, "models", "block", m.block + "_open.json"),
                      os.path.join(ROOT, "branding", "models", m.block + "_open.bbmodel")):
                if os.path.exists(p):
                    os.remove(p)


def bbmodel(m):
    """A Blockbench (Java Block/Item) project per model variant, textures embedded."""
    out_dir = os.path.join(ROOT, "branding", "models")
    os.makedirs(out_dir, exist_ok=True)
    for name, boxes in m.variants():
        texs = sorted({t for b in boxes for t, _ in b.face_list().values()})
        tex_index = {t: i for i, t in enumerate(texs)}
        textures = []
        for t in texs:
            path = os.path.join(ASSETS, "textures", "block", t + ".png")
            with open(path, "rb") as fh:
                data = base64.b64encode(fh.read()).decode("ascii")
            from PIL import Image
            w, h = Image.open(path).size
            textures.append({
                "path": "", "name": t + ".png", "folder": "block", "namespace": NS, "id": str(tex_index[t]),
                "width": w, "height": h, "uv_width": 16, "uv_height": 16, "particle": False,
                "render_mode": "default", "render_sides": "auto", "frame_time": 1, "frame_order_type": "loop",
                "frame_order": "", "frame_interpolate": False, "visible": True, "internal": True, "saved": True,
                "uuid": str(uuid.uuid5(uuid.NAMESPACE_URL, NS + t)),
                "relative_path": f"../../src/main/resources/assets/horonet/textures/block/{t}.png",
                "source": "data:image/png;base64," + data,
            })
        elements = []
        for i, b in enumerate(boxes):
            rot = [0, 0, 0]
            origin = [8, 8, 8]
            if b.rot:
                axis, angle, o = b.rot
                rot["xyz".index(axis)] = angle
                origin = list(o)
            faces = {}
            for fc in models16.FACES:
                fl = b.face_list()
                if fc in fl:
                    t, uv = fl[fc]
                    faces[fc] = {"uv": uv, "texture": tex_index[t]}
                else:
                    faces[fc] = {"uv": [0, 0, 0, 0], "texture": None}
            elements.append({
                "name": b.name or f"part{i}", "box_uv": False, "rescale": False, "locked": False,
                "render_order": "default", "allow_mirror_modeling": True,
                "from": b.f, "to": b.t, "autouv": 0, "color": i % 8, "origin": origin, "rotation": rot,
                "faces": faces, "type": "cube", "uuid": str(uuid.uuid5(uuid.NAMESPACE_URL, f"{name}/{i}")),
            })
        proj = {
            "meta": {"format_version": "4.10", "model_format": "java_block", "box_uv": False},
            "name": name, "parent": "", "ambientocclusion": m.ao, "front_gui_light": False,
            "visible_box": [1, 1, 0], "variable_placeholders": "", "variable_placeholder_buttons": [],
            "unhandled_root_fields": {}, "resolution": {"width": 16, "height": 16},
            "elements": elements, "outliner": [e["uuid"] for e in elements], "textures": textures,
        }
        with open(os.path.join(out_dir, name + ".bbmodel"), "w", encoding="utf-8", newline="\n") as fh:
            json.dump(proj, fh, indent=1)


def device_models():
    models = models16.build()
    for m in models:
        for name, boxes in m.variants():
            block_model(name, model_json(m, boxes))
        blockstate(m.block, blockstate_for(m))
        item = {"parent": f"{NS}:block/{m.block}"}
        disp = item_display(m)
        if disp:
            item["display"] = disp
        item_model(m.block, item)
        bbmodel(m)
    java_data(models)
    door_data(models)
    cabinet_assets(models)
    prune_models(models)
    return models


def item_models():
    for i in (["storage_cell_" + t for t in ME_TIERS] + ["storage_component_" + t for t in ME_TIERS]
              + ["blank_pattern", "pattern"]):
        item_model(i, {"parent": "minecraft:item/generated", "textures": {"layer0": f"{NS}:item/{i}"}})


def cable():
    # the block is drawn in code (client/CableModel): one variant for every state, only the particle texture here
    for c in COLORS:
        for part in ("core", "arm"):
            stale = os.path.join(ASSETS, "models", "block", f"cable_{part}_{c}.json")
            if os.path.exists(stale):
                os.remove(stale)
    block_model("cable", {"textures": {"particle": tex("cable_gray")}})
    blockstate("cable", {"variants": {"": {"model": f"{NS}:block/cable"}}})
    item_model("cable", {"parent": "minecraft:item/generated", "textures": {"layer0": f"{NS}:item/cable"}})
    item_model("tablet", {"parent": "minecraft:item/generated", "textures": {"layer0": f"{NS}:item/tablet"}})


# ------------------------------------------------------------------------------------------------ data

def loot():
    for b in ALL_BLOCKS:
        if b in OLD and b not in PORTABLE:
            continue  # hand-made, already correct
        functions = {} if b not in PORTABLE else {"functions": [{
            "function": "minecraft:copy_components", "source": "block_entity", "include": [f"{NS}:device"]}]}
        write(os.path.join(DATA, "loot_table", "blocks", b + ".json"), {
            "type": "minecraft:block",
            "pools": [{
                "bonus_rolls": 0.0,
                "conditions": [{"condition": "minecraft:survives_explosion"}],
                "entries": [dict({"type": "minecraft:item", "name": f"{NS}:{b}"}, **functions)],
                "rolls": 1.0,
            }],
            "random_sequence": f"{NS}:blocks/{b}",
        })


def mc(i):
    return {"item": "minecraft:" + i}


def shaped(name, pattern, key, count=1, category="misc"):
    write(os.path.join(DATA, "recipe", name + ".json"), {
        "type": "minecraft:crafting_shaped",
        "category": category,
        "pattern": pattern,
        "key": key,
        "result": {"count": count, "id": f"{NS}:{name}"},
    })


def recipes():
    C, R, I = mc("copper_ingot"), mc("redstone"), mc("iron_ingot")
    # 3 copper + 6 string (or dried kelp as insulation) -> 6 cables
    shaped("cable", ["KKK", "CCC", "KKK"], {"K": [mc("string"), mc("dried_kelp")], "C": C}, count=6)
    shaped("switch", ["CCC", "RQR", "III"], {"C": C, "R": R, "Q": mc("comparator"), "I": I})
    shaped("access_point", ["L L", "CRC", "CCC"], {"L": mc("lightning_rod"), "C": C, "R": R})
    shaped("pc", ["GGG", "IRI", "IQI"], {"G": mc("glass_pane"), "I": I, "R": R, "Q": mc("comparator")})
    shaped("storage_interface", ["ICI", "RHR", "ICI"], {"I": I, "C": C, "R": R, "H": mc("hopper")})
    sensor_items = {
        "smoke_sensor": "campfire", "sound_sensor": "note_block", "motion_sensor": "observer",
        "rain_sensor": "bucket", "light_sensor": "daylight_detector", "water_sensor": "water_bucket",
        "temperature_sensor": "glass_bottle", "player_sensor": "spyglass", "redstone_sensor": "redstone_torch",
    }
    for s, x in sensor_items.items():
        shaped(s, ["CXC", "CRC"], {"C": C, "X": mc(x), "R": R}, category="redstone")
    shaped("relay", ["CLC", "CRC"], {"C": C, "L": mc("lever"), "R": R}, category="redstone")
    shaped("activator", ["CPC", "CRC"], {"C": C, "P": mc("piston"), "R": R}, category="redstone")
    shaped("cabinet", ["ICI", "IBI", "ICI"], {"I": I, "C": C, "B": mc("iron_bars")})
    me_recipes()
    write(os.path.join(DATA, "recipe", "tablet.json"), {
        "type": "minecraft:crafting_shaped",
        "category": "tools",
        "pattern": ["CGC", "CRC", "CAC"],
        "key": {"C": C, "G": mc("glass_pane"), "R": R, "A": mc("amethyst_shard")},
        "result": {"count": 1, "id": f"{NS}:tablet"},
    })


def hn(i):
    return {"item": f"{NS}:{i}"}


def me_recipes():
    C, R, I, Q = mc("copper_ingot"), mc("redstone"), mc("iron_ingot"), mc("quartz")
    G, A, D = mc("gold_ingot"), mc("amethyst_shard"), mc("diamond")
    shaped("storage_component_1k", ["RQR", "QCQ", "RQR"], {"R": R, "Q": Q, "C": C})
    shaped("storage_component_4k", ["RAR", "1G1", "R1R"], {"R": R, "A": A, "G": G, "1": hn("storage_component_1k")})
    shaped("storage_component_16k", ["RDR", "4G4", "R4R"], {"R": R, "D": D, "G": G, "4": hn("storage_component_4k")})
    shaped("storage_component_64k", ["RER", "6G6", "R6R"],
           {"R": R, "E": mc("emerald"), "G": mc("gold_block"), "6": hn("storage_component_16k")})
    for t in ME_TIERS:
        shaped("storage_cell_" + t, ["GRG", "RXR", "III"],
               {"G": mc("glass_pane"), "R": R, "X": hn("storage_component_" + t), "I": I})
    shaped("me_controller", ["IQI", "QEQ", "ICI"], {"I": I, "Q": Q, "E": mc("ender_pearl"), "C": C})
    shaped("me_drive", ["ICI", "RXR", "ICI"], {"I": I, "C": C, "R": R, "X": mc("chest")})
    shaped("me_terminal", ["IGI", "QRQ", "ICI"], {"I": I, "G": mc("glass_pane"), "Q": Q, "R": R, "C": C})
    shaped("me_crafting_terminal", ["T", "W"], {"T": hn("me_terminal"), "W": mc("crafting_table")})
    shaped("me_import_bus", ["IQI", "RHR"], {"I": I, "Q": Q, "R": R, "H": mc("hopper")})
    shaped("me_export_bus", ["IQI", "RPR"], {"I": I, "Q": Q, "R": R, "P": mc("piston")})
    # ME-2 autocrafting
    shaped("blank_pattern", ["GQG", "QRQ", "III"], {"G": mc("glass_pane"), "Q": Q, "R": R, "I": I}, count=2)
    shaped("me_pattern_provider", ["ICI", "WXW", "ICI"], {"I": I, "C": C, "W": mc("crafting_table"), "X": mc("chest")})
    shaped("me_assembler", ["IQI", "WRW", "IQI"], {"I": I, "Q": Q, "W": mc("crafting_table"), "R": R})
    shaped("me_crafting_cpu_1k", ["IQI", "QXQ", "IRI"], {"I": I, "Q": Q, "R": R, "X": hn("storage_component_1k")})
    for prev, t in (("1k", "4k"), ("4k", "16k"), ("16k", "64k")):
        shaped("me_crafting_cpu_" + t, ["IXI", "QCQ", "IRI"],
               {"I": I, "Q": Q, "R": R, "X": hn("storage_component_" + t), "C": hn("me_crafting_cpu_" + prev)})


def tags():
    write(os.path.join(RES, "data", "minecraft", "tags", "block", "mineable", "pickaxe.json"), {
        "replace": False,
        "values": [f"{NS}:{b}" for b in ALL_BLOCKS if b != "cable"],
    })


if __name__ == "__main__":
    device_models()
    item_models()
    cable()
    loot()
    recipes()
    tags()
    print("assets written under", RES)
