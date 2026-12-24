# Bullburn logo proposal: emoji-style flame, CD disc in the yellow core, bull branded on the disc
OUTER = "M32 2C34 10 42 13 46 21C47 18 46.5 15 45 11C52 17 54 27 54 40A22 22 0 0 1 10 40C10 31 13 24 18 19C18 23 19 26 21 28C21 17 26 9 32 2Z"
INNER = "M32 13C35 20 43 23 47 33C48 30 47.5 28 47 26C49 30 49 37 49 43A17 17 0 0 1 15 43C15 35 18 29 23 25C23 28 24 30 25 31C25 23 28 18 32 13Z"
BULL = ["M21.5 35.5C21.5 40 24 41.2 27.4 40.5H36.6C40 41.2 42.5 40 42.5 35.5",
        "M27.4 40.5L28.8 49.6C29.7 53 31 54.8 32 54.8C33 54.8 34.3 53 35.2 49.6L36.6 40.5"]
_N = 0
def _bull(stroke, width, dx=0, dy=0, extra=""):
    t = f' transform="translate({dx} {dy})"' if (dx or dy) else ''
    paths = "".join(f'<path d="{d}"></path>' for d in BULL)
    return f'<g fill="none" stroke="{stroke}" stroke-width="{width}" stroke-linecap="round" stroke-linejoin="round"{t}{extra}>{paths}</g>'

def logo(size, label="Logo de Bullburn (propuesta)", disc="#ECE7E2", ring="#CDC3BA",
         outer="#EA580C", inner="#FBBF24"):
    # toro hundido en el disco: halo quemado, borde claro abajo, sombra arriba, fondo tostado
    global _N
    _N += 1
    cid = f"bbdisc{_N}"
    relief = (f'<g clip-path="url(#{cid})">'
              + _bull("#B98F6E", 5, extra=' opacity=".3"')
              + _bull("#FFFFFF", 3.2, .4, .4)
              + _bull("#5E3B26", 3.2, -.4, -.4)
              + _bull("#9A6B4C", 2.3)
              + '</g>')
    return (f'<svg width="{size}" height="{size}" viewBox="0 0 64 64" role="img" aria-label="{label}">'
            f'<path d="{OUTER}" fill="{outer}"></path>'
            f'<path d="{INNER}" fill="{inner}"></path>'
            f'<defs><clipPath id="{cid}"><circle cx="32" cy="43" r="13.6"></circle></clipPath></defs>'
            f'<circle cx="32" cy="43" r="14.5" fill="{disc}"></circle>'
            f'<circle cx="32" cy="43" r="12" fill="none" stroke="{ring}" stroke-width=".6"></circle>'
            f'<circle cx="32" cy="43" r="6" fill="none" stroke="{ring}" stroke-width=".6"></circle>'
            f'{relief}'
            f'<circle cx="32" cy="43" r="2.2" fill="{inner}" stroke="{ring}" stroke-width=".6"></circle>'
            f'</svg>')

def stamp(size, color, bg, label="Sello de Bullburn en un color (propuesta)"):
    # un color: llama en contorno, disco lleno y el toro recortado, como marca hundida
    return (f'<svg width="{size}" height="{size}" viewBox="0 0 64 64" role="img" aria-label="{label}">'
            f'<path d="{OUTER}" fill="none" stroke="{color}" stroke-width="2.4" stroke-linejoin="round"></path>'
            f'<circle cx="32" cy="43" r="14.5" fill="{color}"></circle>'
            + _bull(bg, 2.4) +
            f'<circle cx="32" cy="43" r="2.4" fill="{bg}"></circle></svg>')
