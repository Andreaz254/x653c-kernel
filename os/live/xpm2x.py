# Make XPM pictures with one character per pixel twice as large, in place.
import re
import sys

for name in sys.argv[1:]:
    text = open(name).read()
    rows = re.findall(r'"([^"]*)"', text)
    w, h, colors, cpp = map(int, rows[0].split()[:4])
    pixels = rows[1 + colors:]
    assert cpp == 1 and len(pixels) == h and all(len(p) == w for p in pixels), name
    out = [f"{w * 2} {h * 2} {colors} 1"] + rows[1:1 + colors]
    for p in pixels:
        out += ["".join(c * 2 for c in p)] * 2
    with open(name, "w") as f:
        f.write("/* XPM */\nstatic char * image[] = {\n" + ",\n".join(f'"{r}"' for r in out) + "};\n")
