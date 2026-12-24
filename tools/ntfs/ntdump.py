import struct,sys
img=sys.argv[1]; f=open(img,"rb")
def rd(off,n): f.seek(off); return f.read(n)
bs=rd(0,512)
bps=struct.unpack_from('<H',bs,11)[0]; spc=bs[13]; cs=bps*spc
mft=struct.unpack_from('<q',bs,48)[0]; mirr=struct.unpack_from('<q',bs,56)[0]
cpm=struct.unpack_from('<b',bs,64)[0]; rs=1024
print('bps',bps,'cs',cs,'mft',mft,'mirr',mirr,'sectors',struct.unpack_from('<q',bs,40)[0])
def rec(i):
    b=bytearray(rd(mft*cs+i*rs,rs))
    usa,cnt=struct.unpack_from('<HH',b,4)
    for k in range(1,cnt): b[k*512-2:k*512]=b[usa+2*k:usa+2*k+2]
    return b
def attrs(b):
    off=struct.unpack_from('<H',b,20)[0]; out=[]
    while True:
        t,l=struct.unpack_from('<II',b,off)
        if t==0xffffffff: break
        nonres=b[off+8]; nl=b[off+9]; no=struct.unpack_from('<H',b,off+10)[0]; fl=struct.unpack_from('<H',b,off+12)[0]; inst=struct.unpack_from('<H',b,off+14)[0]
        name=b[off+no:off+no+2*nl].decode('utf-16le')
        a=dict(type=t,len=l,nonres=nonres,name=name,flags=fl,inst=inst,off=off)
        if nonres:
            sv,ev,ro,cu=struct.unpack_from('<qqHH',b,off+16); al,ds,ins=struct.unpack_from('<qqq',b,off+40)
            a.update(svcn=sv,evcn=ev,runoff=ro,cu=cu,alloc=al,size=ds,init=ins,runs=bytes(b[off+ro:off+l]))
        else:
            vl,vo=struct.unpack_from('<IH',b,off+16); a.update(value=bytes(b[off+vo:off+vo+vl]),vo=vo,rflags=b[off+22])
        out.append(a); off+=l
    return out
def runs(rb):
    i=0;lcn=0;res=[]
    while rb[i]:
        h=rb[i];ln=h&15;lo=h>>4;i+=1
        L=int.from_bytes(rb[i:i+ln],'little');i+=ln
        if lo: d=int.from_bytes(rb[i:i+lo],'little',signed=True);i+=lo;lcn+=d;res.append((lcn,L))
        else: res.append((None,L))
    return res
if __name__=='__main__':
    for i in range(int(sys.argv[2]) if len(sys.argv)>2 else 27):
        b=rec(i)
        print('REC',i,b[:4],'seq',struct.unpack_from('<H',b,16)[0],'links',struct.unpack_from('<H',b,18)[0],'flags',struct.unpack_from('<H',b,22)[0],'used',struct.unpack_from('<I',b,24)[0],'nextinst',struct.unpack_from('<H',b,40)[0], 'recno', struct.unpack_from('<I',b,44)[0] if struct.unpack_from('<H',b,4)[0]>=48 else '-')
        if b[:4]!=b'FILE': continue
        for a in attrs(b):
            if a['nonres']: print('  %x %r nr fl=%x inst=%d alloc=%d size=%d init=%d cu=%d runs=%s'%(a['type'],a['name'],a['flags'],a['inst'],a['alloc'],a['size'],a['init'],a['cu'],runs(a['runs'])))
            else: print('  %x %r r fl=%x inst=%d rflags=%d len=%d val=%s'%(a['type'],a['name'],a['flags'],a['inst'],a['rflags'],len(a['value']),a['value'][:64].hex()))
