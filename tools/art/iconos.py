#!/usr/bin/env python3
"""El ícono de Bullburn en relieve: la llama, el disco y el toro sobre el cuadro blanco (concepto aprobado 2026-12-28).
Escribe app/src/main/res: ic_launcher.png para Android 5 a 7, y fondo, dibujo y un solo color para Android 8 o más nuevo.
Uso: python3 tools/art/iconos.py   (necesita rsvg-convert y magick)
"""
import math, os, re, subprocess

RAIZ = os.path.join(os.path.dirname(os.path.abspath(__file__)), "../.."); RES = os.path.join(RAIZ, "app/src/main/res")
NS = 'xmlns="http://www.w3.org/2000/svg"'
DENS = {"mdpi": 1, "hdpi": 1.5, "xhdpi": 2, "xxhdpi": 3, "xxxhdpi": 4}

def png(svg, lado):
    """Se dibuja al cuádruple y se reduce con cuidado: las líneas inclinadas salen lisas, sin escalones."""
    x = 4 if lado <= 512 else 2
    b = subprocess.run(["rsvg-convert", "-w", str(lado * x), "-h", str(lado * x)], input=svg.encode(), stdout=subprocess.PIPE, check=True).stdout
    return subprocess.run(["magick", "png:-", "-filter", "Lanczos", "-resize", f"{lado}x{lado}", "-strip", "png32:-"], input=b, stdout=subprocess.PIPE, check=True).stdout
def escribe(ruta, que):
    os.makedirs(os.path.dirname(ruta), exist_ok=True)
    with open(ruta, "wb") as f: f.write(que if isinstance(que, bytes) else que.encode())

def forma(a=412, e=5):
    """La esquina continua de Apple: una superelipse de lado 2a con el centro en 512."""
    p = []
    for i in range(720):
        x, y = math.cos(math.radians(i / 2)), math.sin(math.radians(i / 2))
        p.append(f"{512 + a * math.copysign(abs(x) ** (2 / e), x):.1f} {512 + a * math.copysign(abs(y) ** (2 / e), y):.1f}")
    return "M" + "L".join(p) + "Z"
CIRCULO = "M100 512a412 412 0 1 0 824 0a412 412 0 1 0 -824 0Z"

COLORES = ('<linearGradient id="tinta" gradientUnits="userSpaceOnUse" x1="0" y1="8" x2="0" y2="40"><stop offset="0" stop-color="#39404E"/><stop offset=".5" stop-color="#1D212A"/><stop offset="1" stop-color="#07090D"/></linearGradient>'
           '<linearGradient id="azul" gradientUnits="userSpaceOnUse" x1="0" y1="14" x2="0" y2="36"><stop offset="0" stop-color="#66A6FF"/><stop offset=".5" stop-color="#1F6FEE"/><stop offset="1" stop-color="#0B48B8"/></linearGradient>'
           '<linearGradient id="luz" gradientUnits="userSpaceOnUse" x1="0" y1="8" x2="0" y2="31"><stop offset="0" stop-color="#FFFFFF" stop-opacity=".12"/><stop offset="1" stop-color="#FFFFFF" stop-opacity="0"/></linearGradient>')
def grosor(p, g): return re.sub(r'stroke-width="[0-9.]+"', f'stroke-width="{g}"', p)
def tinte(p, c): return re.sub(r"#[0-9A-Fa-f]{6}", c, p)

def ajusta(n, margen, m, g):
    """Cuadra el ícono con los puntos de la pantalla: la orilla del cuadro cae en un punto entero y las líneas miden puntos enteros."""
    lado = round(n * 824 / (824 + 2 * margen)); lado -= (n - lado) % 2; k = lado / 824          # puntos por unidad
    u = max(.25, round(m * k / 48 * 4) / 4); g = max(1, round(g * u * 2) / 2) / u if n > 40 else max(1, round(g * u)) / u
    return (n / k - 824) / 2, u * 48 / k, round(g, 3)

def icono(p, n, margen, d=None):
    """margen: cuánto aire queda alrededor (Mac 100; los demás casi nada). La sombra son capas, sin filtros: se ve igual en cualquier programa."""
    d = d or forma(); m, g = (720, 4.6) if n <= 20 else (690, 4.1) if n <= 32 else (640, 3.8) if n <= 64 else (600, 3.5)
    if n <= 128: margen, m, g = ajusta(n, margen, m, g)
    sombra = "" if n <= 24 else "".join(f'<path d="{d}" transform="translate(0 {8 + k})" fill="none" stroke="#0B1220" stroke-opacity=".022" stroke-width="{k * 4}"/>' for k in range(1, 11)) + f'<path d="{d}" transform="translate(0 10)" fill="#0B1220" fill-opacity=".16"/>'
    borde = f'stroke="#0B1220" stroke-opacity="{.22 if n <= 32 else .10}" stroke-width="{max(3, 1024 / n * .7) if n <= 64 else 3}"'
    q = 100 - margen
    return (f'<svg {NS} width="512" height="512" viewBox="{q} {q} {1024 - 2 * q} {1024 - 2 * q}"><defs><linearGradient id="f" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#FFFFFF"/><stop offset="1" stop-color="#E9EDF3"/></linearGradient>{COLORES}</defs>'
            f'{sombra}<path d="{d}" fill="url(#f)" {borde}/><svg x="{(1024 - m) / 2}" y="{(1024 - m) / 2}" width="{m}" height="{m}" viewBox="0 0 48 48">{grosor(p, g) if n <= 24 else dibujo(p, g, n > 96)}</svg></svg>')

grad=lambda i,y1,y2,*c:f'<linearGradient id="{i}" gradientUnits="userSpaceOnUse" x1="0" y1="{y1}" x2="0" y2="{y2}">'+''.join(f'<stop offset="{o}" stop-color="{k}"/>' for o,k in c)+'</linearGradient>'
def lleva(d, s, t):
    """Mueve y agranda un trazo (coordenadas absolutas)."""
    r=[]
    for c,n in re.findall(r'([MLHVCZ])([^MLHVCZ]*)',d): r.append(c+' '.join(f'{float(v)*s+t:.3f}' for v in re.findall(r'-?[\d.]+',n)))
    return ''.join(r)

def macizo(formas):
    """formas: (elemento con {x} para sus atributos, relleno). Sombra, color y un canto suave de luz por dentro."""
    todo=lambda x:''.join(f.replace('{x}',x) for f,_ in formas)
    s=''.join(f'<g transform="translate(0 {.3+k*.3:.2f})" opacity=".06">{todo(f"fill={chr(34)}#0B1A33{chr(34)} stroke={chr(34)}#0B1A33{chr(34)} stroke-width={chr(34)}{k*.14:.2f}{chr(34)}")}</g>' for k in range(1,7))
    for i,(f,c) in enumerate(formas):
        s+=f'<clipPath id="r{i}">{f.replace("{x}","")}</clipPath>'+f.replace('{x}',f'fill="{c}"')+f'<g clip-path="url(#r{i})">'+''.join(f'<g transform="translate(0 .5)">'+f.replace('{x}',f'fill="none" stroke="url(#luz2)" stroke-width="{w}"')+'</g>' for w in (3,2,1))+'</g>'
    return s

LUZ2=f'<linearGradient id="luz2" gradientUnits="userSpaceOnUse" x1="0" y1="6" x2="0" y2="38"><stop offset="0" stop-color="#FFF" stop-opacity=".17"/><stop offset="1" stop-color="#FFF" stop-opacity="0"/></linearGradient>'
COLORES += LUZ2 + grad('fuego',2,46,(0,'#FF9A4A'),(.5,'#EE5A12'),(1,'#BE3A04'))+grad('oro',10,44,(0,'#FFE27A'),(.6,'#FBB81F'),(1,'#EE930B'))+grad('disco',21,43,(0,'#FFFFFF'),(1,'#D3CAC1'))+grad('cuero',26,41,(0,'#A06B47'),(1,'#4E2C17'))
f=lambda d:lleva(d,.72,.96)
LL1=f('M32 2C34 10 42 13 46 21C47 18 46.5 15 45 11C52 17 54 27 54 40C54 52.15 44.15 62 32 62C19.85 62 10 52.15 10 40C10 31 13 24 18 19C18 23 19 26 21 28C21 17 26 9 32 2Z')
LL2=f('M32 13C35 20 43 23 47 33C48 30 47.5 28 47 26C49 30 49 37 49 43C49 52.39 41.39 60 32 60C22.61 60 15 52.39 15 43C15 35 18 29 23 25C23 28 24 30 25 31C25 23 28 18 32 13Z')
TORO=[f('M21.5 35.5C21.5 40 24 41.2 27.4 40.5H36.6C40 41.2 42.5 40 42.5 35.5'),f('M27.4 40.5L28.8 49.6C29.7 53 31 54.8 32 54.8C33 54.8 34.3 53 35.2 49.6L36.6 40.5')]
def toro(c,w,y=0): return f'<g transform="translate(0 {y})" fill="none" stroke="{c}" stroke-width="{w}" stroke-linecap="round" stroke-linejoin="round">'+''.join(f'<path d="{d}"/>' for d in TORO)+'</g>'
LOGO=macizo([(f'<path stroke-linejoin="round" d="{LL1}" {{x}}/>','url(#fuego)'),(f'<path stroke-linejoin="round" d="{LL2}" {{x}}/>','url(#oro)'),('<circle cx="24" cy="31.92" r="10.5" {x}/>','url(#disco)')])+''.join(f'<g opacity=".12">{toro("#3A1C08",2.5+k*.25,.25+k*.18)}</g>' for k in (1,2,3))+toro('url(#cuero)',2.6)
MONO = f'<path fill-rule="evenodd" d="{LL1}M13.5 31.92a10.5 10.5 0 1 0 21 0a10.5 10.5 0 1 0 -21 0Z"/>' + toro("#000000", 2.8)
def dibujo(p, g, grande=True): return LOGO

def capa(c, parte):
    """Para Android y los íconos que el sistema recorta: el dibujo solo, ocupando esa parte del lienzo."""
    return f'<svg {NS} viewBox="0 0 48 48"><defs>{COLORES}</defs><svg x="{24 - 24 * parte}" y="{24 - 24 * parte}" width="{48 * parte}" height="{48 * parte}" viewBox="0 0 48 48">{c}</svg></svg>'

def main():
    for dens, f in DENS.items():
        d = f"{RES}/mipmap-{dens}"
        escribe(f"{d}/ic_launcher_frente.png", png(capa(dibujo("", 0), 47 / 108), round(108 * f))); escribe(f"{d}/ic_launcher_mono.png", png(capa(MONO, 47 / 108), round(108 * f)))
        escribe(f"{d}/ic_launcher.png", png(icono("", max(32, round(48 * f)), 34), round(48 * f)))
    xml = '<?xml version="1.0" encoding="utf-8"?>\n<!-- Lo genera tools/art/iconos.py -->\n'
    escribe(f"{RES}/mipmap-anydpi-v26/ic_launcher.xml", xml + '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n    <background android:drawable="@drawable/icono_fondo" />\n    <foreground android:drawable="@mipmap/ic_launcher_frente" />\n    <monochrome android:drawable="@mipmap/ic_launcher_mono" />\n</adaptive-icon>\n')
    escribe(f"{RES}/drawable/icono_fondo.xml", xml + '<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">\n    <gradient android:angle="270" android:startColor="#FFFFFF" android:endColor="#E9EDF3" />\n</shape>\n')
    print("Íconos listos: bullburn")

if __name__ == "__main__": main()
