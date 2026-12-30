# Bedrock Root Manager

Aplicación nativa de Android (Kotlin + Jetpack Compose) con acceso Root (`su`) diseñada para automatizar, gestionar y monitorear un servidor dedicado de **Minecraft Bedrock Vanilla (Linux x86_64)** corriendo **24/7** en el teléfono.

## Why Native Root (`chroot`) vs. Termux (`proot`)? / ¿Por qué Root nativo frente a Termux?

Most Android solutions rely on **Termux + `proot`**, which introduces heavy syscall translation overhead and gets killed easily by Android's battery management. **Bedrock Root Manager** runs directly on the Linux kernel via a native Kotlin/Jetpack Compose app:

- **Zero `proot` Overhead (`chroot` Real):** Uses kernel-level `chroot` (`/data/local/debian_bedrock`) instead of user-space `proot`, giving `Box64` and `bedrock_server` near-native I/O and CPU performance for redstone and farms.
- **24/7 Anti-Kill Protection (`oom_score_adj`):** Sets `-1000` OOM priority via root alongside native `WakeLock` and `WifiLock`, preventing Android's Low Memory Killer (LMK) from terminating the server in the background.
- **No Termux or Web-Panel Bloat:** Everything is managed from a lightweight native Android UI (live `tmux` console, graphical `server.properties` editor, thermal/RAM monitor, and `Playit.gg` tunnel)—no Node.js, Python web servers, or terminal typing required.
- **Safe World Backups (`save hold` / `save resume`):** Pauses world writes via console before archiving from outside the `chroot`, preventing map corruption.

### Ventajas frente a métodos tradicionales en Termux (Español)

- **Rendimiento real sin capa `proot`:** Al usar `chroot` con acceso Root (`su -mm`), el servidor oficial de Minecraft Bedrock (x86_64) emulado con `Box64` evita la penalización de velocidad de `proot`, reduciendo el lag en granjas y generación de chunks.
- **Estabilidad 24/7 contra cierres de Android:** Ajusta la prioridad del kernel (`oom_score_adj = -1000`) y mantiene activos `WakeLock` y `WifiLock` desde un servicio nativo para que el sistema no cierre el servidor al apagar la pantalla.
- **Todo gráfico y automatizado:** Configura Debian ARM64, Box64, Playit.gg y la última versión oficial de Bedrock paso a paso sin escribir comandos en terminal.

## Arquitectura y Guardrails de Seguridad

- **Entorno aislado fijo:** `chroot` Debian Bookworm ARM64 mínimo estrictamente en `/data/local/debian_bedrock`.
- **Ejecución:** `Box64` (ARM64 precompilado) ejecutando el binario oficial `bedrock_server` (x86_64) dentro de sesiones independientes de `tmux` (`bedrock` y `playit`).
- **Montajes estrictos:** Solo se montan `/proc`, `/sys`, `/dev` y `/dev/pts`. Nunca se montan `/sdcard`, `/storage` ni particiones del sistema Android dentro del `chroot`.
- **Desmontaje y limpieza seguros:** Antes de limpiar o eliminar `/data/local/debian_bedrock`, se consulta `/proc/mounts`, se detienen procesos del contenedor, se desmonta en orden inverso (más profundos primero) y se aborta el borrado si queda algún montaje activo. El borrado usa ruta absoluta fija y `--one-file-system` / `find -xdev`.
- **Estabilidad 24/7:**
  - `ForegroundService` persistente con `WakeLock` y `WifiLock`.
  - **Escudo anti-cierre OOM:** ajusta `/proc/<pid>/oom_score_adj` a `-1000` en `box64`, `bedrock_server`, `tmux` y `playit`.
  - **Watchdog inteligente:** reinicia automáticamente si el servidor cae de forma inesperada (pero nunca si el usuario ejecutó un apagado limpio).
  - **Arranque automático:** soporte `RECEIVE_BOOT_COMPLETED` controlado desde el Panel Principal.

## Funcionalidades

1. **Asistente de Configuración (5 etapas independientes con validación y logs en vivo):**
   - Etapa 1: Validación de Root (`su`) y espacio libre en `/data`.
   - Etapa 2: Descarga y extracción de Debian Bookworm ARM64 mínimo.
   - Etapa 3: Instalación de `tmux`, `curl`, `unzip`, librerías requeridas y `Box64` ARM64 (`box64 --version`).
   - Etapa 4: Descarga y validación del binario ARM64 oficial de `Playit.gg`.
   - Etapa 5: Descarga automática de Minecraft Bedrock Dedicated Server con cabeceras de navegador real anti-bloqueo `403`, más **Plan B** con enlace manual `.zip`.
2. **Panel Principal:** Apagado limpio (`stop` en `tmux`), cierre forzado de emergencia con confirmación, monitor en tiempo real (`/proc/meminfo`, CPU y `/sys/class/thermal/`), IP Wi-Fi local + puerto, interruptor de `Playit.gg` (con *claim link* y dirección pública) y arranque automático.
3. **Consola en Vivo:** Salida de `tmux` en tiempo real con auto-scroll, comandos directos sin `/` y botones rápidos personalizables.
4. **Ajustes (`server.properties`):** Editor visual para Rendimiento, Mundo/Juego y Red con botón **Guardar y reiniciar servidor**.
5. **Mantenimiento y Respaldos:** Respaldos seguros (`save hold` → compresión `.tar.gz` desde fuera del `chroot` hacia `/sdcard/Download/BedrockBackups` → `save resume`), respaldo automático diario (`WorkManager`), retención automática configurable (por defecto 5), actualizador de Bedrock sin sobrescribir mundos ni configuraciones y herramientas de chroot con confirmación explícita.

## Descargar o Compilar el APK

- **Descargar APK compilado:** Disponible en la sección **Releases** de este repositorio (`app-debug.apk` / `BedrockRootManager-v1.0.0-debug.apk`) y en los artefactos de **GitHub Actions**.
- **Compilar localmente:**
  ```bash
  ./gradlew testDebugUnitTest assembleDebug
  ```
  El APK generado quedará en `app/build/outputs/apk/debug/app-debug.apk`.
