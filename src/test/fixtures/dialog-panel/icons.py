"""Draw original 16px material icons and an optional 4x contact sheet. No client assets."""
from pathlib import Path
import sys

from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parents[3] / "main/dialog-assets"
WOOL = dict(white="eceff1", light_gray="999a93", gray="474d51", black="343340",
            brown="855333", red="b63434", orange="f17c1d", yellow="fbc626",
            lime="83bf2e", green="58772e", cyan="189399", light_blue="41b4de",
            blue="424ca8", purple="883dbe", magenta="c54ebb", pink="ef8bac")
WOOD = dict(oak="c79959", spruce="93613c", birch="ead49b", jungle="b87752",
            acacia="cb6438", dark_oak="68422d", mangrove="9a4038", cherry="efaeb1",
            bamboo="debb52", pale_oak="dbd6bf", poplar="d79d72", crimson="993c66",
            warped="318e87")
COPPER = {"": "d87545", "exposed_": "b28361", "weathered_": "66a27b", "oxidized_": "34af9b"}

# One symbol per pixel. Light comes from above left. The outline doubles as deep shadow.
CHEST = """
..############..
.#++++++++++++#.
#++==========+-#
#=############=#
#+=====--=====-#
#+===######===-#
#####+wwww+#####
#----#waaa#----#
#+===#a##a#===-#
#+===#aaaa#===-#
#+====####====-#
#=-----==------#
################
.##..........##.
"""
BED = """
.###............
.#t#............
.#t######.......
.#t#wwww#.......
.#t#wwww######..
.#t#bbb#++++++#.
.#t####+=====-##
.#t+=========-t#
.#t----------tt#
.#ttttttttttttt#
.#t##########tt#
.###........###.
"""
BANNER = """
.##############.
.#tttttttttttt#.
.##############.
..#+========-#..
..#+==+=====-#..
..#+==+==-==-#..
..#+==+==-==-#..
..#+==+==-==-#..
..#+==+==-==-#..
..#+==+==-==-#..
..#+=====----#..
..#++=-##--++#..
..#+-##..##-+#..
..###......###..
"""
GOLEM = """
......####......
......#++#......
.......##.......
...##########...
..#+++++++++=#..
..#==#====#=-#..
..#==#=++=#=-#..
...#---==-=-#...
..#####--#####..
..#+-#++++#=-#..
..#=-#===-#=-#..
..####=##-####..
....########....
...#++++++++#...
..#==========#..
..############..
"""
SHELF = """
##############
#+++++++++++=#
#=----------=#
#=##########-#
#=-==-==-==--#
#=-==-==-==--#
#=----------=#
#+++++++++++=#
#=##########-#
#=-==-==-==--#
#=-==-==-==--#
#-----------=#
#===========-#
##############
"""
SHIELD = """
..############..
.#wwwwwwwwwwwa#.
.#w##########b#.
.#w#+==--==-#b#.
.#w#+==aa==-#b#.
.#w#+=awwb=-#b#.
.#w#+=abbb=-#b#.
.#w#+==bb==-#b#.
.#w#+==--==-#b#.
.#w#+==--==-#b#.
..#w#==--=-#b#..
..#aw#=--=#bb#..
...#aw####bb#...
....##awbb##....
......####......
"""
PLAYER = """
...##########...
..#tttttttttt#..
.#tttttttttttt#.
.#ttttt#tttttt#.
.#tttt++#ttttt#.
.#tt++===##ttt#.
.#t+========-t#.
.#t=w##==##w-t#.
.#==w##==##w--#.
.#==========--#.
.#===#====#=--#.
.#-===####=---#.
..#----------#..
...##########...
"""
SKULL = """
..##########..
.#++++++++++#.
#+==========-#
#+==========-#
#+=###==###=-#
#+####==####-#
#=####==####-#
#==##====##=-#
#=====##====-#
.#-==####=--#.
..#========#..
..#=##==##-#..
..##########..
"""
SNOUT = """
...##########...
###++++++++++###
#==+========-==#
#-=+========-=-#
#-=+========-=-#
##==##====##=-##
.##=##====##-##.
..#===++++==-#..
..#==+====+=-#..
..#=w=####=w-#..
..#=w=----=w-#..
..#=w======w-#..
...#--------#...
....########....
"""
MONSTER = """
.############.
#++++++==+==-#
#+==+====-=--#
#===-=+=-===-#
#=###====###-#
#=###====###-#
#==#======#=-#
#+====--====-#
#==########=-#
#==#=####=#=-#
#=-#=----=#--#
#------------#
.############.
"""
POT = """
...########...
...#++++++#...
...##====##...
....#====#....
..##======##..
.#+========-#.
#+----------=#
#+=aa====aa=-#
#+=a=a==a=a=-#
#+====aa====-#
#+=a=a==a=a=-#
#+=aa====aa=-#
#=----------=#
.#-========-#.
..##########..
"""
COMMAND = """
##############
#+++++++++++=#
#+-========+-#
#+=########=-#
#+=#ww====#=-#
#+=#==ww==#=-#
#+=#====ww#=-#
#+=#====ww#=-#
#+=#==ww==#=-#
#+=#ww====#=-#
#+=########=-#
#+-========--#
#=----------=#
##############
"""
MUSHROOM = """
......####....
....##++++##..
..##+======-#.
.#+=========-#
#=-----------#
#wwwwwwwwwww#.
.##########...
....####......
..##++++##....
.#=======-#...
#=--------#...
#wwwwwwww#....
.########.....
"""


def sprite(pattern, base, accent="ffcb52", wood="80452c"):
    rgb = bytes.fromhex(base)
    palette = {"#": "1b1927", "w": "fff9e9", "b": "8da3b9", "a": accent, "t": wood,
               "=": base, "+": bytes(c + (255 - c) * 2 // 5 for c in rgb).hex(),
               "-": bytes(c * 2 // 3 for c in rgb).hex()}
    rows = pattern.split()
    width = len(rows[0])
    if max(width, len(rows)) > 16 or any(len(row) != width for row in rows):
        raise ValueError(pattern)
    icon = Image.new("RGBA", (16, 16))
    for y, row in enumerate(rows, (16 - len(rows)) // 2):
        for x, code in enumerate(row, (16 - width) // 2):
            if code != ".":
                icon.putpixel((x, y), (*bytes.fromhex(palette[code]), 255))
    return icon


def blocks():
    # Original miniature block faces for animated or non-square textures.
    for name, color, accent in [
            ("sea_lantern", "67baba", "fffce3"), ("prismarine", "589c8b", "9ad8bc"),
            ("magma_block", "622e33", "ff9226"), ("sculk", "143044", "21b7ac"),
            ("sculk_vein", "294961", "28e0cf"), ("crimson_stem", "824167", "ff5760"),
            ("warped_stem", "266572", "5acfbe")]:
        tile = Image.new("RGBA", (16, 16))
        pen = ImageDraw.Draw(tile)
        pen.rectangle((1, 1, 14, 14), "#" + color, "#18202d")
        ink = "#" + accent
        if name == "sea_lantern":
            pen.rectangle((3, 3, 12, 12), ink, "#a3ede3")
        elif name.endswith("_stem"):
            for x in (4, 8, 12):
                pen.line([(x, 2), (x, x - 1), (x - 2, x + 1), (x - 2, 13)], ink)
        elif name.startswith("sculk"):
            for x, y in [(3, 6), (5, 8), (7, 5), (11, 4), (12, 7), (8, 9), (4, 12), (11, 11)]:
                pen.rectangle((x, y, x + 1, y + 1), ink)
            if name == "sculk_vein":
                pen.line([(2, 11), (8, 5), (10, 7), (13, 4)], ink, 2)
        else:
            for x, y in [(3, 3), (9, 3), (6, 7), (3, 11), (9, 11)]:
                pen.rectangle((x, y, x + 3, y + 1), ink)
                pen.point((x + 4, y + 2), ink)
        yield name, tile


def catalog():
    yield "chest", sprite(CHEST, "dc9133", "adbbcc")
    yield "trapped_chest", sprite(CHEST, "bd6a32", "ff3030")
    yield "ender_chest", sprite(CHEST, "305268", "5cebad")
    yield "shield", sprite(SHIELD, "c48441")
    yield "decorated_pot", sprite(POT, "be5a41", "ffbb6e")
    for prefix, color in COPPER.items():
        yield prefix + "copper_chest", sprite(CHEST, color)
        yield prefix + "copper_golem_statue", sprite(GOLEM, color)
    yield "player_head", sprite(PLAYER, "efad74", wood="613448")
    yield "zombie_head", sprite(PLAYER, "88b04f", wood="415d41")
    yield "creeper_head", sprite(MONSTER, "64c44a")
    yield "piglin_head", sprite(SNOUT, "f2a187")
    dragon = sprite(SNOUT.replace("##====##", "aa====aa"), "53496e", "ed66fe")
    pen = ImageDraw.Draw(dragon)
    for x in (3, 11):
        pen.rectangle((x, 0, x + 1, 3), "#afa8d1")
    yield "dragon_head", dragon
    yield "skeleton_skull", sprite(SKULL, "dedcca")
    yield "wither_skeleton_skull", sprite(SKULL, "626474")
    for name, color in WOOL.items():
        yield name + "_banner", sprite(BANNER, color, wood="bb8054")
    for name, color in WOOL.items():
        yield name + "_bed", sprite(BED, color)
    yield "straw_bed", sprite(BED.replace("wwww", "++++"), "d3a745")
    for name, color in WOOD.items():
        yield name + "_shelf", sprite(SHELF, color)
    for prefix, color in [("", "e59857"), ("chain_", "5bb798"), ("repeating_", "a475cc")]:
        yield prefix + "command_block", sprite(COMMAND, color)
    yield "shelf_mushroom", sprite(MUSHROOM, "d57644")
    yield from blocks()


def generate(preview=None):
    icons = dict(catalog())
    columns = 10
    rows = (len(icons) + columns - 1) // columns
    sheet = Image.new("RGBA", (16 * columns, 16 * rows))
    board = Image.new("RGB", (160 * columns, 80 * rows), "#ecebe6")
    board.paste("#18212c", (80 * columns, 0, board.width, board.height))
    for i, icon in enumerate(icons.values()):
        x, y = i % columns, i // columns
        sheet.paste(icon, (x * 16, y * 16))
        enlarged = icon.resize((64, 64), Image.Resampling.NEAREST)
        for col in (x, x + columns):
            board.paste(enlarged, (col * 80 + 8, y * 80 + 8), enlarged)
    (ROOT / "item").mkdir(exist_ok=True)
    sheet.save(ROOT / "item/icons.png", optimize=True)
    names = list(icons) + ["-"] * (columns * rows - len(icons))
    lines = [" ".join(names[i:i + columns]) for i in range(0, len(names), columns)]
    (ROOT / "item/icons.txt").write_bytes(("\n".join(lines) + "\n").encode())
    if preview:
        board.save(preview)


if __name__ == "__main__":
    generate(sys.argv[1] if len(sys.argv) > 1 else None)
