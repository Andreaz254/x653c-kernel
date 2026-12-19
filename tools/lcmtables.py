import struct, subprocess, bisect, re
D = '/sec/root/unpack/'
d = open(D + 'stockImage', 'rb').read(); BASE = 0xc0008000
syms = sorted((int(l.split()[0], 16), l.split()[2]) for l in open(D + 'kallsyms.txt'))
addrs = [a for a, _ in syms]
nxt = lambda v: syms[bisect.bisect_right(addrs, v)][0]
OBJ = '/sec/root/gcc/bin/arm-linux-androideabi-objdump'
u32 = lambda v: struct.unpack_from('<I', d, v - BASE)[0]
def dis(a, e):
    return subprocess.run([OBJ, '-D', '-b', 'binary', '-marm', '--adjust-vma=%#x' % BASE, '--start-address=%#x' % a,
                           '--stop-address=%#x' % e, D + 'stockImage'], capture_output=True, text=True).stdout
def decode(t, limit, tag):
    print('static struct LCM_setting_table %s[] = {' % tag)
    for k in range(limit):
        o = t + 128 * k
        cmd = u32(o); cnt = d[o - BASE + 4]; p = d[o - BASE + 5: o - BASE + 5 + cnt]
        if cmd == 0xFFFD: print('\t{REGFLAG_END_OF_TABLE, 0x00, {} },'); break
        if cmd == 0xFFFC: print('\t{REGFLAG_DELAY, %d, {} },' % cnt); continue
        print('\t{0x%02X, %d, {%s} },' % (cmd, cnt, ', '.join('0x%02X' % b for b in p)))
    print('};  /* @%#x, %d entries pushed */' % (t, limit))
for name, s in [('tm_tm', 0xc13bad04), ('txd_mt', 0xc13bee80)]:
    w = struct.unpack_from('<12I', d, s - BASE)
    print('\n/* ======== nt36525b_hdp_dsi_vdo_%s_x653c ======== */' % name)
    for fi, fn in [(3, 'init'), (4, 'suspend'), (5, 'resume')]:
        a = w[fi]; out = dis(a, nxt(a)); lines = out.splitlines()
        print('/* lcm_%s @%#x */' % (fn, a))
        r1 = None; tab = None
        for ln in lines:
            m = re.search(r'ldr\s+r0, \[pc, #\d+\]\s+; (0x[0-9a-f]+)', ln)
            if m: tab = u32(int(m.group(1), 16))
            m = re.search(r'mov\s+r1, #(\d+)', ln)
            if m: r1 = int(m.group(1))
            m = re.search(r'\bbl\s+(0x[0-9a-f]+)', ln)
            if m and tab and 0xc1000000 <= tab < 0xc1800000 and r1:
                decode(tab, r1, 'lcm_%s_%s_setting' % (name, fn)); tab = None; r1 = None
