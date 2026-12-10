# SPEC_ANDROID — Arquitectura de traducción (P5XTES.FastTranslator)

Contrato del comportamiento **implementado** en P5XTES.Android.Launcher tras la migración de
XUnity.AutoTranslator a P5XTES.FastTranslator. Verificado estáticamente (javac con `android.jar` +
classpath del cache; sin Gradle). Sirve como contrato de no regresión para Fusion Core.

---

## 1. Fuentes de instalación

| Origen | Contenido | Destino |
| --- | --- | --- |
| `assets/BepInEx-arm64.zip`, `dotnet-arm64.zip`, `il2cpp2mono-arm64.zip` | Núcleo BepInEx, runtime .NET, Mono | `<BepInEx>/`, `files/fusion_runtime/` (Bootstrap, sin cambios) |
| `assets/P5XProfileIDHider.dll` | Plugin "Ocultar ID" (net10.0) | `<BepInEx>/plugins/` bajo demanda |
| GitHub `P5XTESAL.Android.*.zip` (`Kind.BUNDLE`) | Paquete base: **únicamente** `BepInEx/plugins/P5XTES.FastTranslator.dll` (net10.0, **sin YamlDotNet.dll**) | `<BepInEx>/plugins/` |
| GitHub `Only.text.translation.*.zip` (`Kind.TEXT`) | Diccionarios de texto (los 3 JSON del pack FastTranslator o `.txt` XUnity de releases antiguos) | `<BepInEx>/Translation/es/Text/` (carpeta reemplazada entera) |
| GitHub `Only.texture.translation.*.zip` (`Kind.TEXTURE`) | PNG traducidos + `pc_sprite_map.json` (pack compartido con el patcher de PC) | `<BepInEx>/Translation/es/Texture/` (carpeta reemplazada entera) |

`fetchLatestAssets()` busca `BUNDLE`, `TEXT` y `TEXTURE` por nombre normalizado; la tarjeta base
muestra versión instalada vs. disponible. El paquete base **no trae BepInEx completo**: Fusion Core
despliega BepInEx (`core/`, `interop/`, `unity-libs/`, `config/`) al iniciar el juego.

## 2. Limpieza de XUnity (`XUnityCleanup.clean`)

Ejecutada al instalar/actualizar el paquete base (`BUNDLE`), antes de extraer el ZIP
(idempotente, solo si los restos existen). Rutas relativas a `<BepInEx>/`:

- `plugins/XUnity.ResourceRedirector.dll` y la carpeta `plugins/XUnity.ResourceRedirector/`,
  borrados explícitamente (y a cualquier profundidad).
- Cualquier otro archivo o carpeta cuyo nombre **empiece por `XUnity.`** dentro de `plugins/`
  (`XUnity.AutoTranslator.dll`, `XUnity.Common.dll`, `XUnity.AutoTranslator/`, ...), además de
  `ExIni.dll`. Red de seguridad: también se borra cualquier nombre que contenga `xunity`
  (p. ej. `BepInEx.XUnity.*`).
- `config/AutoTranslatorConfig.ini` y `config/gravydevsupreme.xunity.resourceredirector.cfg`.
- `config/cache/` (**solo la subcarpeta**: el resto de `config/` se preserva).
- `atlas_map_es.json` heredado de `Translation/es/{Text,Texture}` y el volcado legacy
  `Translation/es/Text_YAML/textos_nuevos.yaml`.
- **No** borra los diccionarios de `Translation/es/Text`: instalar el paquete de Textos reemplaza esa
  carpeta entera (borrarlos aquí dejaría al usuario sin traducción hasta instalar Textos).

## 3. Despliegue de FastTranslator (`TranslationInstaller`)

1. **Plugin** (`Kind.BUNDLE`): la tarjeta base descarga `P5XTESAL.Android.*.zip` de GitHub Releases
   (contiene únicamente `BepInEx/plugins/P5XTES.FastTranslator.dll`), ejecuta la limpieza de XUnity
   (§2), extrae el ZIP y aplica `FastTranslatorConfig.ensureAndroidDefaults`. Muestra versión
   instalada vs. disponible en GitHub (botón Instalar/Reinstalar).
2. **Textos** (`Kind.TEXT`): descarga el pack de GitHub Releases (mismo flujo: descarga,
   verificación del ZIP **antes** de borrar nada, luego reemplazo completo de `Translation/es/Text/`)
   y al terminar se regenera `z_protagonista_es.json`. El manifiesto `files:<paquete>.TEXT`
   (SharedPreferences `translations`) registra las rutas extraídas para la desinstalación exacta.
3. **Texturas** (`Kind.TEXTURE`): descarga `Only.texture.translation.*.zip` de GitHub Releases —el
   mismo pack que usa el patcher de PC, porque las texturas son 100 % compatibles— con verificación del
   ZIP **antes** de borrar la carpeta `Translation/es/Texture`; luego reemplazo completo (PNG +
   `pc_sprite_map.json`). Se advierte en el log si el pack no trae `pc_sprite_map.json` (Android
   reconstruye los sprites por nombre).
4. **Config**: `ensureAndroidDefaults` garantiza `ImageScanInterval = 0`, `TextureScanInterval = 2.0`
   y `TextureScanBudget = 2` en cada instalación del paquete base. El `config/` creado por Fusion
   Core y BepInEx nunca se sobrescribe desde la app.

## 4. Nombre del protagonista (`ProtagonistName`)

- Archivo: `<BepInEx>/Translation/es/Text/z_protagonista_es.json`, **UTF-8 sin BOM**, JSON minificado.
  El prefijo `z_` hace que el plugin lo cargue el último (orden alfabético): sus claves ganan sin
  tocar el pack.
- Contenido (claves fijas = nombres base del pack): `{"Nagisa Kamisiro": "<Nombre> <Apellido>",
  "Nagisa": "<Nombre>", "Kamisiro": "<Apellido>"}`.
- Restaurar el nombre por defecto (`Nagisa` / `Kamisiro`) **elimina** el archivo; los espacios
  internos y bordes se eliminan de ambos campos.
- Tras instalar/actualizar `TEXT` (la carpeta se reemplaza entera) se regenera desde
  `<paquete>:protagonist_first/last` (`ProtagonistName.reapplyAfterTextInstall`).
- Habilitado en UI solo con acceso a storage y FastTranslator instalado.

## 5. Ocultar ID (`ProfileIdHider`)

- Ya no hay regex sobre `UI.txt`: es el plugin **P5XProfileIDHider.dll** (net10.0) en `plugins/`.
- **Activar**: si existe `P5XProfileIDHider.dll.bak` se borra un `.dll` residual y se renombra el bak;
  si no existe ninguno, se extrae desde `assets/P5XProfileIDHider.dll` (copia a `*.tmp` + rename).
- **Desactivar**: renombra `.dll` → `.dll.bak` (BepInEx ignora los `.bak`).
- Estado mostrado: `ACTIVE` (dll) / `INACTIVE` (solo bak) / `NOT_INSTALLED`; el switch refleja siempre
  el disco. La preferencia `<paquete>:hide_id` (`FusionSettings`) es complementaria.
- Requisito: solo `plugins/` (no depende de textos/texturas). Efectivo al **reiniciar el juego**.

## 6. Selector de idioma (`FastTranslatorConfig`)

Archivo: `<BepInEx>/config/com.darkusze.p5xtes.fasttranslator.cfg` (nombre derivado del GUID).

| Opción | Escribe |
| --- | --- |
| ES / FR / BR / IT | `[General] Enabled = true` + `TargetLanguage = es/fr/pt/it` (BR → `pt`) |
| Off | `[General] Enabled = false` (TargetLanguage se recuerda) |

No existe opción EN: la build Global ya viene en inglés de fábrica y "jugar en inglés" es Off.
Un `.cfg` heredado con `TargetLanguage = en` se muestra como Off y ningún chip queda seleccionado.

- **Siempre** se garantiza `[Textures] ImageScanInterval = 0`, `TextureScanInterval = 2.0` y
  `TextureScanBudget = 2` (estabilidad de sprites y bajo uso de memoria en Android; también corrige el
  `ImageScanInterval = 1.5` heredado de las versiones 1.1.1/1.1.2).
- Solo se tocan esas claves: el resto de secciones, comentarios y orden se preservan (edición INI por
  líneas, tipo de salto de línea conservado, escritura atómica).
- Si el `.cfg` no existe pero el plugin está instalado, se crea **parcial** (solo esas claves);
  BepInEx completa el resto con defaults al primer arranque. Sin el plugin, el selector está
  deshabilitado y la app nunca crea nada.
- La lectura normaliza valores externos (`pt-BR`, `ES` → chip); sin `.cfg` se asume
  `Enabled = true`, `TargetLanguage = es`.

## 7. Desinstalación

- `TEXT`: borra las rutas del manifiesto; sin manifiesto (instalaciones muy antiguas), todo `.txt`/
  `.json` de `Translation/es/Text` salvo `z_protagonista_es.json`.
  `z_protagonista_es.json` y `config/P5XTES.TranslationCache.<idioma>.json` se conservan.
- `TEXTURE`: borra `Translation/es/Texture` completa. `BUNDLE`: sin desinstalación.

## 8. Invariantes

1. No tocar la extracción de `BepInEx-arm64.zip` ni escribir fuera de `<BepInEx>` (protecciones de
   path traversal de `extract`/`deleteRecursively`).
2. `config/` del bundle se conserva, salvo los restos de XUnity listados en §2.
3. Nunca distribuir ni copiar `YamlDotNet.dll` en Android: el binario net10.0 no tiene código YAML.
4. Nunca crear `AutoTranslatorConfig.ini`; XUnity y FastTranslator no coexisten.
5. No borrar `z_protagonista_es.json` ni `P5XTES.TranslationCache.*` en desinstalaciones.
6. Los IDs de layout y el flujo de `TranslationsActivity` (`selector_*`, `bundle_card`, `text_card`,
   `texture_card`, chips `language_*`) son estables para el rediseño visual P5X.

## 9. Referencias

| Tema | Archivo (`fusionApp/src/main/java/dev/allofus/fusioncore/`) |
| --- | --- |
| Releases `BUNDLE`/`TEXT`/`TEXTURE`, extracción ZIP, desinstalación | `tools/TranslationInstaller.java` |
| Limpieza XUnity | `tools/XUnityCleanup.java` |
| `z_protagonista_es.json` | `tools/ProtagonistName.java` |
| `.dll` ↔ `.dll.bak` | `tools/ProfileIdHider.java` |
| `.cfg` de FastTranslator | `tools/FastTranslatorConfig.java` |
| UI, manifiestos, preferencias de pack | `TranslationsActivity.java`, `FusionSettings.java` |
| Assets binarios | `fusionApp/src/main/assets/{BepInEx,dotnet,il2cpp2mono}-arm64.zip`, `P5XProfileIDHider.dll` |

## 10. Ventana anfitriona de Unity (One UI / rotación)

El juego no se declara en el manifiesto: `GameRuntime.GameInstrumentation.newActivity` crea la clase
de actividad del juego dentro de la entrada de manifiesto de `StubActivity`/`SecondaryStubActivity`.
Por eso los atributos de ventana y orientación del host son los que ve el sistema:

- `StubActivity` declara `screenOrientation="sensorLandscape"` (P5X es landscape-only),
  `resizeableActivity="true"` y `configChanges` con `orientation|screenSize|screenLayout|smallestScreenSize|keyboardHidden`
  (dentro de un conjunto más amplio). `<application>` también declara `resizeableActivity="true"` (sin tocar
  `extractNativeLibs="true"`). Así Unity se crea ya en horizontal y Samsung One UI no lo mete en el modo de
  compatibilidad de aspecto/densidad que reescala y recorta el surface (Galaxy A53).
- `BootstrapActivity` ya no está `locked`: `applyBootstrapOrientation` le aplica la orientación
  objetivo en cuanto se resuelve, antes de `startActivity`, y la reaplica justo antes del lanzamiento.
  El juego nunca arranca con `DisplayMetrics` verticales.
- `InstrumentationHooks.applyHostWindow` (solo actividad principal, antes de su `onCreate`) fija
  `LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES` (API 28+), `setDecorFitsSystemWindows(false)` (API 30+)
  y `MATCH_PARENT`, para que la ventana coincida con las métricas reales que Unity usa al renderizar.
- `GameRuntime` sincroniza el `SurfaceView` tanto en el `OnLayoutChangeListener` del decor como en
  `onResume`: compara el `SurfaceFrame` con el viewport real y, si no coinciden en landscape
  (`viewportWidth > viewportHeight`), llama a `holder.setSizeFromLayout()` **y** a
  `holder.setFixedSize(viewportWidth, viewportHeight)`. Tras reajustar, reaplica el modo inmersivo
  (`LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES`, `FLAG_FULLSCREEN`, `FLAG_LAYOUT_NO_LIMITS`,
  `setDecorFitsSystemWindows(false)`). Si el frame ya coincide no se toca, así que los equipos sanos
  conservan la resolución elegida por Unity.
