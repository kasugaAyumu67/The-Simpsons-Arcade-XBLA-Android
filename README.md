# The Simpsons Arcade XBLA: Android

Port de Android de The Simpsons Arcade (XBLA, Xbox 360) sobre el recompilador de la base de Earthworm Jim HD:
ReXGlue v0.10.0 con los parches de Android del SDK, y un lanzador Kotlin con controles táctiles.
Todo se compila con GitHub Actions (`.github/workflows/android.yml`).

## Datos del juego

El repo no incluye el juego. El workflow necesita el secreto `SIMPSONS_XEX_URL` (URL privada de descarga del
`default.xex` del paquete XBLA, título `584111FA`). En el teléfono, el importador acepta un ZIP con el paquete
extraído o el paquete LIVE.

## Estado

- Build: el workflow traduce el `default.xex` (codegen de ReXGlue v0.10) y compila `libmain.so` y el APK.
- Controles táctiles: dos layouts (menús y niveles), con las posiciones y opacidades de las capturas.
  El juego todavía no dice en qué escena está, así que el overlay muestra el de menús (TODO en
  `TouchControls.kt`).
- Pendiente: ganchos del juego (VdSwap, escena, vibración y remapeo de mando), análisis de este binario
  (setjmp, helpers ABI, saltos) en `simpsons/overrides_v010.toml`, importador con los valores reales del XEX,
  y ultrawide sin estirar (lo último, como se pidió).

Las direcciones de Earthworm (setjmp, helpers ABI y su parche de registros) no se copiaron: son de otro binario.
