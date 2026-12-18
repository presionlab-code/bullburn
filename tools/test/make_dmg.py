#!/usr/bin/env python3
"""Crea un DMG (UDIF) de prueba a partir de una imagen cruda, con pedazos
zlib, bzip2, LZFSE, crudos y de ceros, para probar el lector del Grabador.
Uso: make_dmg.py entrada.img salida.dmg [modo]   modo: mixed|zlib|bzip2|lzfse"""
import base64, bz2, os, struct, subprocess, sys, tempfile, zlib

SECT = 512
CHUNK = 2048  # sectores por pedazo (1 MiB)

def lzfse(data):
    with tempfile.TemporaryDirectory() as d:
        a, b = os.path.join(d, 'a'), os.path.join(d, 'b')
        open(a, 'wb').write(data)
        subprocess.check_call(['lzfse', '-encode', '-i', a, '-o', b])
        return open(b, 'rb').read()

def build(img, out, mode):
    data = open(img, 'rb').read()
    if len(data) % SECT:
        data += b'\0' * (SECT - len(data) % SECT)
    nsect = len(data) // SECT
    # dos "particiones" para probar firstSectorNumber
    parts = [(0, min(64, nsect)), (min(64, nsect), nsect - min(64, nsect))]
    body = bytearray()
    blkx = []
    k = 0
    for pi, (first, count) in enumerate(parts):
        runs = []
        s = 0
        while s < count:
            n = min(CHUNK, count - s)
            chunk = data[(first + s) * SECT:(first + s + n) * SECT]
            if chunk.count(0) == len(chunk):
                runs.append((0x2 if k % 2 else 0x0, s, n, 0, 0))
            else:
                m = mode if mode != 'mixed' else ['zlib', 'bzip2', 'lzfse', 'raw'][k % 4]
                if m == 'zlib': t, c = 0x80000005, zlib.compress(chunk, 6)
                elif m == 'bzip2': t, c = 0x80000006, bz2.compress(chunk)
                elif m == 'lzfse': t, c = 0x80000007, lzfse(chunk)
                else: t, c = 0x1, chunk
                runs.append((t, s, n, len(body), len(c)))
                body += c
            s += n
            k += 1
        runs.append((0xffffffff, count, 0, len(body), 0))
        mish = struct.pack('>4sIQQQII', b'mish', 1, first, count, 0, CHUNK + 8, pi)
        mish += b'\0' * 24
        mish += struct.pack('>II', 2, 32) + b'\0' * 128
        mish += struct.pack('>I', len(runs))
        for (t, sn, sc, off, ln) in runs:
            mish += struct.pack('>IIQQQQ', t, 0, sn, sc, off, ln)
        blkx.append(('Prueba (Apple_HFS : %d)' % pi, mish))
    items = ''.join(
        '<dict><key>Attributes</key><string>0x0050</string><key>CFName</key><string>%s</string>'
        '<key>Data</key><data>\n%s\n</data><key>ID</key><string>%d</string><key>Name</key><string>%s</string></dict>'
        % (n, base64.encodebytes(m).decode(), i - 1, n) for i, (n, m) in enumerate(blkx))
    xml = ('<?xml version="1.0" encoding="UTF-8"?>\n<plist version="1.0"><dict><key>resource-fork</key><dict>'
           '<key>blkx</key><array>%s</array></dict></dict></plist>\n' % items).encode()
    xml_off = len(body)
    koly = struct.pack('>4sIIIQQQQQII16sII', b'koly', 4, 512, 1, 0, 0, len(body), 0, 0, 1, 1, b'\0' * 16, 2, 32)
    koly += b'\0' * 128
    koly += struct.pack('>QQ', xml_off, len(xml))
    koly += b'\0' * 120
    koly += struct.pack('>II', 2, 32) + b'\0' * 128
    koly += struct.pack('>IQ', 1, nsect)
    koly += b'\0' * (512 - len(koly))
    assert len(koly) == 512
    open(out, 'wb').write(bytes(body) + xml + koly)

if __name__ == '__main__':
    build(sys.argv[1], sys.argv[2], sys.argv[3] if len(sys.argv) > 3 else 'mixed')
