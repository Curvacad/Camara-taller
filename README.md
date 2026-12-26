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

## Planta (rama `planta`)

App aparte que saca la planta de una habitación con el AR del móvil: esquinas, altura, puertas,
ventanas y enchufes, con corrección de puntos y vista en 3D. Las habitaciones y sus fotos se guardan
solo en el móvil. Se compila con cada push a la rama `planta` (releases `planta-N`).

- `planta/src/main/assets/`: pasos, medidas, planta y 3D. `geo.js` es la geometría.
- `planta/visor/`: fuente del visor 3D. `npm i && npm run build` genera `assets/visor.js`.
- `planta/pruebas/`: `node --test planta/pruebas/geo.test.js` y `python3 planta/pruebas/simular.py`,
  que recorre la app en Chrome con una habitación simulada.
