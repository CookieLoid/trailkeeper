"""A tiny reader for shapefiles, so the build needs no extra packages."""
import struct
def dbf(p):
    b=open(p,'rb').read(); n,h,r=struct.unpack('<IHH',b[4:12]); F=[];o=32
    while b[o]!=13: F.append((b[o:o+11].split(b'\0')[0].decode(),b[o+16])); o+=32
    out=[]
    for i in range(n):
        q=h+i*r+1; d={}
        for k,l in F: d[k.lower()]=b[q:q+l].decode('utf8','replace').strip().strip('\0'); q+=l
        out.append(d)
    return out
def shp(p):
    b=open(p,'rb').read(); o=100; out=[]
    while o<len(b):
        n=struct.unpack('>i',b[o+4:o+8])[0]*2; c=b[o+8:o+8+n]; o+=8+n; t=struct.unpack('<i',c[:4])[0]
        if t==1: out.append([[struct.unpack('<2d',c[4:20])]])
        elif t in(3,5):
            a,m=struct.unpack('<2i',c[36:44]); parts=list(struct.unpack(f'<{a}i',c[44:44+4*a]))+[m]; pts=struct.unpack(f'<{2*m}d',c[44+4*a:44+4*a+16*m]); pts=list(zip(pts[::2],pts[1::2]))
            out.append([pts[parts[i]:parts[i+1]] for i in range(a)])
        else: out.append([])
    return out
