import struct, re, sys, bisect
d = open('/sec/root/unpack/stockImage', 'rb').read()
BASE = 0xc0008000          # ARM32: PAGE_OFFSET + TEXT_OFFSET
syms = []
for l in open('/sec/root/unpack/kallsyms.txt'):
    a, t, n = l.split()[:3]
    syms.append((int(a, 16), n))
syms.sort(); addrs = [a for a, _ in syms]
def sym(v):
    i = bisect.bisect_right(addrs, v) - 1
    return '%s+%#x' % (syms[i][1], v - syms[i][0]) if i >= 0 and v - syms[i][0] < 0x2000 else '?'
va = lambda o: BASE + o
print('== LCM driver structs (pointer to name string)')
drivers = []
for name in [b'nt36525b_hdp_dsi_vdo_tm_tm_x653c', b'nt36525b_hdp_dsi_vdo_txd_mt_x653c', b'nt35521_hd_dsi_vdo_truly_rt5081_drv']:
    for m in re.finditer(re.escape(name) + b'\x00', d):
        o = m.start()
        if d[o-1] != 0: continue
        for r in re.finditer(re.escape(struct.pack('<I', va(o))), d):
            words = struct.unpack_from('<12I', d, r.start())
            print(name.decode(), 'string@%#x struct@%#x' % (va(o), va(r.start())))
            print('   ', ' '.join(sym(w) for w in words[1:12]))
            drivers.append((r.start(), name.decode()))
print('== LCM_setting_table arrays (72-byte entries ending with 0xFFFD)')
ENT = 72; start = 0xc0e00000 - BASE; i = start; tables = []
while i < len(d) - ENT:
    j = i; n = 0; end = False
    while j + ENT <= len(d):
        cmd, cnt = struct.unpack_from('<IB', d, j)
        if not ((cmd < 0x100 or cmd in (0xFFFC, 0xFFFD)) and cnt <= 64 and not any(d[j+5+cnt:j+ENT])): break
        n += 1; j += ENT
        if cmd == 0xFFFD: end = True; break
    if end and n >= 4:
        tables.append((i, n)); i = j
    else:
        i += 4
for o, n in tables:
    near = min(drivers, key=lambda x: abs(x[0]-o))[1] if drivers else ''
    first = []
    for k in range(min(n, 4)):
        cmd, cnt = struct.unpack_from('<IB', d, o + k*ENT)
        first.append('%02X[%s]' % (cmd, d[o+k*ENT+5:o+k*ENT+5+cnt].hex()))
    print('table@%#x entries=%-3d nearest_driver=%s  %s' % (va(o), n, near, ' '.join(first)))
