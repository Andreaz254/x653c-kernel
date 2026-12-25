import struct,zlib,sys,os
src,out=sys.argv[1:3]; os.makedirs(out,exist_ok=True)
d=open(src,'rb').read(); sz=struct.unpack_from('<I',d,4)[0]; b=d[512:512+sz]
n,t=struct.unpack_from('<II',b); off=list(struct.unpack_from('<%dI'%n,b,8))+[t]
def png(p,w,h,rgb):
    raw=b''.join(b'\0'+rgb[y*w*3:(y+1)*w*3] for y in range(h))
    c=lambda t,x:struct.pack('>I',len(x))+t+x+struct.pack('>I',zlib.crc32(t+x))
    open(p,'wb').write(b'\x89PNG\r\n\x1a\n'+c(b'IHDR',struct.pack('>IIBBBBB',w,h,8,2,0,0,0))+c(b'IDAT',zlib.compress(raw,6))+c(b'IEND',b''))
def rgb(r):
    o=bytearray(len(r)//4*3); o[0::3]=r[2::4]; o[1::3]=r[1::4]; o[2::3]=r[0::4]; return bytes(o)
size={4608000:(720,1600),4492800:(720,1560)}
thumbs=[]
for i in range(n):
    r=zlib.decompress(b[off[i]:off[i+1]])
    if len(r) not in size: continue
    w,h=size[len(r)]; c=rgb(r); png(f'{out}/logo{i:02d}_{w}x{h}.png',w,h,c)
    k=4; tw,th=w//k,h//k
    t=bytearray()
    for y in range(400):
        row=bytearray()
        for x in range(tw):
            j=(min(y,th-1)*k*w+x*k)*3; row+=c[j:j+3] if y<th else b'\0\0\0'
        t+=row
    thumbs.append((i,t))
print([i for i,_ in thumbs])
cols=8; tw=180; g=8; rows=-(-len(thumbs)//cols); W=cols*(tw+g); H=rows*(400+g); s=bytearray(b'\x50\x50\xa0'*(W*H))
for k,(i,t) in enumerate(thumbs):
    X=(k%cols)*(tw+g); Y=(k//cols)*(400+g)
    for y in range(400): s[((Y+y)*W+X)*3:((Y+y)*W+X+tw)*3]=t[y*tw*3:(y+1)*tw*3]
png(f'{out}/sheet.png',W,H,bytes(s))
tail=d[512+sz:]; k=tail.find(b'\x88\x16\x88\x58'); print('next hdr at',k, tail[k:k+48], 'len', len(tail.rstrip(b'\0')))
