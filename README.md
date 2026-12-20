# Cámara Taller

App Android personal para sacar el máximo partido a las lentes de un Samsung Galaxy S26 Ultra
(control de resolución, RAW y procesado) al fotografiar esculturas.

## Fase 1: diagnóstico

Lista las cámaras que Android deja ver a una app de terceros y qué permite cada una:
lentes físicas, resoluciones JPEG/RAW, modos de reducción de ruido y de realce de bordes.
El informe se puede copiar o compartir desde la propia app.

## Compilar

GitHub Actions compila el APK con cada push a `main` y lo publica en la sección **Releases**.
Se instala en el móvil descargando el archivo `camara-taller.apk` de la última release.

La clave de firma (`app/debug.keystore`) es solo de pruebas, para poder actualizar la app
sin desinstalarla.
