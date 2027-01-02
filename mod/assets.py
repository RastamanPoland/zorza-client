# Przygotowuje czcionkę i ikony moda. Uruchamiane ręcznie, wynik jest w mod/res.
# Użycie: python mod/assets.py [folder z Inter-Medium.ttf i Inter-Bold.ttf]   (wymaga fontTools i Pillow; bez folderu robi same ikony)
import json, math, os, sys
from fontTools import subset
from fontTools.ttLib import TTFont
from PIL import Image, ImageDraw

root = os.path.join(os.path.dirname(os.path.abspath(__file__)), "res", "assets", "zorza")
for d in ("font", "textures"): os.makedirs(os.path.join(root, d), exist_ok=True)
SIZES = [*range(9, 31), 32, 34, 36, 40, 44, 48, 56, 64, 80, 96, 128, 160]  # takie same jak w Pen.java
chars = [*range(0x20, 0x7F), *range(0xA0, 0x180), 0x2013, 0x2014, 0x2018, 0x2019, 0x201C, 0x201D, 0x201E, 0x2022, 0x2026, 0x2190, 0x2192, 0x2605]
for key, name in (("r", "Medium"), ("b", "Bold")) if len(sys.argv) > 1 else ():
    f = TTFont(os.path.join(sys.argv[1], f"Inter-{name}.ttf"))
    print(name, [str(f["name"].getName(i, 3, 1)) for i in (0, 5, 13)])
    o = subset.Options(); o.layout_features = []; o.hinting = False; o.name_IDs = [0, 13, 14]
    s = subset.Subsetter(o); s.populate(unicodes=chars); s.subset(f)
    f.save(os.path.join(root, "font", f"ui_{key}.ttf"))
    for n in SIZES:
        p = [{"type": "space", "advances": {" ": round(n * 0.28, 2)}}, {"type": "ttf", "file": f"zorza:ui_{key}.ttf", "size": n, "oversample": 1, "shift": [0, 0], "skip": " "}]
        json.dump({"providers": p}, open(os.path.join(root, "font", f"{key}{n}.json"), "w"))

K = 16; N = 48 * K; W = 4 * K
ICONS = []
def icon(name, paint):
    im = Image.new("L", (N, N), 0); d = ImageDraw.Draw(im); q = lambda *a: [v * K for v in a]
    line = lambda *p, w=W: (d.line(q(*p), 255, w, "curve"), [d.ellipse([p[i]*K-w/2, p[i+1]*K-w/2, p[i]*K+w/2, p[i+1]*K+w/2], 255) for i in range(0, len(p), 2)])
    ring = lambda x, y, r, a=0, b=360: d.arc(q(x-r, y-r, x+r, y+r), a, b, 255, W)
    box = lambda x, y, x2, y2, r=3, fill=None: d.rounded_rectangle(q(x, y, x2, y2), r * K, 255 if fill else None, 255, W)
    dot = lambda x, y, r: d.ellipse(q(x-r, y-r, x+r, y+r), 255)
    paint(line, ring, box, dot, d, q)
    ICONS.append((name, im))
icon("fps", lambda l, r, b, o, d, q: (r(24, 28, 17, 155, 385), l(24, 28, 33, 18), o(24, 28, 4)))
icon("ping", lambda l, r, b, o, d, q: [l(x, 40, x, y, w=6*K) for x, y in ((9, 32), (19, 25), (29, 17), (39, 9))])
icon("cps", lambda l, r, b, o, d, q: (b(13, 6, 35, 42, 11), l(24, 8, 24, 20), l(14, 21, 34, 21)))
icon("coords", lambda l, r, b, o, d, q: (r(24, 24, 15), l(24, 5, 24, 13), l(24, 35, 24, 43), l(5, 24, 13, 24), l(35, 24, 43, 24), o(24, 24, 3.5)))
icon("biome", lambda l, r, b, o, d, q: (l(24, 6, 11, 25, 37, 25, 24, 6), l(20, 20, 8, 36, 40, 36, 28, 20), l(24, 36, 24, 43)))
icon("keys", lambda l, r, b, o, d, q: (b(17, 6, 31, 20), b(3, 24, 16, 38), b(18, 24, 30, 38), b(32, 24, 45, 38)))
icon("armor", lambda l, r, b, o, d, q: l(24, 5, 39, 11, 39, 24, 34, 35, 24, 43, 14, 35, 9, 24, 9, 11, 24, 5))
icon("effects", lambda l, r, b, o, d, q: (l(18, 6, 30, 6), l(20, 7, 20, 18, 9, 35, 12, 42, 36, 42, 39, 35, 28, 18, 28, 7), l(14, 31, 34, 31)))
icon("clock", lambda l, r, b, o, d, q: (r(24, 24, 18), l(24, 13, 24, 24, 32, 29)))
icon("session", lambda l, r, b, o, d, q: (l(12, 6, 36, 6), l(12, 42, 36, 42), l(15, 7, 15, 14, 33, 34, 33, 41), l(33, 7, 33, 14, 15, 34, 15, 41)))
icon("zoom", lambda l, r, b, o, d, q: (r(20, 20, 14), l(31, 31, 42, 42), l(14, 20, 26, 20), l(20, 14, 20, 26)))
icon("sprint", lambda l, r, b, o, d, q: (l(10, 10, 23, 24, 10, 38), l(25, 10, 38, 24, 25, 38)))
icon("gear", lambda l, r, b, o, d, q: (r(24, 24, 8), [l(24+14*math.cos(a), 24+14*math.sin(a), 24+18*math.cos(a), 24+18*math.sin(a), w=6*K) for a in [i*math.pi/4 for i in range(8)]], r(24, 24, 14)))
icon("user", lambda l, r, b, o, d, q: (r(24, 16, 8), r(24, 42, 16, 180, 360), l(8, 42, 40, 42)))
icon("users", lambda l, r, b, o, d, q: (r(18, 17, 7), r(18, 41, 13, 180, 360), l(5, 41, 31, 41), r(32, 17, 7, 270, 90), r(31, 41, 13, 290, 360), l(37, 41, 44, 41)))
icon("globe", lambda l, r, b, o, d, q: (r(24, 24, 18), l(6, 24, 42, 24), d.ellipse(q(15, 6, 33, 42), None, 255, W)))
icon("access", lambda l, r, b, o, d, q: (r(24, 24, 18), o(24, 14, 2.6), l(14, 20, 24, 22, 34, 20), l(24, 22, 24, 28, 19, 36), l(24, 28, 29, 36)))
icon("compass", lambda l, r, b, o, d, q: (r(24, 24, 18), d.polygon(q(32, 16, 27, 27, 16, 32, 21, 21), 255)))
icon("speed", lambda l, r, b, o, d, q: (l(5, 15, 17, 15), l(3, 24, 14, 24), l(5, 33, 17, 33), l(24, 10, 40, 24, 24, 38)))
icon("day", lambda l, r, b, o, d, q: (b(7, 10, 41, 41, 5), l(7, 20, 41, 20), l(16, 5, 16, 13), l(32, 5, 32, 13), o(24, 30, 4)))
icon("count", lambda l, r, b, o, d, q: (l(24, 5, 41, 14, 41, 34, 24, 43, 7, 34, 7, 14, 24, 5), l(7, 14, 24, 23, 41, 14), l(24, 23, 24, 43)))
icon("target", lambda l, r, b, o, d, q: (r(24, 38, 25, 222, 318), r(24, 10, 25, 42, 138), o(24, 24, 5.5)))
icon("light", lambda l, r, b, o, d, q: (r(24, 19, 13, 130, 410), l(16, 29, 18, 35, 30, 35, 32, 29), l(20, 42, 28, 42)))
icon("death", lambda l, r, b, o, d, q: (r(24, 21, 15, 130, 410), l(14, 32, 14, 41, 34, 41, 34, 32), o(18, 22, 3.6), o(30, 22, 3.6), l(21, 35, 21, 41), l(27, 35, 27, 41)))
icon("memory", lambda l, r, b, o, d, q: (b(11, 11, 37, 37, 4), b(19, 19, 29, 29, 2), [(l(x, 4, x, 10), l(x, 38, x, 44), l(4, x, 10, x), l(38, x, 44, x)) for x in (18, 30)]))
icon("server", lambda l, r, b, o, d, q: (b(6, 8, 42, 22, 4), b(6, 26, 42, 40, 4), o(14, 15, 2.6), o(14, 33, 2.6), l(24, 15, 34, 15), l(24, 33, 34, 33)))
icon("crosshair", lambda l, r, b, o, d, q: (l(24, 6, 24, 17), l(24, 31, 24, 42), l(6, 24, 17, 24), l(31, 24, 42, 24), o(24, 24, 3)))
icon("outline", lambda l, r, b, o, d, q: [l(*p) for p in ((7, 16, 7, 7, 16, 7), (32, 7, 41, 7, 41, 16), (41, 32, 41, 41, 32, 41), (16, 41, 7, 41, 7, 32))] + [b(17, 17, 31, 31, 2, True)])
icon("bright", lambda l, r, b, o, d, q: (r(24, 24, 8), [l(24+14*math.cos(a), 24+14*math.sin(a), 24+19*math.cos(a), 24+19*math.sin(a)) for a in [i*math.pi/4 for i in range(8)]]))
icon("fire", lambda l, r, b, o, d, q: (l(25, 5, 28, 14, 36, 22, 38, 31, 33, 40, 24, 43, 15, 40, 10, 31, 13, 22, 18, 26, 20, 15, 25, 5), l(24, 30, 28, 36, 24, 42, 20, 36, 24, 30)))
icon("scores", lambda l, r, b, o, d, q: (b(8, 8, 40, 40, 4), l(16, 18, 32, 18), l(16, 25, 32, 25), l(16, 32, 25, 32), l(5, 43, 43, 5)))

icon("waypoint", lambda l, r, b, o, d, q: (r(24, 19, 13, 150, 390), l(12.7, 25.5, 24, 43), l(35.3, 25.5, 24, 43), o(24, 19, 4.5)))
icon("freelook", lambda l, r, b, o, d, q: (r(24, 24, 6), r(24, 24, 18, 200, 340), r(24, 24, 18, 20, 160), l(41, 9, 41, 18, 32, 18), l(7, 39, 7, 30, 16, 30)))
icon("hitbox", lambda l, r, b, o, d, q: (b(13, 5, 35, 43, 1), o(24, 15, 4), l(24, 20, 24, 30), l(24, 30, 20, 37), l(24, 30, 28, 37)))
icon("combo", lambda l, r, b, o, d, q: (l(38, 6, 16, 28), l(10, 22, 22, 34), l(15, 30, 7, 41), l(30, 34, 42, 34), l(36, 28, 36, 40)))
icon("reach", lambda l, r, b, o, d, q: (l(6, 24, 42, 24), l(13, 16, 5, 24, 13, 32), l(35, 16, 43, 24, 35, 32)))
icon("food", lambda l, r, b, o, d, q: (l(14, 6, 14, 42), l(8, 6, 8, 17, 20, 17, 20, 6), l(34, 42, 34, 6, 27, 14, 27, 26, 34, 26)))
icon("arrows", lambda l, r, b, o, d, q: (l(8, 40, 38, 10), l(26, 8, 40, 8, 40, 22), l(8, 30, 8, 40, 18, 40)))
icon("time", lambda l, r, b, o, d, q: (r(20, 24, 13, 40, 320), r(33, 24, 13, 130, 230), l(38, 8, 38, 16), l(34, 12, 42, 12)))
icon("rain", lambda l, r, b, o, d, q: (r(17, 18, 9, 100, 290), r(29, 16, 10, 200, 430), l(15, 27, 33, 26), l(16, 34, 13, 42), l(25, 34, 22, 42), l(34, 34, 31, 42)))
icon("pumpkin", lambda l, r, b, o, d, q: (d.ellipse(q(5, 13, 43, 42), None, 255, W), l(24, 13, 24, 6, 29, 5), l(14, 24, 19, 24), l(29, 24, 34, 24), l(15, 32, 21, 35, 27, 35, 33, 32)))
icon("boss", lambda l, r, b, o, d, q: (b(4, 28, 44, 38, 4), l(10, 33, 26, 33), l(12, 20, 9, 9, 18, 14, 24, 7, 30, 14, 39, 9, 36, 20, 12, 20)))
icon("chattime", lambda l, r, b, o, d, q: (l(8, 8, 40, 8, 40, 34, 22, 34, 13, 42, 13, 34, 8, 34, 8, 8), l(24, 14, 24, 21, 30, 24)))
icon("chatcopy", lambda l, r, b, o, d, q: (b(16, 6, 41, 31, 4), l(10, 17, 7, 17, 7, 41, 31, 41, 31, 38), l(23, 14, 34, 14), l(23, 22, 31, 22)))
icon("tabping", lambda l, r, b, o, d, q: (l(6, 12, 24, 12), l(6, 24, 24, 24), l(6, 36, 24, 36), l(32, 38, 32, 30), l(41, 38, 41, 14)))
icon("ownname", lambda l, r, b, o, d, q: (b(6, 6, 42, 18, 4), l(14, 12, 34, 12), r(24, 28, 5), r(24, 45, 12, 190, 350)))
icon("toasts", lambda l, r, b, o, d, q: (l(11, 34, 37, 34, 33, 28, 33, 18), r(24, 18, 9, 180, 360), l(15, 18, 15, 28, 11, 34), l(21, 41, 27, 41), l(5, 43, 43, 5)))
icon("damage", lambda l, r, b, o, d, q: (d.polygon(q(*[v for i in range(16) for v in (20 + (17 if i % 2 == 0 else 10) * math.sin(i * math.pi / 8), 26 - (17 if i % 2 == 0 else 10) * math.cos(i * math.pi / 8))]), None, 255, 3 * K), l(34, 9, 44, 9), l(16, 26, 24, 26)))
icon("hearts", lambda l, r, b, o, d, q: (d.ellipse(q(10, 4, 25, 19), 255), d.ellipse(q(23, 4, 38, 19), 255), d.polygon(q(12, 16, 36, 16, 24, 29), 255), d.rectangle(q(19, 10, 29, 17), 255), r(24, 48, 13, 200, 340)))
icon("lightgrid", lambda l, r, b, o, d, q: (b(5, 5, 43, 43, 3), l(5, 18, 43, 18), l(5, 31, 43, 31), l(18, 5, 18, 43), l(31, 5, 31, 43), d.rectangle(q(18, 18, 31, 31), 255)))
# ikonki waypointów (czaszka, ogień i jedzenie są wspólne z dodatkami)
icon("w_home", lambda l, r, b, o, d, q: (l(5, 24, 24, 7, 43, 24), l(11, 20, 11, 41, 37, 41, 37, 20), l(20, 41, 20, 29, 28, 29, 28, 41)))
icon("w_star", lambda l, r, b, o, d, q: d.polygon(q(*[v for i in range(10) for v in (24 + (20 if i % 2 == 0 else 8.5) * math.sin(i * math.pi / 5), 25 - (20 if i % 2 == 0 else 8.5) * math.cos(i * math.pi / 5))]), 255))
icon("w_heart", lambda l, r, b, o, d, q: (d.ellipse(q(5, 8, 25, 28), 255), d.ellipse(q(23, 8, 43, 28), 255), d.polygon(q(7.5, 24, 40.5, 24, 24, 42), 255), d.rectangle(q(17, 17, 31, 25), 255)))
icon("w_flag", lambda l, r, b, o, d, q: (l(11, 5, 11, 43), d.polygon(q(11, 6, 41, 15, 11, 26), 255)))
icon("w_pick", lambda l, r, b, o, d, q: (l(9, 41, 31, 17), l(14, 8, 25, 9, 34, 14, 39, 23, 40, 34)))
icon("w_sword", lambda l, r, b, o, d, q: (l(41, 7, 18, 30, w=6 * K), l(10, 26, 22, 38), l(15, 33, 7, 41)))
icon("w_chest", lambda l, r, b, o, d, q: (b(6, 10, 42, 40, 4), l(6, 23, 42, 23), d.rectangle(q(20, 19, 28, 29), 255)))
icon("w_gem", lambda l, r, b, o, d, q: (l(14, 8, 34, 8, 43, 19, 24, 42, 5, 19, 14, 8), l(5, 19, 43, 19), l(17, 19, 24, 42, 31, 19)))
icon("w_portal", lambda l, r, b, o, d, q: (b(9, 4, 39, 44, 2), d.ellipse(q(18, 13, 30, 35), None, 255, W)))
icon("w_bed", lambda l, r, b, o, d, q: (l(5, 11, 5, 39), l(5, 32, 43, 32, 43, 39), l(18, 22, 37, 22, 43, 27, 43, 32), o(12, 24, 4)))
icon("w_tree", lambda l, r, b, o, d, q: (d.polygon(q(24, 4, 38, 21, 10, 21), 255), d.polygon(q(24, 13, 42, 35, 6, 35), 255), l(24, 35, 24, 43)))
icon("w_cave", lambda l, r, b, o, d, q: (l(4, 40, 16, 14, 23, 22, 30, 8, 44, 40, 4, 40), d.pieslice(q(17, 28, 33, 52), 180, 360, 255)))
icon("search", lambda l, r, b, o, d, q: (r(20, 20, 13), l(30, 30, 41, 41)))
icon("trash", lambda l, r, b, o, d, q: (l(8, 13, 40, 13), l(18, 13, 18, 7, 30, 7, 30, 13), l(12, 13, 15, 42, 33, 42, 36, 13), l(21, 21, 21, 34), l(27, 21, 27, 34)))
icon("edit", lambda l, r, b, o, d, q: l(9, 39, 11, 29, 32, 8, 40, 16, 19, 37, 9, 39))
icon("look", lambda l, r, b, o, d, q: (r(24, 24, 18), o(16, 19, 3), o(27, 14, 3), o(34, 23, 3), o(18, 31, 3)))
icon("screen", lambda l, r, b, o, d, q: (b(5, 8, 43, 34, 4), l(16, 41, 32, 41), l(24, 34, 24, 41)))
icon("plus", lambda l, r, b, o, d, q: (l(24, 9, 24, 39), l(9, 24, 39, 24)))
icon("back", lambda l, r, b, o, d, q: (l(39, 24, 9, 24), l(20, 12, 8, 24, 20, 36)))

# Arkusze: ikona w każdej wielkości osobno i koła o promieniach 1-48, rysowane potem piksel w piksel.
ICON_SIZES = [12, 14, 16, 18, 20, 22, 24, 28, 32, 36, 40, 48, 56, 64, 80, 96]
for n in ICON_SIZES:
    sheet = Image.new("RGBA", (n * 8, n * ((len(ICONS) + 7) // 8)), (255, 255, 255, 0))
    for i, (_, im) in enumerate(ICONS):
        cell = Image.new("RGBA", (n, n), (255, 255, 255, 0)); cell.putalpha(im.resize((n, n), Image.LANCZOS)); sheet.paste(cell, (i % 8 * n, i // 8 * n))
    sheet.convert("LA").save(os.path.join(root, "textures", f"icons_{n}.png"), optimize=True)
disc = Image.new("RGBA", (768, 576), (255, 255, 255, 0))
for r in range(1, 49):
    im = Image.new("L", (r * 32, r * 32), 0); ImageDraw.Draw(im).ellipse((0, 0, r * 32 - 1, r * 32 - 1), 255)
    cell = Image.new("RGBA", (r * 2, r * 2), (255, 255, 255, 0)); cell.putalpha(im.resize((r * 2, r * 2), Image.BOX)); disc.paste(cell, ((r - 1) % 8 * 96, (r - 1) // 8 * 96))
disc.convert("LA").save(os.path.join(root, "textures", "disc.png"), optimize=True)
# Kompas: pełne koło i strzałka w górę; „blur” wygładza je przy zmianie wielkości i obracaniu.
im = Image.new("L", (256 * 8, 128 * 8), 0); d = ImageDraw.Draw(im)
d.ellipse((16, 16, 128 * 8 - 17, 128 * 8 - 17), 255)
d.polygon([(a + 128) * 8 if i % 2 == 0 else a * 8 for i, a in enumerate((64, 8, 108, 116, 64, 92, 20, 116))], 255)
cell = Image.new("RGBA", (256, 128), (255, 255, 255, 0)); cell.putalpha(im.resize((256, 128), Image.BOX))
cell.convert("LA").save(os.path.join(root, "textures", "compass.png"), optimize=True)
open(os.path.join(root, "textures", "compass.png.mcmeta"), "w", newline="\n").write('{"texture": {"blur": true, "clamp": true}}\n')
java = os.path.join(os.path.dirname(os.path.abspath(__file__)), "src", "pl", "zorza", "mod", "Icons.java")
open(java, "w", encoding="utf-8", newline="\n").write("package pl.zorza.mod;\n\nimport java.util.List;\n\n/** Tworzone przez mod/assets.py. Kolejność ikon w arkuszach. */\nfinal class Icons {\n    static final int[] SIZES = {" + ", ".join(map(str, ICON_SIZES)) + "};\n    static final List<String> NAMES = List.of(" + ", ".join(f'"{n}"' for n, _ in ICONS) + ");\n}\n")

# Krajobraz w menu głównym: dwa pasma gór i las, rysowane w 2x i zmniejszane.
import random
random.seed(7); Z = 2.4; w, h = 7680, 1728
def ridge(base, rough, seed):
    rnd = random.Random(seed); base *= Z; rough *= Z; pts = [base + rnd.uniform(-rough, rough) for _ in range(6)]
    step = rough
    while len(pts) < w // 29:
        step *= 0.52; pts = [v for a, b in zip(pts, pts[1:]) for v in (a, (a + b) / 2 + rnd.uniform(-step, step))] + [pts[-1]]
    return [(i * w / (len(pts) - 1), v) for i, v in enumerate(pts)]
land = Image.new("RGBA", (w, h), (0, 0, 0, 0)); d = ImageDraw.Draw(land)
d.polygon([(0, h), *ridge(210, 130, 3), (w, h)], (24, 38, 66, 255)); d.polygon([(0, h), *ridge(390, 90, 11), (w, h)], (13, 22, 42, 255))
ground = ridge(600, 22, 5)
d.polygon([(0, h), *ground, (w, h)], (5, 8, 17, 255))
x = -48
while x < w + 48:
    y = ground[max(0, min(len(ground) - 1, int(x / w * (len(ground) - 1))))][1] + 29; t = random.uniform(168, 456); r = t * 0.21
    for i in range(5):
        a, b = y - t * (1 - i * 0.16), y - t * (0.62 - i * 0.155); q = r * (0.42 + i * 0.145)
        d.polygon([(x, a), (x - q, b), (x + q, b)], (5, 8, 17, 255))
    x += random.uniform(38, 149)
f = os.path.join(root, "textures", "land.png"); land.resize((w // 2, h // 2), Image.LANCZOS).quantize(64, method=Image.Quantize.FASTOCTREE).save(f, optimize=True)
json.dump({"texture": {"blur": True, "clamp": True}}, open(f + ".mcmeta", "w"))
