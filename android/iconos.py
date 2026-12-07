"""Genera el icono de DJ Library (barras de sonido moradas sobre fondo oscuro)
en todos los tamaños que piden la app Android y la web. Se ejecuta con
android/iconos.sh, que lo lanza en Docker con Pillow."""
import sys
from pathlib import Path

from PIL import Image, ImageDraw

MORADO, MORADO2, OSCURO = (111, 92, 255), (178, 92, 255), (14, 17, 22)
# Alto de cada barra, en proporcion al lado del icono
ALTURAS = [0.22, 0.40, 0.30, 0.52, 0.34, 0.18]
ANCHO, HUECO = 0.07, 0.035


def barras(escala: float = 1.0):
    """Las barras como (x, y, ancho, alto, color), en un cuadrado de lado 1."""
    a, h = ANCHO * escala, HUECO * escala
    x = (1 - (len(ALTURAS) * a + (len(ALTURAS) - 1) * h)) / 2
    for i, alto in enumerate(ALTURAS):
        t = i / (len(ALTURAS) - 1)
        color = tuple(round(MORADO[k] + (MORADO2[k] - MORADO[k]) * t) for k in range(3))
        yield x, 0.5 - alto * escala / 2, a, alto * escala, color
        x += a + h


def dibujar(lado: int, escala: float = 1.0, fondo: str = "redondeado") -> Image.Image:
    """fondo: 'redondeado' (icono suelto), 'lleno' (el sistema lo recorta) o
    'nada' (solo las barras, para la capa de delante de Android)."""
    g = 8
    n = lado * g
    im = Image.new("RGBA", (n, n), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    if fondo == "redondeado":
        d.rounded_rectangle([0, 0, n - 1, n - 1], radius=n * 0.22, fill=OSCURO)
    elif fondo == "lleno":
        d.rectangle([0, 0, n, n], fill=OSCURO)
    for x, y, a, alto, color in barras(escala):
        d.rounded_rectangle([x * n, y * n, (x + a) * n, (y + alto) * n], radius=a * n / 2, fill=color)
    return im.resize((lado, lado), Image.LANCZOS)


def hexa(color) -> str:
    return "#%02X%02X%02X" % color


def android(res: Path) -> None:
    # En el icono adaptativo se ven 72 de los 108dp y lo seguro son los 66 del
    # centro: a 0.8 el dibujo llena bien el icono sin salirse
    capa = 0.8
    for dens, f in {"mdpi": 1, "hdpi": 1.5, "xhdpi": 2, "xxhdpi": 3, "xxxhdpi": 4}.items():
        carpeta = res / f"mipmap-{dens}"
        carpeta.mkdir(exist_ok=True)
        dibujar(round(48 * f)).save(carpeta / "ic_launcher.png")
        dibujar(round(48 * f)).save(carpeta / "ic_launcher_round.png")
        dibujar(round(108 * f), capa, "nada").save(carpeta / "ic_launcher_foreground.png")
    trazos = "\n".join(
        f'    <path android:fillColor="#FFFFFFFF" android:pathData="'
        f"M{(x + a / 2) * 108:.2f},{y * 108:.2f}"
        f"a{a * 54:.2f},{a * 54:.2f} 0,0 1,{a * 54:.2f} {a * 54:.2f}"
        f"v{(alto - a) * 108:.2f}"
        f"a{a * 54:.2f},{a * 54:.2f} 0,0 1,{-a * 108:.2f} 0"
        f"v{-(alto - a) * 108:.2f}"
        f'a{a * 54:.2f},{a * 54:.2f} 0,0 1,{a * 54:.2f} {-a * 54:.2f}z" />'
        for x, y, a, alto, _ in barras(capa)
    )
    (res / "drawable" / "ic_launcher_monocromo.xml").write_text(
        '<?xml version="1.0" encoding="utf-8"?>\n'
        "<!-- Version de un color para los iconos tematicos de Android 13+\n"
        "     (el sistema la tiñe). Generado por android/iconos.py -->\n"
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        '    android:width="108dp"\n    android:height="108dp"\n'
        '    android:viewportWidth="108"\n    android:viewportHeight="108">\n'
        f"{trazos}\n</vector>\n"
    )


def web(public: Path) -> None:
    dibujar(48).save(public / "favicon.ico", sizes=[(16, 16), (32, 32), (48, 48)])
    dibujar(32).save(public / "favicon-32.png")
    # Los de la pantalla de inicio los recorta el sistema: fondo entero y el
    # dibujo dentro de la zona segura
    dibujar(180, 0.9, "lleno").save(public / "apple-touch-icon.png")
    dibujar(180, 0.9, "lleno").save(public / "icono-180.png")
    dibujar(192, 0.8, "lleno").save(public / "icono-192.png")
    dibujar(512, 0.8, "lleno").save(public / "icono-512.png")
    rects = "\n".join(
        f'  <rect x="{x * 32:.2f}" y="{y * 32:.2f}" width="{a * 32:.2f}" height="{alto * 32:.2f}" '
        f'rx="{a * 16:.2f}" fill="{hexa(color).lower()}"/>'
        for x, y, a, alto, color in barras()
    )
    (public / "favicon.svg").write_text(
        '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 32 32">\n'
        '  <rect width="32" height="32" rx="7" fill="#0e1116"/>\n'
        f"{rects}\n</svg>\n"
    )


if __name__ == "__main__":
    android(Path(sys.argv[1]))
    web(Path(sys.argv[2]))
