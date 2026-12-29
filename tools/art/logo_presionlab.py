#!/usr/bin/env python3
"""Logo de PRESIONLAB para la app: Red Hat Display, espaciado 0.4 em, PRESION gris y LAB rojo.

Uso: python3 tools/art/logo_presionlab.py RedHatDisplay-Regular.ttf
Se usa el peso Regular porque en la app sale muy pequeño y el Light se vería borroso.
"""
import sys
from pathlib import Path
from fontTools.pens.boundsPen import BoundsPen
from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen
from fontTools.ttLib import TTFont

RES = Path(__file__).resolve().parents[2] / "app/src/main/res/drawable"
f = TTFont(sys.argv[1]); gs = f.getGlyphSet(); cm = f.getBestCmap(); upm = f["head"].unitsPerEm
x = 0; bajo = alto = 0; letras = []
for ch in "PRESIONLAB":
    b = BoundsPen(gs); gs[cm[ord(ch)]].draw(b)
    letras.append((ch, x, b.bounds)); bajo = min(bajo, b.bounds[1]); alto = max(alto, b.bounds[3])
    x += gs[cm[ord(ch)]].width + 0.4 * upm
izq = letras[0][2][0]; der = letras[-1][1] + letras[-1][2][2]
k = 20 / (alto - bajo); ancho = (der - izq) * k

def trazo(tramo):
    p = SVGPathPen(gs, ntos=lambda v: f"{v:.2f}".rstrip("0").rstrip("."))
    for ch, dx, _ in tramo:
        gs[cm[ord(ch)]].draw(TransformPen(p, (k, 0, 0, -k, (dx - izq) * k, alto * k)))
    return p.getCommands()

for nombre, gris, rojo in (("claro", "#8E8E93", "#D70015"), ("oscuro", "#C7C7C7", "#FF4757")):
    (RES / f"logo_presionlab_{nombre}.xml").write_text(f'''<?xml version="1.0" encoding="utf-8"?>
<!-- Generado por tools/art/logo_presionlab.py -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="{ancho:.2f}dp" android:height="20dp"
    android:viewportWidth="{ancho:.2f}" android:viewportHeight="20">
    <path android:fillColor="{gris}" android:pathData="{trazo(letras[:7])}" />
    <path android:fillColor="{rojo}" android:pathData="{trazo(letras[7:])}" />
</vector>
''')
print(f"{ancho:.2f} x 20")
