"""Generates HoroNet 0.14 blockstates, block / item models, loot tables, recipes and the pickaxe tag.

Run from anywhere:  python tools/textures/gen_assets.py
Hand-made files of older blocks (router, dhcp_server, dns_server, repeater, terminal, scenario_controller) are
left alone, except that their loot tables / tag entries are rewritten identically.
"""
import json
import os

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
ALL_BLOCKS = OLD + NEW_SIMPLE + DIRECTIONAL + ["cable"]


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

def simple_blocks():
    tops = {"switch": "switch_top", "access_point": "access_point_top", "pc": "pc_top", "relay": "relay_top",
            "rain_sensor": "rain_sensor_top", "light_sensor": "light_sensor_top"}
    bottoms = {"smoke_sensor": "smoke_sensor_bottom"}
    for b in NEW_SIMPLE:
        default = "sensor_top" if b in SENSORS else "rack_top"
        top = tops.get(b, default)
        bottom = bottoms.get(b, "sensor_top" if b in SENSORS else "rack_top")
        block_model(b, {
            "parent": "minecraft:block/cube_bottom_top",
            "textures": {"top": tex(top), "bottom": tex(bottom), "side": tex(b + "_side")},
        })
        blockstate(b, {"variants": {"": {"model": f"{NS}:block/{b}"}}})
        item_model(b, {"parent": f"{NS}:block/{b}"})


FACING = {"north": {}, "east": {"y": 90}, "south": {"y": 180}, "west": {"y": 270},
          "up": {"x": 270}, "down": {"x": 90}}


def directional_blocks():
    for b in DIRECTIONAL:
        side = tex(b + "_side")
        block_model(b, {
            "parent": "minecraft:block/cube",
            "textures": {
                "particle": side, "north": tex(b + "_front"), "south": tex(b + "_back"),
                "east": side, "west": side, "up": side, "down": side,
            },
        })
        blockstate(b, {"variants": {f"facing={f}": dict({"model": f"{NS}:block/{b}"}, **r)
                                    for f, r in FACING.items()}})
        item_model(b, {"parent": f"{NS}:block/{b}"})


def face(uv, cull=None):
    f = {"uv": uv, "texture": "#cable"}
    if cull:
        f["cullface"] = cull
    return f


def cable():
    for c in COLORS:
        t = tex("cable_" + c)
        block_model(f"cable_core_{c}", {
            "ambientocclusion": False,
            "textures": {"cable": t, "particle": t},
            "elements": [{
                "from": [6, 6, 6], "to": [10, 10, 10],
                "faces": {d: face([6, 6, 10, 10]) for d in ("north", "south", "east", "west", "up", "down")},
            }],
        })
        # one arm pointing north; the blockstate rotates it to the other five directions
        block_model(f"cable_arm_{c}", {
            "ambientocclusion": False,
            "textures": {"cable": t, "particle": t},
            "elements": [{
                "from": [6, 6, 0], "to": [10, 10, 6],
                "faces": {
                    "north": face([6, 6, 10, 10], "north"),
                    "east": face([10, 6, 16, 10]),
                    "west": face([0, 6, 6, 10]),
                    "up": face([6, 0, 10, 6]),
                    "down": face([6, 10, 10, 16]),
                },
            }],
        })
    parts = []
    for c in COLORS:
        parts.append({"when": {"color": c}, "apply": {"model": f"{NS}:block/cable_core_{c}"}})
        for d, r in FACING.items():
            parts.append({"when": {"color": c, d: "true"},
                          "apply": dict({"model": f"{NS}:block/cable_arm_{c}"}, **r)})
    blockstate("cable", {"multipart": parts})
    item_model("cable", {"parent": "minecraft:item/generated", "textures": {"layer0": f"{NS}:item/cable"}})
    item_model("tablet", {"parent": "minecraft:item/generated", "textures": {"layer0": f"{NS}:item/tablet"}})


# ------------------------------------------------------------------------------------------------ data

def loot():
    for b in ALL_BLOCKS:
        if b in OLD:
            continue  # hand-made, already correct
        write(os.path.join(DATA, "loot_table", "blocks", b + ".json"), {
            "type": "minecraft:block",
            "pools": [{
                "bonus_rolls": 0.0,
                "conditions": [{"condition": "minecraft:survives_explosion"}],
                "entries": [{"type": "minecraft:item", "name": f"{NS}:{b}"}],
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
    write(os.path.join(DATA, "recipe", "tablet.json"), {
        "type": "minecraft:crafting_shaped",
        "category": "tools",
        "pattern": ["CGC", "CRC", "CAC"],
        "key": {"C": C, "G": mc("glass_pane"), "R": R, "A": mc("amethyst_shard")},
        "result": {"count": 1, "id": f"{NS}:tablet"},
    })


def tags():
    write(os.path.join(RES, "data", "minecraft", "tags", "block", "mineable", "pickaxe.json"), {
        "replace": False,
        "values": [f"{NS}:{b}" for b in ALL_BLOCKS if b != "cable"],
    })


if __name__ == "__main__":
    simple_blocks()
    directional_blocks()
    cable()
    loot()
    recipes()
    tags()
    print("assets written under", RES)
