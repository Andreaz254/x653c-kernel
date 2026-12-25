"""Replace pictures in an X653C logo image.
usage: pack.py logo-stock.img out.img  <index>=<720x1600 BGRA .raw> ...
Everything else, including the trailing cert block, is kept as it was."""
import struct, sys, zlib
src, out, *reps = sys.argv[1:]
d = open(src, 'rb').read()
magic, size = struct.unpack_from('<II', d, 0)
assert magic == 0x58881688 and d[8:12] == b'logo'
body = d[512:512 + size]
n, total = struct.unpack_from('<II', body, 0)
assert total == size
off = list(struct.unpack_from('<%dI' % n, body, 8)) + [total]
pics = [body[off[i]:off[i + 1]] for i in range(n)]
for r in reps:
    i, path = r.split('=', 1); i = int(i)
    raw = open(path, 'rb').read()
    want = len(zlib.decompress(pics[i]))
    if len(raw) != want:
        sys.exit('picture %d: %d bytes, needs %d' % (i, len(raw), want))
    pics[i] = zlib.compress(raw, 9)
pos, offs = 8 + 4 * n, []
for p in pics:
    offs.append(pos); pos += len(p)
new = struct.pack('<II', n, pos) + struct.pack('<%dI' % n, *offs) + b''.join(pics)
def pad(x): return x + bytes(-len(x) % 16)
cert = d[512 + (size + 15) // 16 * 16:].rstrip(b'\0')
assert cert[:4] == d[:4], 'cert block not where expected'
img = pad(d[:4] + struct.pack('<I', len(new)) + d[8:512] + new) + cert
if len(img) > len(d):
    sys.exit('too big for the logo partition: %d of %d' % (len(img), len(d)))
img += bytes(len(d) - len(img))
b = img[512:512 + len(new)]
o = list(struct.unpack_from('<%dI' % n, b, 8)) + [len(new)]
assert all(b[o[i]:o[i + 1]] == pics[i] for i in range(n))
open(out, 'wb').write(img)
print('ok: %d pictures, %d of %d bytes used' % (n, len(img.rstrip(b"\0")), len(d)))
