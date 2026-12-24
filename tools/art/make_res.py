#!/usr/bin/env python3
"""Genera los íconos de Bullburn para Android (vectores y PNG del lanzador).

Uso: python3 -I tools/art/make_res.py   (necesita cairosvg para los PNG)
El logo sale de fire.py, el mismo dibujo aprobado en el concepto visual.
"""
import os, re, sys
HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import fire  # noqa: E402

RES = os.path.join(HERE, "..", "..", "app", "src", "main", "res")
DRAW = os.path.join(RES, "drawable")
os.makedirs(DRAW, exist_ok=True)
NS = 'xmlns:android="http://schemas.android.com/apk/res/android"'

def circle(cx, cy, r):
    return f"M{cx - r},{cy}a{r},{r} 0 1,0 {2 * r},0a{r},{r} 0 1,0 {-2 * r},0Z"

_TOK = re.compile(r"[MmLlHhVvCcSsQqTtAaZz]|[-+]?(?:\d+\.?\d*|\.\d+)(?:[eE][-+]?\d+)?")

def norm(d):
    """Separa cada número con espacios ("1.7-1.8" o ".1.1"): el lector de Android 5 se confunde."""
    out = []
    for t in _TOK.findall(d):
        if t[0].isalpha():
            out.append(t)
        else:
            v = float(t)
            out.append(("%g" % v) if abs(v) >= 1e-4 or v == 0 else "0")
    return " ".join(out)

def vector(name, w, body, vw=24, vh=24, h=None):
    body = re.sub(r'pathData="([^"]*)"', lambda m: 'pathData="' + norm(m.group(1)) + '"', body)
    h = h or w
    xml = (f'<?xml version="1.0" encoding="utf-8"?>\n<vector {NS}\n    android:width="{w}dp" android:height="{h}dp"\n'
           f'    android:viewportWidth="{vw}" android:viewportHeight="{vh}">\n{body}</vector>\n')
    with open(os.path.join(DRAW, name + ".xml"), "w") as f:
        f.write(xml)

def stroke_icon(name, d, size=24, width=1.8):
    body = (f'  <path android:pathData="{d}" android:strokeColor="#FF000000" android:strokeWidth="{width}"\n'
            f'      android:strokeLineCap="round" android:strokeLineJoin="round" android:fillColor="#00000000"/>\n')
    vector(name, size, body)

# Íconos de línea (los mismos del concepto). Se tiñen desde el código.
stroke_icon("ic_gear", "M12 12m-3 0a3 3 0 1 0 6 0a3 3 0 1 0 -6 0M19.4 15a1.7 1.7 0 0 0 .3 1.8l.1.1a2 2 0 1 1-2.8 2.8l-.1-.1a1.7 1.7 0 0 0-1.8-.3 1.7 1.7 0 0 0-1 1.5V21a2 2 0 1 1-4 0v-.1a1.7 1.7 0 0 0-1.1-1.5 1.7 1.7 0 0 0-1.8.3l-.1.1a2 2 0 1 1-2.8-2.8l.1-.1a1.7 1.7 0 0 0 .3-1.8 1.7 1.7 0 0 0-1.5-1H3a2 2 0 1 1 0-4h.1a1.7 1.7 0 0 0 1.5-1.1 1.7 1.7 0 0 0-.3-1.8l-.1-.1a2 2 0 1 1 2.8-2.8l.1.1a1.7 1.7 0 0 0 1.8.3H9a1.7 1.7 0 0 0 1-1.5V3a2 2 0 1 1 4 0v.1a1.7 1.7 0 0 0 1 1.5 1.7 1.7 0 0 0 1.8-.3l.1-.1a2 2 0 1 1 2.8 2.8l-.1.1a1.7 1.7 0 0 0-.3 1.8V9a1.7 1.7 0 0 0 1.5 1H21a2 2 0 1 1 0 4h-.1a1.7 1.7 0 0 0-1.5 1z")
stroke_icon("ic_windows", "M5 4h14a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2zM8 20h8M12 16v4")
stroke_icon("ic_linux", "M5 4h14a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2zM7 10l3 2.5L7 15M12 15h5")
stroke_icon("ic_mac", "M7 4h10a2 2 0 0 1 2 2v7a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2zM2 19h20l-2-4H4z")
stroke_icon("ic_chevron", "M9 6l6 6-6 6", width=2)
stroke_icon("ic_back", "M15 6l-6 6 6 6", width=2)
stroke_icon("ic_disc", circle(12, 12, 9) + circle(12, 12, 2.5))
stroke_icon("ic_info", "M12 8v5M12 16.5v.5" + circle(12, 12, 9))
stroke_icon("ic_check", "M5 12l4 4 10-10", width=2.2)
stroke_icon("ic_usb", "M9 9h6a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H9a2 2 0 0 1-2-2v-9a2 2 0 0 1 2-2zM9 9V3h6v6M11 5.5h0M13 5.5h0")
stroke_icon("ic_warning", "M12 3l10 18H2zM12 10v5M12 18v.5")
stroke_icon("ic_close", "M6 6l12 12M18 6L6 18", width=2.2)
stroke_icon("ic_shield", "M12 3l8 3v6c0 4.5-3.4 8.3-8 9-4.6-.7-8-4.5-8-9V6z")

# Ícono de la barra de estado: la llama en blanco.
vector("ic_stat_flame", 24, f'  <path android:pathData="{fire.OUTER}" android:fillColor="#FFFFFFFF"/>\n', vw=64, vh=64)

# Logo de Bullburn a color (llama, disco tipo CD y el toro en relieve).
def bull_group(color, width, dx=0.0, dy=0.0, alpha=1.0):
    paths = "".join(
        f'    <path android:pathData="{d}" android:strokeColor="{color}" android:strokeWidth="{width}"'
        f' android:strokeLineCap="round" android:strokeLineJoin="round" android:fillColor="#00000000"'
        f' android:strokeAlpha="{alpha}"/>\n' for d in fire.BULL)
    return f'  <group android:translateX="{dx}" android:translateY="{dy}">\n{paths}  </group>\n'

disc, ring = "#FFECE7E2", "#FFCDC3BA"
logo = (f'  <path android:pathData="{fire.OUTER}" android:fillColor="#FFEA580C"/>\n'
        f'  <path android:pathData="{fire.INNER}" android:fillColor="#FFFBBF24"/>\n'
        f'  <path android:pathData="{circle(32, 43, 14.5)}" android:fillColor="{disc}"/>\n'
        f'  <path android:pathData="{circle(32, 43, 12)}" android:strokeColor="{ring}" android:strokeWidth="0.6" android:fillColor="#00000000"/>\n'
        f'  <path android:pathData="{circle(32, 43, 6)}" android:strokeColor="{ring}" android:strokeWidth="0.6" android:fillColor="#00000000"/>\n'
        f'  <group>\n  <clip-path android:pathData="{circle(32, 43, 13.6)}"/>\n'
        + bull_group("#FFB98F6E", 5, alpha=0.3)
        + bull_group("#FFFFFFFF", 3.2, 0.4, 0.4)
        + bull_group("#FF5E3B26", 3.2, -0.4, -0.4)
        + bull_group("#FF9A6B4C", 2.3)
        + '  </group>\n'
        f'  <path android:pathData="{circle(32, 43, 2.2)}" android:fillColor="#FFFBBF24" android:strokeColor="{ring}" android:strokeWidth="0.6"/>\n')
vector("logo_bullburn", 64, logo, vw=64, vh=64)

# PNG del lanzador: cuadro Carbón redondeado con el logo, como en el concepto.
try:
    import cairosvg
except ImportError:
    print("cairosvg no está instalado: solo se generaron los vectores")
    sys.exit(0)
for dpi, px in (("mdpi", 48), ("hdpi", 72), ("xhdpi", 96), ("xxhdpi", 144), ("xxxhdpi", 192)):
    d = os.path.join(RES, f"mipmap-{dpi}")
    os.makedirs(d, exist_ok=True)
    inner = fire.logo(64)
    inner = inner.replace('<svg width="64" height="64"', '<svg x="14" y="14" width="68" height="68"', 1)
    svg = (f'<svg xmlns="http://www.w3.org/2000/svg" width="{px}" height="{px}" viewBox="0 0 96 96">'
           f'<rect x="2" y="2" width="92" height="92" rx="22" fill="#1C1714"/>{inner}</svg>')
    cairosvg.svg2png(bytestring=svg.encode(), write_to=os.path.join(d, "ic_launcher.png"))
print("listo")
