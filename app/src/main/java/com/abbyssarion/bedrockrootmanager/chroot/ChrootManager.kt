package com.abbyssarion.bedrockrootmanager.chroot

import com.abbyssarion.bedrockrootmanager.core.ChrootConstants
import com.abbyssarion.bedrockrootmanager.core.ChrootSafetyGuard
import com.abbyssarion.bedrockrootmanager.core.RootShell
import kotlinx.coroutines.delay

/**
 * Gestor del entorno chroot en /data/local/debian_bedrock con guardrails de seguridad:
 * - Solo monta /proc, /sys, /dev y /dev/pts.
 * - Siempre consulta /proc/mounts antes de desmontar o borrar.
 * - Usa --one-file-system / -xdev y rutas absolutas hardcodeadas en operaciones destructivas.
 */
object ChrootManager {

    suspend fun readProcMounts(): String {
        val result = RootShell.exec("cat /proc/mounts", timeoutMs = 10_000L)
        if (!result.isSuccess) {
            throw IllegalStateException("No se pudo leer /proc/mounts: ${result.combinedOutput}")
        }
        return result.stdout
    }

    suspend fun getActiveMounts(): List<String> {
        return ChrootSafetyGuard.parseActiveChrootMounts(readProcMounts())
    }

    /**
     * Verifica la existencia del entorno chroot SIEMPRE mediante `su -c "[ -d /data/local/debian_bedrock/bin ]"`
     * (nunca con File.exists() sin privilegios) con reintento automático si Magisk tarda en responder
     * al arrancar el sistema.
     */
    suspend fun isChrootInstalledViaSu(
        maxAttempts: Int = 5,
        retryDelayMs: Long = 1500L,
        retryIfMissing: Boolean = false
    ): Boolean {
        val checkCmd = "[ -d ${ChrootConstants.CHROOT_DIR}/bin ]"
        val attempts = maxAttempts.coerceAtLeast(1)

        repeat(attempts) { attempt ->
            val rootReady = RootShell.requestInitialRootAccess()
            if (rootReady) {
                val res = RootShell.execDirectSuCommand(checkCmd, timeoutMs = 15_000L)
                if (res.isSuccess) {
                    return true
                }
                if (!retryIfMissing) {
                    return false
                }
            }
            if (attempt < attempts - 1) {
                delay(retryDelayMs)
            }
        }
        return false
    }

    suspend fun isDebianInstalled(
        maxAttempts: Int = 3,
        retryIfMissing: Boolean = false
    ): Boolean {
        if (!isChrootInstalledViaSu(maxAttempts = maxAttempts, retryIfMissing = retryIfMissing)) {
            return false
        }
        val dir = ChrootConstants.CHROOT_DIR
        val res = RootShell.execDirectSuCommand(
            "[ -d $dir/bin ] && [ -x $dir/bin/sh ] && [ -x $dir/usr/bin/apt ]",
            timeoutMs = 15_000L
        )
        return res.isSuccess
    }

    suspend fun isBox64AndTmuxInstalled(): Boolean {
        val dir = ChrootConstants.CHROOT_DIR
        val res = RootShell.exec("test -x $dir/usr/bin/tmux && (test -x $dir/usr/local/bin/box64 || test -x $dir/usr/bin/box64)")
        return res.isSuccess
    }

    suspend fun isPlayitInstalled(): Boolean {
        val res = RootShell.exec("test -x ${ChrootConstants.HOST_PLAYIT_BIN}")
        return res.isSuccess
    }

    suspend fun isZeroTierInstalled(): Boolean {
        val res = RootShell.exec("test -x ${ChrootConstants.HOST_ZEROTIER_DAEMON}")
        return res.isSuccess
    }

    suspend fun isBedrockInstalled(): Boolean {
        val res = RootShell.exec("test -x ${ChrootConstants.HOST_SERVER_BINARY}")
        return res.isSuccess
    }

    /**
     * Monta de forma idempotente únicamente /proc, /sys, /dev y /dev/pts dentro del chroot.
     */
    suspend fun ensureMounted(onLog: ((String) -> Unit)? = null): Result<Unit> {
        return try {
            val chrootDir = ChrootConstants.CHROOT_DIR
            ChrootSafetyGuard.validateExactChrootDir(chrootDir)

            if (!isChrootInstalledViaSu(maxAttempts = 4, retryDelayMs = 1500L, retryIfMissing = false)) {
                return Result.failure(
                    IllegalStateException("El entorno Debian ARM64 no está instalado en $chrootDir")
                )
            }

            // Garantizar directorios base y permisos de /tmp y DNS
            RootShell.exec(
                "mkdir -p ${ChrootConstants.MOUNT_PROC} ${ChrootConstants.MOUNT_SYS} " +
                    "${ChrootConstants.MOUNT_DEV} ${ChrootConstants.MOUNT_DEV_PTS} " +
                    "$chrootDir/tmp ${ChrootConstants.HOST_SERVER_DIR} && " +
                    "chmod 1777 $chrootDir/tmp"
            )

            val activeMounts = getActiveMounts().toSet()

            // 1. /proc
            mountIfNeeded(
                activeMounts = activeMounts,
                source = "proc",
                target = ChrootConstants.MOUNT_PROC,
                mountCmd = "mount -t proc proc ${ChrootConstants.MOUNT_PROC}",
                onLog = onLog
            )

            // 2. /sys
            mountIfNeeded(
                activeMounts = activeMounts,
                source = "sysfs",
                target = ChrootConstants.MOUNT_SYS,
                mountCmd = "mount -t sysfs sysfs ${ChrootConstants.MOUNT_SYS}",
                onLog = onLog
            )

            // 3. /dev
            mountIfNeeded(
                activeMounts = activeMounts,
                source = "/dev",
                target = ChrootConstants.MOUNT_DEV,
                mountCmd = "mount --bind /dev ${ChrootConstants.MOUNT_DEV}",
                onLog = onLog
            )

            // 4. /dev/pts (necesario para tmux y PTYs)
            mountIfNeeded(
                activeMounts = activeMounts,
                source = "/dev/pts",
                target = ChrootConstants.MOUNT_DEV_PTS,
                mountCmd = "mount --bind /dev/pts ${ChrootConstants.MOUNT_DEV_PTS} || " +
                    "mount -t devpts -o rw,nosuid,noexec,relatime,gid=5,mode=620,ptmxmode=0666 devpts ${ChrootConstants.MOUNT_DEV_PTS}",
                onLog = onLog
            )

            // Asegurar resolución DNS y hosts dentro del chroot
            ensureChrootNetworkConfig()

            Result.success(Unit)
        } catch (e: Exception) {
            onLog?.invoke("Error montando chroot: ${e.message}")
            Result.failure(e)
        }
    }

    private suspend fun mountIfNeeded(
        activeMounts: Set<String>,
        source: String,
        target: String,
        mountCmd: String,
        onLog: ((String) -> Unit)?
    ) {
        ChrootSafetyGuard.validateMountSpec(source, target)
        if (target in activeMounts) {
            return
        }
        onLog?.invoke("Montando $target...")
        val res = RootShell.exec(mountCmd, timeoutMs = 15_000L)
        if (!res.isSuccess) {
            throw IllegalStateException("Fallo al montar $target: ${res.combinedOutput}")
        }
    }

    /**
     * Configura DNS, /etc/hosts y grupo aid_inet (GID 3003) para compatibilidad de red
     * y apt en kernels Android con CONFIG_ANDROID_PARANOID_NETWORK.
     */
    suspend fun ensureChrootNetworkConfig() {
        val dir = ChrootConstants.CHROOT_DIR
        val script = """
            mkdir -p $dir/etc/apt/apt.conf.d
            cat <<'EOF' > $dir/etc/resolv.conf
nameserver 8.8.8.8
nameserver 1.1.1.1
EOF
            if ! grep -q "127.0.0.1" $dir/etc/hosts 2>/dev/null; then
                printf "127.0.0.1 localhost\n::1 localhost\n" > $dir/etc/hosts
            fi
            cat <<'EOF' > $dir/etc/apt/apt.conf.d/99android-chroot
APT::Sandbox::User "root";
Acquire::ForceIPv4 "true";
EOF
            if [ -f $dir/etc/group ] && ! grep -q ":3003:" $dir/etc/group; then
                echo "aid_inet:x:3003:root,_apt" >> $dir/etc/group
            fi
        """.trimIndent()
        RootShell.exec(script, timeoutMs = 15_000L)
    }

    /**
     * Detiene sesiones de tmux y cualquier proceso cuya raíz (/proc/<pid>/root) apunte al chroot.
     */
    suspend fun stopAllChrootProcesses(onLog: ((String) -> Unit)? = null) {
        val chrootDir = ChrootConstants.CHROOT_DIR
        onLog?.invoke("Deteniendo procesos activos dentro del chroot...")

        // Intentar cerrar sesiones tmux limpiamente si el chroot sigue accesible
        if (isDebianInstalled()) {
            RootShell.execChroot(
                "tmux -S ${ChrootConstants.TMUX_SOCKET} kill-server 2>/dev/null || true",
                timeoutMs = 10_000L
            )
        }

        // Terminar procesos cuyo /proc/<pid>/root apunte al chroot (SIGTERM -> SIGKILL)
        val killScript = """
            for p in /proc/[0-9]*; do
                pid=${'$'}{p#/proc/}
                rootlink=${'$'}(readlink "${'$'}p/root" 2>/dev/null || true)
                case "${'$'}rootlink" in
                    $chrootDir|$chrootDir/*)
                        kill -TERM "${'$'}pid" 2>/dev/null || true
                        ;;
                esac
            done
            sleep 1
            for p in /proc/[0-9]*; do
                pid=${'$'}{p#/proc/}
                rootlink=${'$'}(readlink "${'$'}p/root" 2>/dev/null || true)
                case "${'$'}rootlink" in
                    $chrootDir|$chrootDir/*)
                        kill -KILL "${'$'}pid" 2>/dev/null || true
                        ;;
                esac
            done
        """.trimIndent()
        RootShell.exec(killScript, timeoutMs = 15_000L)
    }

    /**
     * Verifica /proc/mounts y desmonta de forma segura todos los puntos activos
     * en orden inverso (más profundos primero). Falla si algún punto sigue montado.
     */
    suspend fun safeUnmountAll(onLog: ((String) -> Unit)? = null): Result<Unit> {
        return try {
            stopAllChrootProcesses(onLog)

            repeat(3) { attempt ->
                val mounts = getActiveMounts()
                if (mounts.isEmpty()) {
                    onLog?.invoke("Todos los puntos de montaje del chroot están desmontados.")
                    return Result.success(Unit)
                }

                onLog?.invoke("Desmontando ${mounts.size} punto(s) (intento ${attempt + 1}/3)...")
                for (mountPoint in mounts) {
                    val quoted = ChrootSafetyGuard.shellQuote(mountPoint)
                    val res = RootShell.exec("umount $quoted", timeoutMs = 15_000L)
                    if (!res.isSuccess) {
                        onLog?.invoke("Aviso al desmontar $mountPoint: ${res.combinedOutput}")
                    } else {
                        onLog?.invoke("Desmontado: $mountPoint")
                    }
                }
                delay(500L)
            }

            val remaining = getActiveMounts()
            if (remaining.isNotEmpty()) {
                val msg = "No se pudieron desmontar de forma segura: ${remaining.joinToString(", ")}"
                onLog?.invoke(msg)
                return Result.failure(IllegalStateException(msg))
            }

            Result.success(Unit)
        } catch (e: Exception) {
            onLog?.invoke("Error en desmontaje seguro: ${e.message}")
            Result.failure(e)
        }
    }

    /**
     * Elimina de forma segura ÚNICAMENTE /data/local/debian_bedrock tras comprobar /proc/mounts
     * y utilizando --one-file-system (o find -xdev como alternativa compatible con toybox).
     */
    suspend fun safeDeleteChroot(onLog: ((String) -> Unit)? = null): Result<Unit> {
        return try {
            val chrootDir = ChrootConstants.CHROOT_DIR
            ChrootSafetyGuard.validateExactChrootDir(chrootDir)

            // Paso 1: desmontar todo primero
            val unmountRes = safeUnmountAll(onLog)
            if (unmountRes.isFailure) {
                return Result.failure(
                    IllegalStateException(
                        "Borrado cancelado por seguridad: ${unmountRes.exceptionOrNull()?.message}"
                    )
                )
            }

            // Paso 2: doble verificación directa sobre /proc/mounts
            val procMounts = readProcMounts()
            ChrootSafetyGuard.assertSafeToDelete(chrootDir, procMounts)

            // Verificar si el directorio existe
            val exists = RootShell.exec("test -e $chrootDir")
            if (!exists.isSuccess) {
                onLog?.invoke("$chrootDir ya no existe.")
                return Result.success(Unit)
            }

            onLog?.invoke("Eliminando $chrootDir de forma segura (--one-file-system / -xdev)...")
            val deleteScript = """
                set -e
                if rm --one-file-system -rf $chrootDir 2>/dev/null; then
                    exit 0
                fi
                find $chrootDir -xdev -depth -delete
                rmdir $chrootDir 2>/dev/null || true
            """.trimIndent()

            val delRes = RootShell.exec(deleteScript, timeoutMs = 120_000L)
            if (!delRes.isSuccess) {
                return Result.failure(
                    IllegalStateException("Error eliminando $chrootDir: ${delRes.combinedOutput}")
                )
            }

            val stillExists = RootShell.exec("test -e $chrootDir")
            if (stillExists.isSuccess) {
                return Result.failure(
                    IllegalStateException("No se pudo eliminar completamente $chrootDir")
                )
            }

            onLog?.invoke("Entorno $chrootDir eliminado correctamente.")
            Result.success(Unit)
        } catch (e: Exception) {
            onLog?.invoke("Operación abortada: ${e.message}")
            Result.failure(e)
        }
    }
}
