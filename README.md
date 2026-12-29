# MS — Sonora

Cliente de música para Android en Kotlin con Jetpack Compose y Media3/ExoPlayer.
Interfaz Liquid Glass con fondo derivado de la carátula, mini-reproductor,
reproductor expandido con cola, búsqueda, exploración por géneros, caché
offline de pistas muy reproducidas y ajustes de tema y calidad de audio.

> Estado: alfa en desarrollo activo. La arquitectura y la interfaz están
> tomando como referencia de patrones —no de código— a
> [aeri-mobile](https://github.com/grapedjuice/aeri-mobile), el cliente
> Android de Aeri (antes ytm-rs).

## Requisitos

- JDK 21
- Android SDK (compileSdk 36)
- Gradle 9.3.1 (la CI lo instala; el wrapper del repo está pendiente de restaurar)

## Compilar

```bash
gradle assembleDebug
```

El APK de depuración queda en `app/build/outputs/apk/debug/`.
La CI de GitHub Actions compila el APK en cada push y publica una copia
descargable en la release `latest-apk`.

## Estructura

- `app/src/main/java/com/example/ui/` — Compose: pantallas, componentes
  Liquid Glass, reproductor y ViewModel.
- `app/src/main/java/com/example/player/` — motor de reproducción
  (ExoPlayer + proxy local + fallback WebView).
- `app/src/main/java/com/example/data/` — repositorio de búsqueda,
  caché de audio y preferencias.

## Hoja de ruta

1. CI segura: publicar solo desde `main`, permisos mínimos, tests y lint.
2. Reproductor como servicio (`MediaSessionService`) con notificación y
   controles en pantalla de bloqueo.
3. Separación en módulos (`:player`, `:innertube`, `:app`) y paquete propio.
4. Motor visual con tres aspectos: Sonora, Material You y Liquid Glass.
5. Actualización de dependencias y limpieza de las que no se usan.

## Licencia

Pendiente de decidir por el autor.
