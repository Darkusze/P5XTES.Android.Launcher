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

## 10. Ventana anfitriona de Unity (One UI / Galaxy A53)

El juego no se declara en el manifiesto: `GameRuntime.GameInstrumentation.newActivity` crea la clase
de actividad del juego dentro de la entrada de manifiesto de `StubActivity`/`SecondaryStubActivity`.
El zoom/recorte en Samsung no era un problema de orientación del stub ni del tamaño del `SurfaceView`
(forzar `setFixedSize`/`FLAG_LAYOUT_NO_LIMITS` lo empeoraba). El parche que funciona en un A53 real:

- **Manifiesto**: `<meta-data android:name="unity.render-outside-safearea" android:value="False" />`.
  Con `True`, Unity renderiza fuera del área segura y en One UI el marco escalado no coincide con la
  ventana. `BootstrapActivity` sigue en `locked`, y ni `<application>` ni los stubs declaran
  `resizeableActivity`/`screenOrientation`; se conservan `extractNativeLibs="true"`, los servicios y
  el `configChanges` de los stubs.
- **Recursos del juego sincronizados**: `GameRuntime.syncGameResourcesConfiguration` copia la
  `Configuration` y las `DisplayMetrics` del host a `gameContext.getResources()`. Se llama en
  `prepare()` (antes de que Unity lea métricas), en `onResume` y en cada tick del watcher de
  orientación. Así el juego nunca arranca con métricas verticales aunque el bootstrap esté `locked`.
- **Paquete del host en las ventanas**: Samsung GameManagerService/GOS aplica escalado de
  compatibilidad (p. ej. 0,75×) cuando el `LayoutParams.packageName` es el paquete virtual del juego,
  mientras el `SurfaceView` se renderiza a 1,0×. Por eso:
  - `CustomContextWrapper.getOpPackageName()` y `getBasePackageName()` devuelven el paquete del host
    (`BuildConfig.APPLICATION_ID`), que es el que `ViewRootImpl` usa para sembrar el `packageName`.
  - `GameRuntime.installWindowSessionHook` envuelve `WindowManagerGlobal.sWindowSession`
    (`IWindowSession`) y reescribe `LayoutParams.packageName` al paquete host en cada
    `addView`/`updateViewLayout`. El flag `windowSessionHooked` solo se marca tras instalar el proxy.
  - `prepare()` fija también `activity.getWindow().getAttributes().packageName = hostPackage`.
- **Modo inmersivo/cutout**: `Utilities.applyWindowInsets` amplía el padding del loading view con los
  _safe insets_ del `DisplayCutout` (API 28+), para que el contenido no quede bajo el notch mientras
  Unity usa el área segura.
- **SurfaceView**: `GameRuntime` no instala `OnLayoutChangeListener` ni llama a `setSizeFromLayout()` /
  `setFixedSize()`. Unity gestiona libremente su propio búfer.

## 11. Estabilidad en Android 10–12 / Realme UI (`targetSdk = 36`)

Cambios aplicados sobre el contenedor virtualizado para evitar cierres en transiciones de
actividades puente (`com.wpsdk.unity.activity` / `com.wpsdk.global`) y pausas en Android 10–12
(API 29–31, p. ej. Realme UI / ColorOS), sin alterar los invariantes de §10 ni FastTranslator:

- **Compatibilidad de stdlib Java con API < 33 (`minSdk = 24`, Android 10–12)**:
  - `Utilities` expone `readAllBytes(InputStream)` (bucle con `ByteArrayOutputStream`) y
    `readFileBytes(File)` para sustituir `InputStream.readAllBytes()` (API 33+, que fallaba con
    `NoSuchMethodError` en `Utilities.readMarker` en Android 11) y `Files.readAllBytes(file.toPath())`
    (API 26+) en `FastTranslatorConfig`.
  - Eliminadas también llamadas no disponibles en API < 31/30 sin desugaring: `"=".repeat(50)` en
    `CrashDetector` (constante `SEPARATOR`), `List.of(path)` en `NativeLibraryManager`
    (`Collections.singletonList`) y `Objects.requireNonNullElse` en `BootstrapActivity`.
- **Protección de reflexión en API < 33 (`GameRuntime.pinGameResources`)**:
  - `pinGameResources()` (así como los volcados de diagnóstico de campos en `logDiagnostics()`)
    envuelve `Class.getDeclaredFields()` / `Field.getType()` en
    `catch (LinkageError | TypeNotPresentException)`. En Android 10–12 (API < 33), las subclases de
    `Activity` del juego/SDK que referencian APIs modernas como `android.window.OnBackInvokedCallback`
    lanzaban `NoClassDefFoundError` al enumerar todos sus campos; con esta protección se intenta
    buscar `mResources` directamente por nombre en esa clase y se continúa recorriendo las
    superclases (`ContextThemeWrapper`, etc.) sin abortar `prepare()`.
- **Manifiesto y tema v31**:
  - `StubActivity` y `SecondaryStubActivity` añaden `colorMode|fontWeightAdjustment` a
    `android:configChanges` para evitar recreaciones de la actividad Unity tras videos/cambios de
    gama cromática (conservando `unity.render-outside-safearea=False` y el resto de atributos).
  - `res/values-v31/styles.xml`: `BaseUnityTheme` vuelve a heredar de
    `android:Theme.Material.Light.NoActionBar.Fullscreen` (en lugar de `Theme.Holo`).
- **Aislamiento de `Intent` y enrutamiento (`InstrumentationHooks`, `GameRuntime`, `BootstrapActivity`)**:
  - `InstrumentationHooks.getInjectedIntent(intent, stubClass)` construye un `Intent` contenedor
    limpio sin duplicar los extras del `ClassLoader` del juego en el `Bundle` externo (evita
    `BadParcelableException` si hooks OEM inspeccionan el `Intent`) y elimina flags destructivos
    (`FLAG_ACTIVITY_CLEAR_TASK`, y `CLEAR_TOP`/`SINGLE_TOP` en `SecondaryStubActivity`).
  - `BootstrapActivity` crea el `Intent` inicial con el `ComponentName` del paquete del juego
    (`resolvedLauncherComponent`) y registra la actividad principal en `GameRuntime.install`.
  - `GameRuntime.GameInstrumentation.wrap()` resuelve `Intent` implícitos cuyo destino pertenece al
    juego, convierte autorreferencias a `StubActivity` hacia la actividad principal del juego, y
    enruta los relanzamientos de la actividad principal hacia `StubActivity` (`singleTask`) en lugar
    de duplicar Unity en `SecondaryStubActivity`. Además cubre `execStartActivity(..., UserHandle)`
    para `String`, `execStartActivities` y `execStartActivitiesAsUser`.
  - `GameRuntime.prepare()` tolera `NameNotFoundException` (actividades dinámicas/hotfix) con
    fallback al tema de `ApplicationInfo` y actualiza `ContextThemeWrapper.mThemeResource` al ID del
    tema del juego antes de aplicar `setTheme()`.
- **Contexto, `PendingIntent`, GMS, JNI y `CrashDetector` en Android 11–12**:
  - `CustomContextWrapper.create(...)` aísla el `@Override` de `getAttributionSource()` en una
    subclase privada `Api31ContextWrapper` instanciada solo en API ≥ 31 (evita referencias a
    `android.content.AttributionSource` en Android 10–11), mientras `getDataDir()`,
    `getOpPackageName()` y `getBasePackageName()` delegan al contexto host (`fusionContext`).
  - `ActivityManagerHooks` garantiza `PendingIntent.FLAG_IMMUTABLE` en API 31+ cuando el SDK omite
    los flags de mutabilidad en `getIntentSender` / `getIntentSenderWithFeature`.
  - `GameRuntime` amplía `isGmsCallingPackageError()` a los mensajes de UID/`AttributionSource` de
    GMS/Firebase/Play y protege también hilos secundarios mediante un `UncaughtExceptionHandler` que
    conserva el manejador previo (`CrashDetector`) para cualquier fallo real.
  - `CrashDetector` se inicializa tanto en `SelectorActivity` (`onCreate` y `onResume`) como en
    `BootstrapActivity` (`onCreate`, además de persistir `bootstrap_error_<ts>.txt` en
    `failAndFinish`), inspecciona los últimos 5 registros de `ApplicationExitInfo` con deduplicación
    por timestamp, y guarda `native_crash_<timestamp>.txt` para `REASON_CRASH_NATIVE` (además de
    `anr_*` y `exit_info_<reason>_*` para `REASON_SIGNALED`, `REASON_LOW_MEMORY`, `REASON_EXIT_SELF`,
    `REASON_OTHER`, etc.), drenando el stream por bloques con soporte para gzip, texto UTF-8 y
    tombstone protobuf.
  - **JNI (`dotnet.cpp`, `fusion.cpp`, `fusion_config.cpp`, `java.h`, `elf.cpp`)**: `hr` pasa de
    `uint32_t` a `int32_t` en `dotnet_execute_assembly` (corrigiendo `hr >= 0` siempre verdadero que
    anulaba el reintento W^X y saltaba a un `managedDelegate` no inicializado), se añaden guardas de
    reentrancia y punteros nulos en `fusion_bootstrap_from_libmain` / `fusion_parse_config` /
    `GET_JAVA_STRING`, y validación de tamaño mínimo ELF antes de `mmap` en `elf.cpp`.
  - *Nota sobre inicio de sesión con Google*: `com.wpsdk.global` usa Google Sign-In nativo sin
    fallback web al ocultar GMS, por lo que en entornos virtualizados debe utilizarse **Sign in with
    Link Account** (no se incluye ocultación de GMS en `PackageManagerHooks`).
