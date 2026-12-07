# TuBolsillo

Tu dinero, claro y en orden. App **Kotlin Multiplatform + Compose** para llevar
las finanzas personales en Venezuela: bancos (Banesco, Bancaribe, BNC, BDV,
Mercantil…), Binance y Cashea, todo **en el teléfono**: no hay backend y ningún
dato financiero sale del dispositivo.

## Qué hace

- **Captura automática**: lee las notificaciones bancarias y consulta los
  portales de los bancos con las credenciales guardadas y cifradas. Sin
  permisos de SMS: la app solo pide INTERNET y notificaciones.
- **Binance**: saldos, depósitos, retiros, P2P y Binance Pay con llaves de solo
  lectura.
- **Tasas**: BCV (dólar y euro) y USDT P2P, con snapshot para no perder el
  histórico cuando el banco central no publica. Si una fuente falla, usa las
  demás y marca la tasa guardada como desactualizada. Muestra la **brecha
  cambiaria** con variación a 7 y 30 días y un gráfico de 30 días.
- **Plan del mes**: ingresos y gastos estimados por fecha, enfrentados a lo real,
  con alertas cuando un presupuesto llega al 75 % y cuando se supera.
- **Cashea**: compras a plazos con cuotas, pago de cuotas y detección de pagos
  posibles. La compra se registra como gasto único (devengo) y cada cuota es una
  transferencia.
- **Préstamos personales**: lo que prestaste y lo que debes, con cobros y pagos
  parciales, y sin contarlos como gasto o ingreso.
- **Metas de ahorro** y **transferencias** entre cuentas propias.
- **Widgets**: tasas con brecha, disponible para gastar y alta rápida de gasto.
- **Estadísticas**: tendencia del saldo y estructura del gasto.
- **IA on-device**: Gemini Nano (AICore) para interpretar capturas, descartar
  ruido, sugerir categorías y redactar el resumen del mes. Si el teléfono no
  tiene Nano, se importa un modelo `.task` (LiteRT/MediaPipe) — la app
  recomienda cuál según la RAM.
- **Búsqueda en lenguaje natural**: "¿cuánto gasté en farmacia en septiembre?"
  El modelo solo produce el filtro; la consulta la hace la app.
- **Mapeo de CSV con IA**: un estado de cuenta de un banco desconocido se mapea
  solo (el usuario revisa antes de importar).
- **Actualizaciones fuera de la Play Store**: la app lee la última release de
  este repo y abre el navegador para descargar el APK (no descarga ni instala
  por su cuenta, para no parecer un dropper ante Play Protect).

## Estructura

```
app/     UI Android delgada (MainActivity, servicios, WebView de portales, AICore)
shared/  Todo lo demás: dominio, Room, repos, parsers, UI Compose común y tests
iosApp/  Envoltorio de iOS
```

## Compilar

Requiere JDK 21 y el Android SDK (compileSdk 35).

```bash
./gradlew :shared:testDebugUnitTest     # unit tests + migraciones (JVM)
./gradlew :app:assembleRelease          # APK arm64-v8a firmado
```

En local el release se firma con la clave de debug. En CI se pasa el keystore
por variables de entorno (`TUBOLSILLO_KEYSTORE`, `TUBOLSILLO_KEYSTORE_PASSWORD`,
`TUBOLSILLO_KEY_ALIAS`, `TUBOLSILLO_KEY_PASSWORD`) — **tiene que ser el mismo
keystore**, o Android rechaza la actualización por firma distinta.

## Publicar una versión

```bash
git tag v0.2.0
git push origin v0.2.0
```

El workflow `.github/workflows/release.yml` corre los tests, compila el APK con
`versionName` del tag y `versionCode` del número de ejecución, y lo publica en
GitHub Releases. Las instalaciones existentes lo ven en **Menú → Aplicación**.

## Tests

- Unitarios de dominio y parsers (Kotlin common, sin emulador).
- Migraciones de Room 1→12 sobre SQLite en memoria y sobre SQLCipher.
- `MockEngine` de Ktor para las APIs de Binance y de GitHub Releases.
- Smoke tests instrumentados (alta, transferencia, deshacer, préstamos,
  navegación y migración): solo corren con un dispositivo o emulador conectado;
  el debug compila para arm64 y x86_64.

```bash
./gradlew :shared:testDebugUnitTest          # JVM
./gradlew :app:connectedDebugAndroidTest     # necesita adb
```

## Privacidad

Las llaves de API, las credenciales de los portales y la base de datos viven en
almacenamiento cifrado/bajo el sandbox de la app. La base usa **SQLCipher** con
una clave de 32 bytes envuelta con el Keystore de Android; la migración desde una
base sin cifrar valida todo antes de reemplazar el archivo y, si falla, sigue sin
cifrar sin perder datos. No hay servidores propios ni telemetría.
