# TuBolsillo — Progreso del proyecto

> Documento de estado actualizado el 7-dic-2026. La migración KMP y las fases del
> MVP están completas; lo más reciente vive en la rama
> `feat/mejoras-funcionalidades` y **todavía no está committeado**.

## ¿Qué es TuBolsillo?

App de finanzas personales (Android hoy, iOS en camino) para agregar cuentas
bancarias venezolanas, Mercantil Panamá, Binance y Cashea, con **presupuesto
mensual por etiqueta**, **etiquetado en vivo** de transacciones (auto-aprendizaje
por comercio), patrimonio neto en USD y captura automática de movimientos. 100 %
local en el teléfono — **cero-conocimiento**: la data financiera nunca sale del
dispositivo.

## Estado actual

- Compila y pasa tests: `:shared:testDebugUnitTest` + `:app:assembleDebug` —
  **516 tests verdes** en JVM.
- Base Room en **versión 12** (20 entidades, 17 DAOs) con esquemas exportados
  1→12 y migraciones encadenadas.
- Base cifrada con **SQLCipher** desde la versión 12; migración automática desde
  el archivo sin cifrar con validación previa.
- Fases 0–5 del MVP Android y migración KMP (M0–M4) completas.
- Pendiente: iOS (M5), conector IMAP (M6), parser CSV común (M7), conector
  Mercantil VE y tuning de parsers con corpus real.

## Historia (commits)

| Commit | Fase | Contenido |
|---|---|---|
| `a785486` | Fase 0 | Esqueleto Android (Kotlin/Compose, Hilt, minSdk 26) |
| `e6c4dbc` | Fase 1 | Núcleo manual: Room v1 (11 entidades), money es-VE, presupuesto por etiqueta, etiquetado en vivo, pantallas |
| `1378298` | Fase 2 | Binance: SecretStore (Keystore), HMAC signer, sync 15min, pantalla de llaves |
| `d94bfe2` | Fase 3 | Captura automática SMS/push: CapturePipeline, DedupGate, TransferMatcher, 6 parsers, Capturas+Replay |
| `a9cb46a` | Fase 4 | Importación CSV con presets y reconciliación |
| `729ea49` | Fase 5 | Exportar respaldo JSON completo (SAF) |
| `35d819a` | Fase 5 | UX Binance: wizard 3 pasos con deep-link a API Management |
| `0376e73` | M0 | Bump Kotlin 2.2.20 + KSP 2.2.20-2.0.4 |
| `07838c0` | M1 | Módulo `shared` + código puro en commonMain |
| `3deedf8` | M2 | Room KMP 2.8.2 + sqlite-bundled, DataStore KMP, Koin |
| `93949f2` | M3 | Ktor 3.2.4 reemplaza Retrofit |
| `21f5b1d` | M4 | UI a shared (CMP, Koin ViewModels, navegación), Hilt eliminado |

## Trabajo sin commitear (`feat/mejoras-funcionalidades`)

Todas las tandas se implementaron y se pasaron por una revisión de código con
subagentes; los hallazgos bloqueantes se corrigieron.

- **Cashea**: compras a plazos con cuotas, pago de cuotas (vinculado,
  registrado, marcado o capturado), detección de pagos posibles, cancelación y
  deshacer. Criterio de **devengo**: la compra es un gasto único y pagar una
  cuota es una transferencia.
- **UX**:
  - Captura y permisos en el onboarding; bloqueo de app con biometría.
  - Alta manual mejorada (guardar y otro, descripción opcional, equivalencia).
  - Transferencias entre cuentas propias.
  - Registros con chips de período; revisión de capturas con descarte y
    selección múltiple.
  - Editor de movimiento con cambio de fecha y cuenta.
  - Categorías con confirmación y Deshacer.
  - Inicio con estados de carga, vacío y error.
  - Archivar cuentas con Deshacer y pantalla de archivadas.
  - Metas con aportes en otras monedas.
  - Barra y FAB solo en destinos raíz.
- **Alertas de presupuesto**: aviso al 75 % y al superar el límite, una vez por
  mes, categoría y nivel; se apaga en Menú; el tap abre Inicio en Presupuestos;
  no avisa al importar CSV ni al restaurar respaldo.
- **Préstamos personales** (migración 11→12): entidades
  `personal_loans`/`personal_loan_payments`, cobros y pagos parciales con
  conversión, categoría `LOAN` excluida de métricas, borrado con deshacer y
  desvinculación segura desde Registros.
- **Brecha cambiaria**: porcentaje oficial vs paralelo, variación a 7 y 30 días,
  gráfico de 30 días y chip en Inicio.
- **Tasas de respaldo**: orden de fuentes, snapshot e histórico, vigencia con
  fines de semana y feriados fijos de Venezuela, fuente y fecha efectiva en la
  UI, tasa manual, y worker periódico con backoff y `KEEP` sin duplicados.
- **Widgets**: tasas con brecha, disponible para gastar y alta rápida de gasto.
  Respetan el ajuste de privacidad y el bloqueo de app, con actualización por
  evento y periódica.
- **Cifrado SQLCipher**:
  - Clave de 32 bytes envuelta con el Keystore.
  - Bootstrap en segundo plano antes de Koin.
  - Migración atómica con `.bak`, `integrity_check` y validación de conteos.
  - Pantalla de recuperación para restaurar respaldo o empezar de cero (mueve
    la base ilegible, no la borra).
  - Reglas de backup/extracción que excluyen base y clave.
- **Respaldo**:
  - Respaldo automático con re-armado en `onCreate`.
  - Exportación de las 20 tablas.
  - Restauración en una única transacción (rollback ante fallo).
- **Smoke tests instrumentados** (compilados, sin ejecutar aquí por falta de
  adb): arranque, alta, transferencia, deshacer, préstamos, navegación y
  migración 10→12 sobre SQLCipher, con grafo Koin aislado y `MockEngine`.

## Arquitectura actual

```
shared/   (Kotlin Multiplatform)
├── commonMain/  ← corazón multiplataforma
│   ├── core/money|text|time    (puro, sin JVM: MoneyFormatter propio, acentos, kotlinx-datetime)
│   ├── core/db                 (Room KMP: 20 entidades + 17 DAOs, versión 12)
│   ├── core/notify             (CaptureNotifier, BudgetAlertNotifier)
│   ├── core/platform           (expect: dataStorePath, createHttpClient, BackgroundScheduler, WidgetUpdater)
│   ├── core/crypto             (SecretStore: llaves, credenciales y clave de base)
│   ├── core/di                 (Koin: dbModule, parserModule, networkModule, useCaseModule)
│   ├── domain/model|repo|usecase|reminders
│   └── data/parse|source/binance|portal|csv
├── androidMain/ ← actuals Android
│   ├── DatabaseBootstrap/Encryption (SQLCipher + migración del archivo plano)
│   ├── DatabaseBuilder (Room android + SQLCipherDriver)
│   ├── DataStorePath, HttpClientFactory, AndroidSecretStore (Keystore)
│   ├── AndroidCaptureNotifier, AndroidBudgetAlertNotifier, AndroidWidgetUpdater
│   └── BinanceSync, CsvImporter, BackupDestination (SAF)
├── androidUnitTest/ (Room en memoria, migraciones, Koin graph)
└── commonTest/  ← 516 tests en total (kotlin.test, MockEngine, Turbine)

app/      (androidApp)
├── ui/** se movió a shared; queda el host Android
├── data/source/sms|notification|binance|rates|backup
├── widget (RatesWidgetProvider, SafeToSpendWidgetProvider, QuickExpenseWidgetProvider)
├── core/di (AndroidPlatformModule), BinanceWorkerFactory
├── TubolsilloApp (bootstrap de base, startKoin), MainActivity
├── androidTest/smoke (runner y Application de test aislados)
└── AndroidManifest (NLS, POST_NOTIFICATIONS, widgets, reglas de backup)
```

## Decisiones clave

1. **Sin backend** (MVP): todo on-device; email IMAP local en iOS (M6). El
   backend cero-conocimiento (Lambdas) llega cuando se masifique.
2. **Base cifrada**: la app no se publica en Play, así que se optó por SQLCipher
   con clave en Keystore y migración que nunca borra datos: si algo falla, sigue
   sin cifrar y reintenta.
3. **Cashea por devengo**: la compra es un gasto único en la línea BNPL y cada
   cuota es una transferencia.
4. **Captura automática**: SMS (Android), push de apps bancarias (Android),
   **email IMAP (iOS — SMS es imposible en Apple)**, Binance API, CSV, manual.
   Los parsers son canal-agnósticos.
5. **iOS vía Kotlin Multiplatform + Compose Multiplatform 1.8.2** (una sola UI
   para ambos). El usuario tiene Mac para Xcode.
6. **Modo API bancario (futuro)**: KYC obligatorio (cédula + selfie), **pull
   solo cuando el usuario refresca** (cero polling, cero webhooks), read-only.
7. **Monetización**: FREE SIN ADS (la confianza es el producto) → premium
   $2-4/mes (rails: Apple IAP, pago móvil/Zinli/USDT) → B2B white-label para
   bancos → data agregada anónima opt-in (largo plazo).
8. **Instituciones**: todos los bancos VE + Mercantil Panamá + Banesco +
   Zinli/Ubii/Wally + TodoTicket/CestaTicket + Cashea + Binance.

## Investigación de bancos (sep-2026)

- Ningún banco VE/PA tiene API pública de consumidor (Belvo solo MX/BR/CO).
  Binance sí (llaves read-only, sin geo-bloqueo en VE). Cashea solo API de
  comercios.
- 2FA hostil: Banesco Clave Dinámica, Bancaribe coordenadas, BNC Token, BDV Ami
  Ven.
- BDV SMS banking 2661/2662 (CSC=saldo) — el usuario decidió **no** implementar
  la consulta de saldo por SMS.
- Binance OAuth existe pero solo para partners empresariales (KYB + auditoría).
- Mercantil VE: el login usa una app Angular (`www30.mercantilbanco.com/login`);
  falta el HTML de la página de movimientos con sesión iniciada o capturas para
  completar la receta del portal.

## Roadmap pendiente

| Fase | Alcance | Gate |
|---|---|---|
| Mercantil VE | Receta del portal web con el HTML/capturas del usuario | Captura real de un movimiento |
| Producto | Decidir si `SafeToSpend` resta deudas de préstamos del mes y si Inicio muestra "Te deben" | — |
| Tasas | Feriados movibles (Carnaval, Semana Santa) y reindexar histórico por fecha valor BCV como migración | — |
| iOS (M5) | Bootstrap en la Mac (targets iOS, actuals iosMain, wizard KMP, signing personal team) | Dashboard en iPhone |
| IMAP (M6) | Conector IMAP (TlsSocket NSStream por KTOR-2749, ImapClient common, SourceType.EMAIL, BGAppRefresh) | Compra real → email → transacción |
| CSV (M7) | Parser CSV común (RFC-4180) + UIDocumentPicker + pulido | Regresión ambas plataformas |
| Dispositivo | Correr `connectedDebugAndroidTest`, probar SQLCipher y widgets en un equipo arm64 real | Smoke y migración en verde |
| Tuning | Corpus de SMS/push/email reales del usuario → afinar parsers v1 | — |
| Modo API | KYC + conectores pull por banco, empezando por los de la empresa | — |

## Toolchain (Linux)

- JDK: Temurin 21 en `~/Android/jdk21` (el 26 del sistema NO sirve para AGP).
- `gradle.properties` fija `org.gradle.java.home`. Gradle 8.13 vía wrapper.
- SDK Android en `~/Android/Sdk` (build-tools 34–36, platforms 35–37).
- Build: `./gradlew :shared:testDebugUnitTest :app:assembleDebug`
- APK: `app/build/outputs/apk/debug/app-debug.apk` (debug arm64 + x86_64;
  release solo arm64-v8a).
- Instrumentados: `./gradlew :app:connectedDebugAndroidTest` (sin adb en esta
  máquina).
- Instalar: `adb install -r app-debug.apk` (USB funciona; la depuración
  inalámbrica de Samsung queda zombi con la pantalla bloqueada).

## Gotchas técnicos aprendidos

- Ktor: `expectSuccess = true` es obligatorio (default false → no lanza en 4xx).
- `ConnectTimeoutException` de Ktor vive en `io.ktor.client.network.sockets`.
- Koin 4.1.1: para obtener el Context usar `GlobalContext.get().get<Context>()`.
- `kotlin.system.getTimeMillis()` no es common → helper `nowMillis()` con
  kotlin.time.Clock (@OptIn ExperimentalTime).
- kotlinx-datetime 0.7: `Clock`/`TimeZone.currentSystemDefault()` requieren
  opt-in.
- okio: `String.encodeToByteArray().toByteString()` (el companion `encodeUtf8`
  está deprecado).
- KSP en KMP: `add("kspCommonMainMetadata", libs.room.compiler)` con plugin
  `androidx.room`.
- Smart casts fallan entre módulos → usar `?.let` y variables locales.
- Room 2.8.2 no acepta `SQLiteDriver` y `SupportSQLiteOpenHelper.Factory` a la
  vez; SQLCipher se integra con `SQLCipherDriver` + `setDriver`.
- No cargar `libsqliteJni.so` y `libsqlcipher.so` en el mismo proceso: al
  migrar, el snapshot plano se hace con SQLCipher y passphrase vacía.
- `DataStore` y sus `StateFlow` arrancan vacíos: en widgets y workers hay que
  leer con `dataStore.data.first()`, no con `.value`.
- WORK: `WorkerFactory` que devuelve `null` delega a reflexión; R8 conserva los
  constructores de `ListenableWorker`.
- `git mv` de directorios exige que el padre destino exista.
- KTOR-2749: TLS de ktor-network roto en iOS → el IMAP de M6 usará NSStream +
  CFStream actual.
- material-icons-extended no publica iOS en CMP 1.8 → pinear
  `compose.materialIconsExtended` (resuelve al build multiplataforma 1.7.3).

## Referencias

- Plan completo: `~/.claude/plans/quiero-hacer-un-app-purring-diffie.md`
- Esquema Room: `shared/schemas/dev.tubolsillo.app.core.db.TubolsilloDatabase/12.json`
- Diseño: `DESIGN.md`
- Catálogo de versiones: `gradle/libs.versions.toml`
