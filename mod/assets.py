# Przygotowuje czcionkę i ikony moda. Uruchamiane ręcznie, wynik jest w mod/res.
# Użycie: python mod/assets.py <folder z Inter-Medium.ttf i Inter-Bold.ttf>   (wymaga fontTools i Pillow)
import json, math, os, sys
from fontTools import subset
from fontTools.ttLib import TTFont
from PIL import Image, ImageDraw

root = os.path.join(os.path.dirname(os.path.abspath(__file__)), "res", "assets", "zorza")
for d in ("font", "textures/icon"): os.makedirs(os.path.join(root, d), exist_ok=True)
SIZES = [*range(9, 31), 32, 34, 36, 40, 44, 48, 56, 64, 80, 96, 128, 160]  # takie same jak w Pen.java
chars = [*range(0x20, 0x7F), *range(0xA0, 0x180), 0x2013, 0x2014, 0x2018, 0x2019, 0x201C, 0x201D, 0x201E, 0x2022, 0x2026, 0x2190, 0x2192, 0x2605]
for key, name in (("r", "Medium"), ("b", "Bold")):
    f = TTFont(os.path.join(sys.argv[1], f"Inter-{name}.ttf"))
    print(name, [str(f["name"].getName(i, 3, 1)) for i in (0, 5, 13)])
    o = subset.Options(); o.layout_features = []; o.hinting = False; o.name_IDs = [0, 13, 14]
    s = subset.Subsetter(o); s.populate(unicodes=chars); s.subset(f)
    f.save(os.path.join(root, "font", f"ui_{key}.ttf"))
    for n in SIZES:
        p = [{"type": "space", "advances": {" ": round(n * 0.28, 2)}}, {"type": "ttf", "file": f"zorza:ui_{key}.ttf", "size": n, "oversample": 1, "shift": [0, 0], "skip": " "}]
        json.dump({"providers": p}, open(os.path.join(root, "font", f"{key}{n}.json"), "w"))

K = 8; N = 48 * K; W = 4 * K
def icon(name, paint):
    im = Image.new("L", (N, N), 0); d = ImageDraw.Draw(im); q = lambda *a: [v * K for v in a]
    line = lambda *p, w=W: (d.line(q(*p), 255, w, "curve"), [d.ellipse([p[i]*K-w/2, p[i+1]*K-w/2, p[i]*K+w/2, p[i+1]*K+w/2], 255) for i in range(0, len(p), 2)])
    ring = lambda x, y, r, a=0, b=360: d.arc(q(x-r, y-r, x+r, y+r), a, b, 255, W)
    box = lambda x, y, x2, y2, r=3, fill=None: d.rounded_rectangle(q(x, y, x2, y2), r * K, 255 if fill else None, 255, W)
    dot = lambda x, y, r: d.ellipse(q(x-r, y-r, x+r, y+r), 255)
    paint(line, ring, box, dot, d, q)
    a = im.resize((48, 48), Image.LANCZOS); out = Image.new("RGBA", (48, 48), (255, 255, 255, 0)); out.putalpha(a)
    f = os.path.join(root, "textures/icon", name + ".png"); out.save(f, optimize=True)
    json.dump({"texture": {"blur": True, "clamp": True}}, open(f + ".mcmeta", "w"))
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

# Krajobraz w menu głównym: dwa pasma gór i las, rysowane w 2x i zmniejszane.
import random
random.seed(7); w, h = 3200, 720
def ridge(base, rough, seed):
    rnd = random.Random(seed); pts = [base + rnd.uniform(-rough, rough) for _ in range(6)]
    step = rough
    while len(pts) < w // 12:
        step *= 0.52; pts = [v for a, b in zip(pts, pts[1:]) for v in (a, (a + b) / 2 + rnd.uniform(-step, step))] + [pts[-1]]
    return [(i * w / (len(pts) - 1), v) for i, v in enumerate(pts)]
land = Image.new("RGBA", (w, h), (0, 0, 0, 0)); d = ImageDraw.Draw(land)
d.polygon([(0, h), *ridge(210, 130, 3), (w, h)], (24, 38, 66, 255)); d.polygon([(0, h), *ridge(390, 90, 11), (w, h)], (13, 22, 42, 255))
ground = ridge(600, 22, 5)
d.polygon([(0, h), *ground, (w, h)], (5, 8, 17, 255))
x = -20
while x < w + 20:
    y = ground[max(0, min(len(ground) - 1, int(x / w * (len(ground) - 1))))][1] + 12; t = random.uniform(70, 190); r = t * 0.21
    for i in range(5):
        a, b = y - t * (1 - i * 0.16), y - t * (0.62 - i * 0.155); q = r * (0.42 + i * 0.145)
        d.polygon([(x, a), (x - q, b), (x + q, b)], (5, 8, 17, 255))
    x += random.uniform(16, 62)
f = os.path.join(root, "textures", "land.png"); land.resize((w // 2, h // 2), Image.LANCZOS).quantize(64, method=Image.Quantize.FASTOCTREE).save(f, optimize=True)
json.dump({"texture": {"blur": True, "clamp": True}}, open(f + ".mcmeta", "w"))
