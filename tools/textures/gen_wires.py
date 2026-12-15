"""Generates the 0.18 free-wire assets: the grayscale coil texture (tinted per colour in game), the 16 item models,
the shapeless recipes (cable + string -> 4 gray wires; any wire + dye -> that colour) and the item tag.

Run:  python tools/textures/gen_wires.py
"""
import json
import os

from PIL import Image

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
RES = os.path.join(ROOT, "src", "main", "resources")
COLORS = ["white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray", "light_gray", "cyan",
          "purple", "blue", "brown", "green", "red", "black"]


def texture():
    img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    px = img.load()
    # a coil seen from the side: three loops of 2 px wire with a darker shadow edge and a loose end
    shades = [(236, 236, 236), (214, 214, 214), (176, 176, 176)]
    cx, cy = 7.5, 8.5
    for y in range(16):
        for x in range(16):
            dx, dy = (x - cx) / 6.0, (y - cy) / 5.0
            r = (dx * dx + dy * dy) ** 0.5
            ring = None
            for i, rr in enumerate((1.0, 0.72, 0.44)):
                if abs(r - rr) < 0.13:
                    ring = i
            if ring is not None:
                shade = shades[0] if (x + y) % 4 < 2 else shades[1]
                if dy > 0.2:
                    shade = shades[2]
                px[x, y] = shade + (255,)
    for i in range(5):  # the loose end leaving to the lower right
        px[10 + i, 13 + (1 if i > 2 else 0) - (0 if i < 4 else 1)] = shades[1] + (255,)
    px[14, 13] = (60, 62, 68, 255)  # plug
    px[15, 13] = (60, 62, 68, 255)
    out = os.path.join(RES, "assets", "horonet", "textures", "item", "wire.png")
    img.save(out)


def write(path, data):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        json.dump(data, f, indent=2)
        f.write("\n")


def main():
    texture()
    for c in COLORS:
        write(os.path.join(RES, "assets", "horonet", "models", "item", "wire_%s.json" % c),
              {"parent": "minecraft:item/generated", "textures": {"layer0": "horonet:item/wire"}})
        write(os.path.join(RES, "data", "horonet", "recipe", "wire_dye_%s.json" % c), {
            "type": "minecraft:crafting_shapeless", "category": "misc",
            "ingredients": [{"tag": "horonet:wires"}, {"item": "minecraft:%s_dye" % c}],
            "result": {"count": 1, "id": "horonet:wire_%s" % c}})
    write(os.path.join(RES, "data", "horonet", "recipe", "wire_gray.json"), {
        "type": "minecraft:crafting_shapeless", "category": "misc",
        "ingredients": [{"item": "horonet:cable"}, {"item": "minecraft:string"}],
        "result": {"count": 4, "id": "horonet:wire_gray"}})
    write(os.path.join(RES, "data", "horonet", "tags", "item", "wires.json"),
          {"values": ["horonet:wire_%s" % c for c in COLORS]})


if __name__ == "__main__":
    main()
