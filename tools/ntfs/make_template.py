#!/usr/bin/env python3
# Rehace core/.../windows/NtfsTemplateData.kt a partir de un volumen vacío de mkntfs (ntfs-3g).
#   truncate -s 8G clean.img && mkntfs -F -Q -q -c 4096 -L TESTVOL -p 2048 clean.img
#   python3 tools/ntfs/make_template.py clean.img core/src/main/kotlin/com/presionlab/grabador/windows/NtfsTemplateData.kt
import sys, struct, gzip, base64, os
img, outp = sys.argv[1], sys.argv[2]
sys.argv = ['x', img]
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import ntdump as d
cs = 4096
def data(rec, typ, name=''):
    for a in d.attrs(d.rec(rec)):
        if a['type'] == typ and a['name'] == name:
            if not a['nonres']: return a['value']
            out = b''
            for lcn, L in d.runs(a['runs']): out += d.rd(lcn * cs, L * cs)
            return out[:a['size']]
# Descriptor de seguridad que ntfs-3g pone a cada archivo y carpeta nuevos (sin mapeo de usuarios).
filesd = bytes.fromhex('0100048014000000240000000000000034000000010200000000000520000000200200000102000000000005200000002002000002001c000100000000031400ff011f00010100000000000100000000')
ent = [('records', b''.join(bytes(d.rec(i)) for i in range(27))), ('attrdef', data(4, 0x80)), ('rootsd', data(5, 0x50)),
       ('boot', data(7, 0x80)), ('sds', data(9, 0x80, '$SDS')), ('upcase', data(10, 0x80)), ('filesd', filesd)]
out = b'BBNTFS1\0'
for n, v in ent:
    nb = n.encode(); out += struct.pack('<H', len(nb)) + nb + struct.pack('<I', len(v)) + v
b64 = base64.b64encode(gzip.compress(out, 9, mtime=0)).decode()
chunks = [b64[i:i + 60000] for i in range(0, len(b64), 60000)]
head = open(outp).read().split('    val parts')[0] if os.path.exists(outp) else ''
open(outp, 'w').write(head + '    val parts: Array<String> = arrayOf(\n' + ',\n'.join('        "%s"' % c for c in chunks) + '\n    )\n}\n')
