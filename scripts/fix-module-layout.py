# Retarget a vendor .ko's module_layout CRC to our kernel (only when every
# other imported symbol CRC already matches, so only struct module's CRC differs).
import sys,struct
src,symvers,dst=sys.argv[1:4]
d=bytearray(open(src,'rb').read())
ours={}
for l in open(symvers):
    p=l.split('\t'); ours[p[1]]=int(p[0],16)
e_shoff,=struct.unpack_from('<I',d,0x20); es,en,ex=struct.unpack_from('<HHH',d,0x2e)
sh=[struct.unpack_from('<IIIIIIIIII',d,e_shoff+i*es) for i in range(en)]
def nm(off): o=sh[ex][4]+off; return bytes(d[o:d.index(b'\0',o)]).decode()
v=[s for s in sh if nm(s[0])=='__versions'][0]
for i in range(v[5]//64):
    o=v[4]+i*64; crc,=struct.unpack_from('<I',d,o); n=bytes(d[o+4:o+64]).split(b'\0')[0].decode()
    if n=='module_layout':
        struct.pack_into('<I',d,o,ours[n]); print('module_layout %08x -> %08x'%(crc,ours[n]))
    elif ours.get(n)!=crc:
        sys.exit('refusing: %s CRC differs (%08x vs %s)'%(n,crc,ours.get(n)))
open(dst,'wb').write(d)
