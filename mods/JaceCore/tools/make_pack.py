#!/usr/bin/env python3
r"""Builds the Jace resource pack into src/main/resources/jace-pack.zip.

Custom menu layouts that look like the player's own game: the pack has NO pictures of its own. Its fonts point at
the game's GUI textures (plain parts of the chest window, and the buttons), so whatever resource pack the player uses, the
menus use its colors. A menu title is then a row of glyphs that the plugin puts together (see Screen.java):
window pieces, buttons and text, each placed at an exact spot.

Fonts:
  jace:menu     space glyphs to move the pen (U+E010+k = -2^k, U+E020+k = +2^k)
  jace:f<Y>     U+E821: the chest window's plain fill cell (1,1) of gui/container/generic_54.png drawn 32x32,
                to paint over the slots (the game's own window border stays)
  jace:b<Y>     U+E300 + i: cell i of gui/sprites/widget/button.png (10 cells of 20 px);
                U+E310 + i button_highlighted.png, U+E320 + i button_disabled.png
  jace:s<Y>     U+E340: the game's slot picture (gui/sprites/container/slot.png), 18x18 at real size,
                so half cell 0 + half cell 19 make an 18x18 tile behind one slot
  jace:t<Y>     text with its top at Y, in the plain game font (a copy of the game's own font/ascii.png, kept as
                jace:font/ascii.png: resource packs with their own font have other letter widths, and then every
                piece after a text would land in the wrong spot)
Only a few rows Y have fonts (see FILL_YS etc.): each font loads its textures again.
Slots under big buttons hold items with the empty model jace:blank, so the whole button is clickable.

Run:  python3 tools/make_pack.py
"""
import io, json, os, struct, zipfile, zlib

HERE = os.path.dirname(os.path.abspath(__file__))
RES = os.path.join(HERE, "..", "src", "main", "resources")

# Rows of minecraft:font/ascii.png that hold plain ASCII (row 2 = space .. '/', up to row 7).
ASCII_ROWS = ["\u0000" * 16, "\u0000" * 16, " !\"#$%&'()*+,-./", "0123456789:;<=>?", "@ABCDEFGHIJKLMNO",
              "PQRSTUVWXYZ[\\]^_", "`abcdefghijklmno", "pqrstuvwxyz{|}~\u0000"] + ["\u0000" * 16] * 8


def grid(base, cols, rows):
    return ["".join(chr(base + r * cols + c) for c in range(cols)) for r in range(rows)]


def png(w, h, px):
    raw = b"".join(b"\x00" + bytes(c for p in px[y * w:(y + 1) * w] for c in p) for y in range(h))
    def chunk(t, d):
        return struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d) & 0xFFFFFFFF)
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b""))


FILL_YS = [16, 48, 80, 93, 111, 112, 129, 144, 147, 165, 176, 183]
BUTTON_YS = [18, 36, 50, 54, 68, 72, 86, 90, 104, 108, 122, 140, 158, 198]
TILE_YS = [18, 36, 54, 72, 90, 108]
_TEXT_BASE = {6, 37, 40, 47, 57, 58} | {v + r * 18 for r in range(7) for v in (17, 22, 26)} | {20 + r * 18 for r in range(1, 7)}
# Centered menus (Screen.centered) move a smaller menu's text down by whole rows: those rows need fonts too.
TEXT_YS = sorted(_TEXT_BASE | {t + 18 * k for t in _TEXT_BASE for k in range(1, 6) if t + 18 * k <= 128} | {202} | {36 + r * 18 for r in range(1, 8)})


def cells(base, keep):
    return ["".join(chr(base + r * 32 + c) if (c, r) in keep else "\u0000" for c in range(32)) for r in range(32)]


def main():
    files = {}
    jar = os.environ.get("MC_JAR", os.path.expanduser("~/.jacelauncher/game/versions/26.3/26.3.jar"))
    with zipfile.ZipFile(jar) as j:
        files["assets/jace/textures/font/ascii.png"] = j.read("assets/minecraft/textures/font/ascii.png")
    adv = {}
    for k in range(9):
        adv[chr(0xE010 + k)] = -(1 << k)
        adv[chr(0xE020 + k)] = 1 << k
    files["assets/jace/font/menu.json"] = json.dumps({"providers": [{"type": "space", "advances": adv}]}).encode()
    # Few fonts on purpose: every font loads its textures again (a 4x GUI pack made 470 fonts use ~1 GB and crash
    # a game). These rows must match FILL_YS / BUTTON_YS / TEXT_YS in Screen.java.
    for y in FILL_YS:
        files[f"assets/jace/font/f{y}.json"] = json.dumps({"providers": [
            {"type": "bitmap", "file": "minecraft:gui/container/generic_54.png", "ascent": 13 - y, "height": 32, "chars": cells(0xE800, [(1, 1)])}]}).encode()
    # Buttons are slot-sized (16 tall): each 20x20 button cell is cut in a top half (U+E300 + i) drawn at Y and a
    # bottom half (U+E350 + i) drawn 6 lower, which covers the top half's last 4 rows (the plain middle).
    # U+E310/E360: highlighted, U+E320/E370: disabled.
    none = "\u0000" * 10
    for y in BUTTON_YS:
        provs = []
        for name, top in (("button", 0xE300), ("button_highlighted", 0xE310), ("button_disabled", 0xE320)):
            f = f"minecraft:gui/sprites/widget/{name}.png"
            provs.append({"type": "bitmap", "file": f, "ascent": 13 - y, "height": 10, "chars": [grid(top, 10, 1)[0], none]})
            provs.append({"type": "bitmap", "file": f, "ascent": 13 - (y + 6), "height": 10, "chars": [none, grid(top + 0x50, 10, 1)[0]]})
        files[f"assets/jace/font/b{y}.json"] = json.dumps({"providers": provs}).encode()
    # Slot tiles are 16x16: the game's 18x18 slot picture in four 9x9 quarters (U+E341..E344), the right ones drawn
    # 7 further right and the bottom ones 7 lower (see Screen.tile).
    for y in TILE_YS:
        f = "minecraft:gui/sprites/container/slot.png"
        files[f"assets/jace/font/s{y}.json"] = json.dumps({"providers": [
            {"type": "bitmap", "file": f, "ascent": 13 - y, "height": 9, "chars": ["\ue341\ue342", "\u0000\u0000"]},
            {"type": "bitmap", "file": f, "ascent": 13 - (y + 7), "height": 9, "chars": ["\u0000\u0000", "\ue343\ue344"]}]}).encode()
    for y in TEXT_YS:
        files[f"assets/jace/font/t{y}.json"] = json.dumps({"providers": [
            {"type": "space", "advances": {" ": 4}},
            {"type": "bitmap", "file": "jace:font/ascii.png", "ascent": 13 - y, "height": 8, "chars": ASCII_ROWS}]}).encode()
    # Hovering a slot: nothing is drawn (no white square). The game can only draw it one slot big, so it never matched
    # the wide buttons; the item's tooltip still shows.
    hl = "assets/minecraft/textures/gui/sprites/container/slot_highlight_"
    meta = json.dumps({"gui": {"scaling": {"type": "nine_slice", "width": 24, "height": 24, "border": 4}}}).encode()
    for part in ("back", "front"):
        files[hl + part + ".png"] = png(24, 24, [(0, 0, 0, 0)] * (24 * 24))
        files[hl + part + ".png.mcmeta"] = meta
    files["assets/jace/items/blank.json"] = json.dumps({"model": {"type": "minecraft:empty"}}).encode()
    # 1.21.2 and 1.21.3 read the item_model jace:blank as the model jace:item/blank (no items/ folder yet):
    # an item drawn from a see-through picture, which draws nothing. (1.21.1 has no item_model at all: there the
    # blank slots are structure voids, which the copy of this pack for 1.21.1 makes see-through, see Pack.java.)
    files["assets/jace/textures/item/empty.png"] = png(16, 16, [(0, 0, 0, 0)] * 256)
    files["assets/jace/models/item/blank.json"] = json.dumps(
        {"parent": "minecraft:item/generated", "textures": {"layer0": "jace:item/empty"}}).encode()
    # No "Inventory" label: the player's items are put away while a Jace menu is open.
    for lang in ("en_us", "en_gb", "en_ca", "en_au", "en_nz"):
        files[f"assets/minecraft/lang/{lang}.json"] = json.dumps({"container.inventory": ""}).encode()
    # For 26.3 and newer. Older game versions (back to 1.21.1) get a copy with their own pack format (Pack.forFormat).
    files["pack.mcmeta"] = json.dumps({"pack": {"description": "§bJace Server §7menus",
                                                 "min_format": 97, "max_format": 120}}, indent=1).encode()
    files["pack.png"] = icon()
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as z:
        for name in sorted(files):
            info = zipfile.ZipInfo(name, (2026, 1, 1, 0, 0, 0))   # fixed time: same pack -> same hash
            info.compress_type = zipfile.ZIP_DEFLATED
            z.writestr(info, files[name])
    with open(os.path.join(RES, "jace-pack.zip"), "wb") as f:
        f.write(buf.getvalue())
    old = os.path.join(RES, "jace-layouts.json")
    if os.path.exists(old):
        os.remove(old)
    print("pack", len(buf.getvalue()), "bytes")


def icon():
    s, px = 64, []
    for y in range(s):
        for x in range(s):
            v = 0xC6 if 3 < x < 60 and 3 < y < 60 else 0x55
            px.append((v, v, v, 255))
    for j, line in enumerate(["...######", ".....##..", ".....##..", ".....##..", ".....##..", "##...##..", "##...##..", ".#####..."]):
        for i, ch in enumerate(line):
            if ch == "#":
                for a in range(5):
                    for b in range(5):
                        x, y = 9 + i * 5 + a, 12 + j * 5 + b
                        if x < s and y < s:
                            px[y * s + x] = (0x40, 0x40, 0x40, 255)
    return png(s, s, px)


if __name__ == "__main__":
    main()
