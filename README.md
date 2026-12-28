# Cámara Taller

App Android personal para sacar el máximo partido a las lentes de un Samsung Galaxy S26 Ultra
(control de resolución, RAW y procesado) al fotografiar esculturas.

## Fase 2: visor manual (v0.2)

- Botones de lente (0.6x, 1x, 3x, 5x) usando cada cámara física por separado.
- ISO, velocidad, EV, enfoque (toca el visor para enfocar).
- Procesado: reducción de ruido, nitidez (realce de bordes) y curva de tono.
- Formato RAW (DNG) + JPEG, ráfaga, temporizador y disparo con los botones de volumen.
- Las fotos se guardan en `DCIM/CamaraTaller`.

## Fase 1: diagnóstico (botón "Info lentes")

Lista las cámaras que Android deja ver a una app de terceros y qué permite cada una:
lentes físicas, resoluciones JPEG/RAW, modos de reducción de ruido y de realce de bordes.
El informe se puede copiar o compartir desde la propia app.

## Compilar

GitHub Actions compila el APK con cada push a `main` y lo publica en la sección **Releases**.
Se instala en el móvil descargando el archivo `camara-taller.apk` de la última release.

La clave de firma (`app/debug.keystore`) es solo de pruebas, para poder actualizar la app
sin desinstalarla.

## Scan (rama `scan`)

App aparte que guía con AR para fotografiar una escultura de pared desde una cúpula de puntos y
dispara sola. En pared basta con encuadrar la pieza entera: la app busca su centro, la rodea con una
caja y recoloca la guía si el AR salta. Tras la cúpula (75 fotos) sigue por los laterales, por arriba y por
abajo hasta quedar junto a la pared (54 más), si se quiere. Cada foto se revisa al hacerla y, una vez
aceptada, no se vuelve a pedir. Se compila con cada push a la rama `scan` (releases `scan-N`).
