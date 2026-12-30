# Bedrock Root Manager

[English](#english) | [Español](#español)

---

<a id="english"></a>

## English

A native Android app (Kotlin + Jetpack Compose) with Root (`su`) access designed to automate, manage, and monitor a **Minecraft Bedrock Vanilla Dedicated Server (Linux x86_64)** running **24/7** on your phone.

### Why Native Root (`chroot`) vs. Termux (`proot`)?

Most Android solutions rely on **Termux + `proot`**, which introduces heavy syscall translation overhead and gets killed easily by Android's battery management. **Bedrock Root Manager** runs directly on the Linux kernel via a native Kotlin/Jetpack Compose app:

- **Zero `proot` Overhead (`chroot` Real):** Uses kernel-level `chroot` (`/data/local/debian_bedrock`) instead of user-space `proot`, giving `Box64` and `bedrock_server` near-native I/O and CPU performance for redstone and farms.
- **24/7 Anti-Kill Protection (`oom_score_adj`):** Sets `-1000` OOM priority via root alongside native `WakeLock` and `WifiLock`, preventing Android's Low Memory Killer (LMK) from terminating the server in the background.
- **No Termux or Web-Panel Bloat:** Everything is managed from a lightweight native Android UI (live `tmux` console, graphical `server.properties` editor, thermal/RAM monitor, and `Playit.gg` tunnel)—no Node.js, Python web servers, or terminal typing required.
- **Safe World Backups (`save hold` / `save resume`):** Pauses world writes via console before archiving from outside the `chroot`, preventing map corruption.

### Requirements

- **Architecture:** **64-bit ARM (`arm64-v8a` / `aarch64`) ONLY.** 32-bit devices (`armeabi-v7a` / `armv7`) are **not supported** because `Box64` and the official `x86_64` Bedrock Dedicated Server require a 64-bit kernel and OS.
- **Root Access:** Rooted Android device (`Magisk`, `KernelSU`, or `APatch`) with `su` binary available.
- **Storage:** At least ~1 GB of free space in `/data` for Debian Bookworm ARM64, `Box64`, `Playit.gg`, and Minecraft Bedrock binaries.

### Architecture & Safety Guardrails

- **Fixed Isolated Environment:** Minimal Debian Bookworm ARM64 `chroot` strictly located at `/data/local/debian_bedrock`.
- **Execution:** Precompiled `Box64` (ARM64) running the official `bedrock_server` (x86_64) inside independent `tmux` sessions (`bedrock` and `playit`).
- **Strict Mount Allowlist:** Only `/proc`, `/sys`, `/dev`, and `/dev/pts` are mounted. Never mounts `/sdcard`, `/storage`, or Android system partitions inside the `chroot`.
- **Safe Unmount & Cleanup:** Before cleaning or deleting `/data/local/debian_bedrock`, the app inspects `/proc/mounts`, stops container processes, unmounts in reverse depth order, and aborts deletion if any mount remains active. Deletion uses hardcoded absolute paths and `--one-file-system` / `find -xdev`.
- **24/7 Stability:**
  - Persistent `ForegroundService` with `PARTIAL_WAKE_LOCK` and `WifiLock`.
  - **OOM Anti-Kill Shield:** Sets `/proc/<pid>/oom_score_adj` to `-1000` on `box64`, `bedrock_server`, `tmux`, and `playit`.
  - **Smart Watchdog:** Automatically restarts the server if it crashes unexpectedly (never when stopped cleanly by the user).
  - **Auto-Start on Boot:** Supports `RECEIVE_BOOT_COMPLETED` controlled by a toggle in the Dashboard.

### Features

1. **Step-by-Step Setup Wizard (5 independent stages with live logs & validation):**
   - Stage 1: Root (`su`) access & free space check in `/data`.
   - Stage 2: Minimal Debian Bookworm ARM64 rootfs download & extraction.
   - Stage 3: `tmux`, `curl`, `unzip`, required libraries, and precompiled ARM64 `Box64` (`box64 --version`).
   - Stage 4: Official ARM64 `Playit.gg` binary download & execution check.
   - Stage 5: Automatic Minecraft Bedrock Dedicated Server download with browser anti-`403` headers, plus **Plan B** manual `.zip` URL fallback.
2. **Dashboard:** Clean shutdown (`stop` via `tmux`), emergency force-kill with confirmation, real-time monitor (`/proc/meminfo`, CPU load, and `/sys/class/thermal/`), local Wi-Fi IP + port, `Playit.gg` toggle (showing claim link & public address), and auto-start on boot switch.
3. **Live Console:** Real-time `tmux` output viewer with auto-scroll, direct slash-free commands, and customizable quick-command chips.
4. **Server Settings (`server.properties`):** Graphical editor for Performance, World/Gameplay, and Network settings with a **Save & Restart Server** button.
5. **Maintenance & Backups:** Safe world backups (`save hold` → host-side `.tar.gz` compression to `/sdcard/Download/BedrockBackups` → `save resume`), automatic daily backups (`WorkManager`), configurable retention limit (default 5), Bedrock updater preserving worlds and configs, and confirmation-gated `chroot` tools.

### Download or Build the APK

- **Direct Debug APK Download:** [`BedrockRootManager-v1.0.0-debug.apk`](https://github.com/Abbyssarion/bedrock-root-manager/raw/main/apk/BedrockRootManager-v1.0.0-debug.apk) (also available in **Releases** and **GitHub Actions** artifacts).
- **Build Locally:**
  ```bash
  ./gradlew testDebugUnitTest assembleDebug
  ```
  The compiled APK is generated at `app/build/outputs/apk/debug/app-debug.apk`.

---

<a id="español"></a>

## Español

Aplicación nativa de Android (Kotlin + Jetpack Compose) con acceso Root (`su`) diseñada para automatizar, gestionar y monitorear un servidor dedicado de **Minecraft Bedrock Vanilla (Linux x86_64)** corriendo **24/7** en el teléfono.

### ¿Por qué Root nativo (`chroot`) frente a Termux (`proot`)?

La mayoría de soluciones en Android dependen de **Termux + `proot`**, lo que añade una fuerte penalización por traducción de llamadas al sistema y facilita que Android mate el proceso por ahorro de batería. **Bedrock Root Manager** corre directamente sobre el kernel Linux desde una app nativa en Kotlin/Jetpack Compose:

- **Rendimiento real sin capa `proot`:** Al usar `chroot` a nivel de kernel (`/data/local/debian_bedrock`) con acceso Root (`su -mm`), el servidor oficial de Minecraft Bedrock (x86_64) emulado con `Box64` evita la penalización de velocidad de `proot`, reduciendo el lag en granjas, redstone y generación de chunks.
- **Estabilidad 24/7 contra cierres de Android (`oom_score_adj`):** Ajusta la prioridad del kernel a `-1000` en los procesos críticos y mantiene activos `WakeLock` y `WifiLock` desde un servicio nativo para que el Low Memory Killer (LMK) de Android no cierre el servidor al apagar la pantalla.
- **Sin Termux ni paneles web pesados:** Todo se administra desde una interfaz nativa ligera en Android (consola `tmux` en vivo, editor gráfico de `server.properties`, monitor térmico/RAM y túnel `Playit.gg`), sin Node.js, servidores web en Python ni comandos manuales en terminal.
- **Respaldos seguros (`save hold` / `save resume`):** Pausa las escrituras del mundo desde la consola antes de comprimirlo desde fuera del `chroot`, evitando corrupción del mapa.

### Requisitos

- **Arquitectura:** **Exclusivamente dispositivos ARM de 64 bits (`arm64-v8a` / `aarch64`).** No es compatible con sistemas de 32 bits (`armv7` / `armeabi-v7a`), ya que tanto `Box64` como el servidor oficial de Bedrock (`x86_64`) requieren un kernel y ROM de 64 bits.
- **Acceso Root:** Teléfono rooteado (`Magisk`, `KernelSU` o `APatch`).
- **Almacenamiento:** Al menos ~1 GB libre en almacenamiento interno (`/data`).

### Arquitectura y Guardrails de Seguridad

- **Entorno aislado fijo:** `chroot` Debian Bookworm ARM64 mínimo estrictamente en `/data/local/debian_bedrock`.
- **Ejecución:** `Box64` (ARM64 precompilado) ejecutando el binario oficial `bedrock_server` (x86_64) dentro de sesiones independientes de `tmux` (`bedrock` y `playit`).
- **Montajes estrictos:** Solo se montan `/proc`, `/sys`, `/dev` y `/dev/pts`. Nunca se montan `/sdcard`, `/storage` ni particiones del sistema Android dentro del `chroot`.
- **Desmontaje y limpieza seguros:** Antes de limpiar o eliminar `/data/local/debian_bedrock`, se consulta `/proc/mounts`, se detienen procesos del contenedor, se desmonta en orden inverso (más profundos primero) y se aborta el borrado si queda algún montaje activo. El borrado usa ruta absoluta fija y `--one-file-system` / `find -xdev`.
- **Estabilidad 24/7:**
  - `ForegroundService` persistente con `PARTIAL_WAKE_LOCK` y `WifiLock`.
  - **Escudo anti-cierre OOM:** ajusta `/proc/<pid>/oom_score_adj` a `-1000` en `box64`, `bedrock_server`, `tmux` y `playit`.
  - **Watchdog inteligente:** reinicia automáticamente si el servidor cae de forma inesperada (nunca si el usuario ejecutó un apagado limpio).
  - **Arranque automático:** soporte `RECEIVE_BOOT_COMPLETED` controlado desde un interruptor en el Panel Principal.

### Funcionalidades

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

### Descargar o Compilar el APK

- **Descarga directa del APK compilado:** [`BedrockRootManager-v1.0.0-debug.apk`](https://github.com/Abbyssarion/bedrock-root-manager/raw/main/apk/BedrockRootManager-v1.0.0-debug.apk) (también disponible en **Releases** y en los artefactos de **GitHub Actions**).
- **Compilar localmente:**
  ```bash
  ./gradlew testDebugUnitTest assembleDebug
  ```
  El APK generado quedará en `app/build/outputs/apk/debug/app-debug.apk`.
