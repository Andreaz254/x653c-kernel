#!/usr/bin/env python3
"""Point the colours inside a system APK at MAKELI's switchable palette.

usage: patch.py <in.apk> <out.apk> [--list] [--keep REGEX] [--accent-only]
                [--set name=entry,name=entry]
Literal colours in resources.arsc and in binary XML become references to
spare colours of the Android framework (its car_* ones), which the overlays
from palette.py set. Sizes and code do not change. AndroidManifest.xml is
never touched: Android 9 checks its digest even for system apps.
"""
import os, re, struct, subprocess, sys, zipfile, zlib

# framework colour ids (Android 9)
TEXT, CARD, BG, TEXT2, ACCENT, BAR, LINE, ON = range(0x01060059, 0x01060061)
NAMES = {TEXT: 'text', CARD: 'card', BG: 'bg', TEXT2: 'text2', ACCENT: 'accent', BAR: 'bar', LINE: 'line', ON: 'on'}

BARS = re.compile(r'(action_?bar|tool_?bar|title_?bar|status_?bar)\w*(bg|background)|(bg|background)\w*(action_?bar|tool_?bar)|^(color_?)?primary(_?dark)?(_color)?$|statusbar_color|status_bar_color')
KEEP = re.compile(r'error|alert|warn|delete|_del\b|dullred|_red|red_|^red|battery|sim_|incall|call_|answer|decline|hang|rose|gold|yellow|orange|avatar|letter|chart|gradient|widget|wallpaper|scrim|shadow|logo|google|suw_|car_|tv_|holo|picker_color|mask|transparent|keyguard|lock_|punched|charing|face|finger|fp_')
FRONT = re.compile(r'text|txt|word|title(?!.*(bg|background))|icon|hint|foreground|label|summary|cursor|font|tint')
BACK = re.compile(r'bg|bkg|background|panel|card|surface|window|floating|popup|menu_bg|bar_color|divider|line|stroke|btn(?!.*text)|button(?!.*(text|txt))')
CARDS = re.compile(r'dialog|popup|menu|card|btn|button|edit|floating|panel')
LINES = re.compile(r'divider|line|stroke|ripple|track|border')

# Flat background images that become a palette colour, and light rounded ones
# that are redrawn dark (an image cannot follow the palette).
SWAP = {'os_actionbar_bg': BAR, 'os_actionbar_statusbar_bg': BAR, 'bottom_bg': CARD, 'os_switchbar_bg': CARD,
        'bg_bt_bottom': CARD, 'os_float_bottom_bg': CARD}
DARKEN = {'dropdown_background', 'os_btn_bg', 'os_edittext_bg', 'os_search_bg', 'os_search_bg_blue', 'os_search_button_bg',
          'os_search_edit_bg', 'overflow_menu_bg', 'os_main_search_bg', 'et_bg'}
DARK = (27, 32, 40)

# Android's own white, black and grey, used by reference
PLAIN = {0x0106000b: 0xffffffff, 0x0106000c: 0xff000000, 0x01060000: 0xffaaaaaa}

# Attributes to add to layouts of apps whose theme sits in the manifest:
# layout -> tag (or id) -> {attribute: palette colour}. '^' is the outer view.
B, C, H = 0x010100d4, 0x01010098, 0x010100f5     # background, textColor, layout_height (-1: fill)
ADD = {'layout/settings_main_dashboard': {'TextView': {C: TEXT2}},
       'layout/stk_menu_list': {'^': {B: BG, H: -1}, 'TextView': {C: TEXT}},
       'layout/stk_menu_item': {'TextView': {C: TEXT}}, 'layout/stk_menu_item2': {'TextView': {C: TEXT}},
       'layout/stk_input': {'^': {B: BG, H: -1}, 'TextView': {C: TEXT}, 'com.android.stk.ListenerKeyBackEditText': {C: TEXT}}}
ATTR = {B: 'background', C: 'textColor', H: 'layout_height'}

A_TEXT = {0x01010098, 0x01010099, 0x0101009a, 0x0101009b, 0x01010036, 0x01010038, 0x01010212, 0x01010429, 0x0101030f}
A_BACK = {0x010100d4, 0x01010031, 0x01010054}
A_BAR = {0x01010433, 0x01010434, 0x01010451}
A_NAV = {0x01010452}
A_LIGHT = {0x010104e0, 0x0101056c}          # windowLightStatusBar / NavigationBar
A_TINT = {0x01010121, 0x0101046b, 0x01010404, 0x01010405, 0x01010406}

def slot(name, argb, attr=0):
    """Palette entry for a colour, or None to leave it."""
    a = argb >> 24; r, g, b = (argb >> 16 & 255) / 255, (argb >> 8 & 255) / 255, (argb & 255) / 255
    name = name.lower(); hi, lo = max(r, g, b), min(r, g, b); l = (hi + lo) / 2
    if a == 0: return None
    if attr in A_BAR or BARS.search(name): return BAR if a > 0x80 else None
    if attr in A_NAV: return BG if a > 0x80 else None
    if KEEP.search(name): return None
    if hi - lo >= .22: return ACCENT if a >= 0x99 else None
    front = attr in A_TEXT or attr in A_TINT or (attr not in A_BACK and bool(FRONT.search(name)))
    back = attr in A_BACK or (not front and bool(BACK.search(name)))
    if l < .5:                                   # dark grey or black
        if a < 0x30: return LINE if LINES.search(name) else None
        if front or not (back or 'dark' in name or 'black' in name): return TEXT if a >= 0xc0 and l < .3 else TEXT2
        return None
    if a < 0x80 or front: return None            # white glass and white text stay
    if LINES.search(name) or l < .88: return LINE if back or LINES.search(name) else None
    if 'white' in name and not back: return None
    return CARD if CARDS.search(name) else BG

class Patch:
    def __init__(self, keep, show, accent, fixed):
        self.fixed = {k: next(s for s in NAMES if NAMES[s] == v) for k, v in (x.split('=') for x in fixed.split(',') if x)}
        self.n = 0; self.accent = accent; self.keep = re.compile(keep) if keep else None; self.show = show
    def value(self, d, o, name, attr=0):
        """d[o:o+8] is a Res_value."""
        t, v = d[o + 3], struct.unpack_from('<I', d, o + 4)[0]
        if t == 0x12 and attr in A_LIGHT and v and not self.accent: struct.pack_into('<I', d, o + 4, 0); self.n += 1; return
        plain = t == 1 and v in PLAIN and (attr or name in self.fixed)
        if plain: v = PLAIN[v]
        if not (plain or 0x1c <= t <= 0x1f) or (self.keep and self.keep.search(name)): return
        s = slot(name, v, attr)
        if self.accent and s != ACCENT: s = None
        s = self.fixed.get(name, s)
        if s:
            d[o + 3] = 1; struct.pack_into('<I', d, o + 4, s); self.n += 1
            if self.show: print('%08x %-7s %s %x' % (v, NAMES[s], name, attr))
        elif self.show: print('%08x -       %s %x' % (v, name, attr))

def pool(d, o):
    n, _, flags, start = struct.unpack_from('<4I', d, o + 8); out = []
    for i in range(n):
        p = o + start + struct.unpack_from('<I', d, o + 28 + 4 * i)[0]
        if flags & 256:
            p += 2 if d[p] & 128 else 1
            k = d[p]; p += 1
            if k & 128: k = (k & 127) << 8 | d[p]; p += 1
            out.append(bytes(d[p:p + k]).decode('utf8', 'replace'))
        else:
            k = struct.unpack_from('<H', d, p)[0]; p += 2
            if k & 0x8000: k = (k & 0x7fff) << 16 | struct.unpack_from('<H', d, p)[0]; p += 2
            out.append(bytes(d[p:p + 2 * k]).decode('utf-16le', 'replace'))
    return out

def table(d, P):
    d = bytearray(d); o = struct.unpack_from('<H', d, 2)[0]
    while o < len(d):
        t, h, sz = struct.unpack_from('<HHI', d, o)
        if t == 0x200:
            ts, _, ks = struct.unpack_from('<3I', d, o + 268)
            types, keys = pool(d, o + ts), pool(d, o + ks); q, end = o + h, o + sz
            while q < end:
                t2, h2, s2 = struct.unpack_from('<HHI', d, q)
                if t2 == 0x201:
                    tid, fl, _, cnt, es = struct.unpack_from('<BBHII', d, q + 8); kind = types[tid - 1]
                    if kind in ('color', 'style', 'drawable', 'array'):
                        for i in range(cnt):
                            if fl & 1: e = struct.unpack_from('<HH', d, q + h2 + 4 * i)[1] * 4
                            else:
                                e = struct.unpack_from('<I', d, q + h2 + 4 * i)[0]
                                if e == 0xffffffff: continue
                            p = q + es + e; es_, f, k = struct.unpack_from('<HHI', d, p)
                            if f & 1:
                                if kind == 'array': continue     # colour lists carry meaning
                                for j in range(struct.unpack_from('<I', d, p + 12)[0]):
                                    m = p + es_ + 12 * j
                                    P.value(d, m + 4, kind + ':' + keys[k], struct.unpack_from('<I', d, m)[0])
                            elif kind == 'drawable' and d[p + es_ + 3] == 3 and keys[k] in SWAP and not P.accent:
                                d[p + es_ + 3] = 1; struct.pack_into('<I', d, p + es_ + 4, SWAP[keys[k]]); P.n += 1
                            else: P.value(d, p + es_, keys[k])
                q += s2
        o += sz
    return bytes(d)

def xml(d, name, P):
    d = bytearray(d); o = 8; ids = []
    while o < len(d):
        t, h, sz = struct.unpack_from('<HHI', d, o)
        if t == 0x180: ids = struct.unpack_from('<%dI' % ((sz - 8) // 4), d, o + 8)
        if t == 0x102:
            st, asz, n = struct.unpack_from('<HHH', d, o + 24)
            for i in range(n):
                a = o + 16 + st + asz * i; k = struct.unpack_from('<I', d, a + 4)[0]
                P.value(d, a + 12, name, ids[k] if k < len(ids) else 0)
        o += sz
    return bytes(d)

def add(d, rules):
    """Add colour attributes to a binary layout (rules as in ADD)."""
    o = 8; pl = None; ids = []; body = []; first = True
    while o < len(d):
        t, h, sz = struct.unpack_from('<HHI', d, o); c = d[o:o + sz]; o += sz
        if t == 1: pl = pool(c, 0)
        elif t == 0x180: ids = list(struct.unpack_from('<%dI' % ((sz - 8) // 4), c, 8))
        else: body.append((t, h, bytearray(c)))
    new = [a for a in ATTR if a not in ids and any(a in r for r in rules.values())]; at = len(ids); k = len(new)
    pl[at:at] = [ATTR[a] for a in new]; ids += new
    ns = pl.index('http://schemas.android.com/apk/res/android')
    def fix(c, p):
        v = struct.unpack_from('<I', c, p)[0]
        if v != 0xffffffff and v >= at: struct.pack_into('<I', c, p, v + k)
    out = b''
    for t, h, c in body:
        fix(c, 12)                                        # comment
        if t in (0x100, 0x101, 0x103): fix(c, 16); fix(c, 20)
        elif t == 0x104:
            fix(c, 16)
            if c[23] == 3: fix(c, 24)
        elif t == 0x102:
            fix(c, 16); fix(c, 20); st, asz, n = struct.unpack_from('<HHH', c, 24); assert st == 20 and asz == 20
            al = []
            for i in range(n):
                p = 36 + 20 * i
                for q in (p, p + 4, p + 8): fix(c, q)
                if c[p + 15] == 3: fix(c, p + 16)
                al.append(bytes(c[p:p + 20]))
            want = dict(rules.get(pl[struct.unpack_from('<I', c, 20)[0]], {}))
            if first: want.update(rules.get('^', {})); first = False
            idx = struct.unpack_from('<HHH', c, 30); marks = [al[i - 1] if i else None for i in idx]
            for a, v in want.items():
                al = [x for x in al if struct.unpack_from('<I', x, 4)[0] != ids.index(a)]
                al.append(struct.pack('<IIIHBBI', ns, ids.index(a), 0xffffffff, 8, 0, 0x10 if v < 0 else 1, v & 0xffffffff))
            # Android reads attributes in the order of their ids
            key = lambda x: ids[struct.unpack_from('<I', x, 4)[0]] if struct.unpack_from('<I', x, 4)[0] < len(ids) else 1 << 32
            al.sort(key=key)
            struct.pack_into('<HHHH', c, 28, len(al), *[al.index(m) + 1 if m else 0 for m in marks])
            c = c[:36] + b''.join(al); struct.pack_into('<I', c, 4, len(c))
        out += bytes(c)
    data = b''; off = []
    for s in pl:
        off.append(len(data)); u = s.encode('utf-16le'); assert len(u) < 0xffff
        data += struct.pack('<H', len(u) // 2) + u + b'\0\0'
    data += b'\0' * (-len(data) % 4); hd = 28 + 4 * len(pl)
    sp = struct.pack('<HHI5I', 1, 28, hd + len(data), len(pl), 0, 0, hd, 0) + struct.pack('<%dI' % len(off), *off) + data
    rm = struct.pack('<HHI', 0x180, 8, 8 + 4 * len(ids)) + struct.pack('<%dI' % len(ids), *ids)
    return struct.pack('<HHI', 3, 8, 8 + len(sp) + len(rm) + len(out)) + sp + rm + out

def darken(b):
    """Recolour a light PNG, keeping its transparency and nine-patch data."""
    i = 8; z = b''; pl = tr = b''; extra = []
    while i < len(b):
        n, t = struct.unpack('>I4s', b[i:i+8]); c = b[i+8:i+8+n]; i += 12 + n
        if t == b'IHDR': w, h, bd, ct = struct.unpack('>IIBB', c[:10])
        elif t == b'PLTE': pl = c
        elif t == b'tRNS': tr = c
        elif t == b'IDAT': z += c
        elif t[:2] == b'np': extra.append((t, c))
    ch = {0: 1, 2: 3, 3: 1, 4: 2, 6: 4}[ct]; s = (w * ch * bd + 7) // 8; bpp = max(1, ch * bd // 8)
    raw = zlib.decompress(z); prev = bytearray(s); out = bytearray()
    assert len(raw) == h * (s + 1)
    for y in range(h):
        f = raw[y * (s + 1)]; l = bytearray(raw[y * (s + 1) + 1:(y + 1) * (s + 1)])
        for x in range(s if f else 0):
            a = l[x - bpp] if x >= bpp else 0; u = prev[x]; q = prev[x - bpp] if x >= bpp else 0
            if f == 4:
                e = a + u - q; A, B, C = abs(e - a), abs(e - u), abs(e - q); v = a if A <= B and A <= C else u if B <= C else q
            else: v = (0, a, u, (a + u) // 2)[f]
            l[x] = l[x] + v & 255
        prev = l; out.append(0)
        for x in range(w):
            if bd < 8:
                v = l[x * bd // 8] >> (8 - bd - x * bd % 8) & (1 << bd) - 1
                if ct == 0: v = v * 255 // ((1 << bd) - 1)
                v = (v,)
            else: v = l[x * ch:x * ch + ch]
            if ct == 3: g = max(pl[v[0] * 3:v[0] * 3 + 3]); a = tr[v[0]] if v[0] < len(tr) else 255
            else: g = max(v[:3]) if ct & 2 else v[0]; a = v[-1] if ct & 4 else 255
            out += bytes([k * g // 255 for k in DARK] + [a])
    def chunk(t, c): return struct.pack('>I', len(c)) + t + c + struct.pack('>I', zlib.crc32(t + c))
    return (b[:8] + chunk(b'IHDR', struct.pack('>IIBBBBB', w, h, 8, 6, 0, 0, 0)) + b''.join(chunk(*e) for e in extra)
            + chunk(b'IDAT', zlib.compress(bytes(out), 9)) + chunk(b'IEND', b''))

def main():
    src, dst = sys.argv[1:3]; o = sys.argv[3:]
    P = Patch(o[o.index('--keep') + 1] if '--keep' in o else None, '--list' in o, '--accent-only' in o, o[o.index('--set') + 1] if '--set' in o else '')
    zi = zipfile.ZipFile(src); tmp = dst + '.tmp'
    with zipfile.ZipFile(tmp, 'w') as zo:
        for i in zi.infolist():
            b = zi.read(i); n = i.filename
            if n == 'resources.arsc': b2 = table(b, P)
            elif n.startswith('res/') and n.endswith('.xml') and b[:4] == b'\3\0\x08\0': 
                k = n.split('/', 1)[1][:-4]; b2 = xml(b, k, P)
                if k in ADD: b2 = add(b2, ADD[k]); P.n += 1
            elif n.endswith('.png') and n.split('/')[-1].split('.')[0] in DARKEN and not P.accent: b2 = darken(b); P.n += 1
            else: b2 = b
            assert len(b2) == len(b) or n.endswith('.png') or n[4:-4] in ADD
            z = zipfile.ZipInfo(n, i.date_time); z.compress_type = i.compress_type; z.external_attr = i.external_attr
            zo.writestr(z, b2)
    bt = os.path.join(os.environ.get('SDK', os.path.expanduser('~/AppData/Local/Android/Sdk')), 'build-tools/34.0.0', 'zipalign' + ('.exe' if os.name == 'nt' else ''))
    subprocess.run([bt, '-p', '-f', '4', tmp, dst], check=True); os.remove(tmp)
    a, b = zipfile.ZipFile(src), zipfile.ZipFile(dst)
    assert a.namelist() == b.namelist() and all(a.read(n) == b.read(n) for n in a.namelist() if not (n == 'resources.arsc' or n.startswith('res/') and n.endswith(('.xml', '.png'))))
    print('%5d colours  %s' % (P.n, os.path.basename(src)))
main()
