package com.abbyssarion.bedrockrootmanager.installer

import android.content.Context
import android.os.StatFs
import com.abbyssarion.bedrockrootmanager.chroot.ChrootManager
import com.abbyssarion.bedrockrootmanager.core.ChrootConstants
import com.abbyssarion.bedrockrootmanager.core.ChrootSafetyGuard
import com.abbyssarion.bedrockrootmanager.core.RootShell
import com.abbyssarion.bedrockrootmanager.server.ZeroTierController
import java.io.File

enum class WizardStepId(
    val number: Int,
    val title: String,
    val description: String
) {
    ROOT_AND_SPACE(
        1,
        "Validación de Root y Espacio",
        "Comprueba acceso su (uid=0), arquitectura ARM64 y espacio libre mínimo en /data."
    ),
    DEBIAN_ROOTFS(
        2,
        "Debian Bookworm ARM64 mínimo",
        "Descarga y extrae el entorno aislado en /data/local/debian_bedrock y valida /bin/sh y apt."
    ),
    BOX64_AND_TMUX(
        3,
        "Dependencias (Box64, tmux y ZeroTier)",
        "Instala tmux, curl, unzip, librerías base, Box64 ARM64 y ZeroTier One; valida box64 --version."
    ),
    PLAYIT_TUNNEL(
        4,
        "Túnel (Playit.gg)",
        "Descarga el binario standalone oficial Playit.gg v0.15.26 ARM64 (sin systemd) en /usr/local/bin/playit y verifica su ejecución."
    ),
    BEDROCK_SERVER(
        5,
        "Minecraft Bedrock Dedicated Server",
        "Descarga el servidor oficial Linux con cabeceras de navegador (o enlace manual .zip) y valida bedrock_server."
    )
}

enum class StepStatus {
    PENDING,
    RUNNING,
    SUCCESS,
    ERROR
}

data class WizardStepState(
    val id: WizardStepId,
    val status: StepStatus = StepStatus.PENDING,
    val logs: List<String> = emptyList(),
    val summary: String = ""
)

/**
 * Motor de instalación en 5 etapas independientes, con logs en vivo y validación real en cada paso.
 */
object SetupWizardManager {

    /**
     * Comprueba en el sistema real qué etapas ya están instaladas y funcionales usando `su`.
     * Devuelve `null` si Magisk/KernelSU aún no responde tras los reintentos, para evitar
     * sobrescribir erróneamente un entorno ya instalado tras un reinicio.
     */
    suspend fun detectInstalledSteps(expectInstalled: Boolean = false): Map<WizardStepId, Boolean>? {
        val attempts = if (expectInstalled) 5 else 2
        val hasRoot = RootShell.waitForRootAccess(maxAttempts = attempts, retryDelayMs = 1500L)
        if (!hasRoot) {
            return null
        }
        val step2 = ChrootManager.isDebianInstalled(
            maxAttempts = attempts,
            retryIfMissing = expectInstalled
        )
        val freeBytes = getDataFreeSpaceBytes()
        val step1 = freeBytes >= ChrootConstants.MIN_FREE_SPACE_BYTES || step2
        val step3 = step2 && ChrootManager.isBox64AndTmuxInstalled()
        val step4 = step2 && ChrootManager.isPlayitInstalled()
        val step5 = step2 && ChrootManager.isBedrockInstalled()

        return mapOf(
            WizardStepId.ROOT_AND_SPACE to step1,
            WizardStepId.DEBIAN_ROOTFS to step2,
            WizardStepId.BOX64_AND_TMUX to step3,
            WizardStepId.PLAYIT_TUNNEL to step4,
            WizardStepId.BEDROCK_SERVER to step5
        )
    }

    fun getDataFreeSpaceBytes(): Long {
        return try {
            val stat = StatFs("/data")
            stat.availableBytes
        } catch (_: Exception) {
            0L
        }
    }

    /**
     * Etapa 1: Valida acceso su, arquitectura ARM64 y espacio libre en /data.
     */
    suspend fun runStep1RootAndSpace(onLog: (String) -> Unit): Result<String> {
        onLog("Verificando acceso Root (su)...")
        RootShell.resetCachedSuCommand()
        val idRes = RootShell.exec("id", timeoutMs = 15_000L)
        if (!idRes.isSuccess || !idRes.stdout.contains("uid=0")) {
            val msg = "Acceso Root denegado o no disponible. Salida: ${idRes.combinedOutput}"
            onLog(msg)
            return Result.failure(IllegalStateException(msg))
        }
        onLog("Root confirmado: ${idRes.stdout.trim()}")

        val archRes = RootShell.exec("uname -m", timeoutMs = 10_000L)
        val arch = archRes.stdout.trim().ifEmpty { "desconocida" }
        onLog("Arquitectura del kernel: $arch")
        if (!arch.contains("aarch64") && !arch.contains("arm64")) {
            onLog("Advertencia: se recomienda dispositivo ARM64 (aarch64). Detectado: $arch")
        }

        val freeBytes = getDataFreeSpaceBytes()
        val freeGb = freeBytes / (1024.0 * 1024.0 * 1024.0)
        val dfRes = RootShell.exec("df -h /data | tail -n 1", timeoutMs = 10_000L)
        if (dfRes.isSuccess && dfRes.stdout.isNotBlank()) {
            onLog("df /data -> ${dfRes.stdout.trim()}")
        }
        onLog(String.format("Espacio disponible en /data: %.2f GB", freeGb))

        if (freeBytes < ChrootConstants.MIN_FREE_SPACE_BYTES) {
            val msg = String.format(
                "Espacio insuficiente en /data (%.2f GB libres; se requieren al menos 1.50 GB).",
                freeGb
            )
            onLog(msg)
            return Result.failure(IllegalStateException(msg))
        }

        val summary = String.format("Root OK (%s) · %.2f GB libres en /data", arch, freeGb)
        onLog("Validación completada: $summary")
        return Result.success(summary)
    }

    /**
     * Etapa 2: Descarga y extrae Debian Bookworm ARM64 mínimo en /data/local/debian_bedrock.
     */
    suspend fun runStep2DebianRootfs(context: Context, onLog: (String) -> Unit): Result<String> {
        val chrootDir = ChrootConstants.CHROOT_DIR
        ChrootSafetyGuard.validateExactChrootDir(chrootDir)

        // Si había montajes previos activos, desmontar con seguridad antes de tocar el directorio
        val activeMounts = ChrootManager.getActiveMounts()
        if (activeMounts.isNotEmpty()) {
            onLog("Se detectaron montajes activos previos; desmontando de forma segura...")
            val unmountRes = ChrootManager.safeUnmountAll(onLog)
            if (unmountRes.isFailure) {
                return Result.failure(
                    unmountRes.exceptionOrNull()
                        ?: IllegalStateException("No se pudieron desmontar los montajes previos")
                )
            }
        }

        val cacheTar = File(context.cacheDir, "debian-bookworm-arm64-rootfs.tar.gz")
        onLog("Descargando rootfs mínimo Debian Bookworm ARM64...")
        var downloadRes = BedrockDownloader.downloadFile(
            url = ChrootConstants.DEBIAN_BOOKWORM_ARM64_PRIMARY_URL,
            destination = cacheTar,
            useBrowserHeaders = false,
            verifyZipMagic = false,
            onLog = onLog
        )

        if (downloadRes.isFailure) {
            onLog("Fallo en espejo principal (${downloadRes.exceptionOrNull()?.message}). Probando espejo de respaldo...")
            downloadRes = BedrockDownloader.downloadFile(
                url = ChrootConstants.DEBIAN_BOOKWORM_ARM64_FALLBACK_URL,
                destination = cacheTar,
                useBrowserHeaders = false,
                verifyZipMagic = false,
                onLog = onLog
            )
        }

        if (downloadRes.isFailure) {
            return Result.failure(
                downloadRes.exceptionOrNull() ?: IllegalStateException("Error descargando Debian ARM64")
            )
        }

        try {
            onLog("Preparando directorio fijo $chrootDir...")
            val quotedTar = ChrootSafetyGuard.shellQuote(cacheTar.absolutePath)
            val extractCmd = """
                set -e
                mkdir -p $chrootDir
                chmod 755 $chrootDir
                tar -xzpf $quotedTar -C $chrootDir
                mkdir -p $chrootDir/proc $chrootDir/sys $chrootDir/dev $chrootDir/dev/pts $chrootDir/tmp ${ChrootConstants.HOST_SERVER_DIR}
                chmod 1777 $chrootDir/tmp
            """.trimIndent()

            onLog("Extrayendo rootfs en $chrootDir (conservando permisos y enlaces simbólicos)...")
            val extractRes = RootShell.execStreaming(extractCmd, timeoutMs = 300_000L, onLine = onLog)
            if (!extractRes.isSuccess) {
                return Result.failure(
                    IllegalStateException("Error al extraer Debian rootfs (código ${extractRes.exitCode})")
                )
            }
        } finally {
            cacheTar.delete()
        }

        onLog("Configurando DNS (/etc/resolv.conf), /etc/hosts y compatibilidad apt en chroot Android...")
        ChrootManager.ensureChrootNetworkConfig()

        // Validación real de /bin/sh, apt y ejecución dentro del chroot
        onLog("Validando binarios base (/bin/sh y /usr/bin/apt)...")
        val binCheck = RootShell.exec("test -x $chrootDir/bin/sh && test -x $chrootDir/usr/bin/apt")
        if (!binCheck.isSuccess) {
            return Result.failure(
                IllegalStateException("Validación fallida: faltan /bin/sh o /usr/bin/apt en $chrootDir")
            )
        }

        val verRes = RootShell.execChroot("cat /etc/debian_version", timeoutMs = 15_000L)
        if (!verRes.isSuccess || verRes.stdout.isBlank()) {
            return Result.failure(
                IllegalStateException("El entorno chroot no respondió correctamente: ${verRes.combinedOutput}")
            )
        }

        val debianVer = verRes.stdout.trim()
        val summary = "Debian $debianVer ARM64 verificado en $chrootDir"
        onLog("OK: $summary")
        return Result.success(summary)
    }

    /**
     * Etapa 3: Instala tmux, curl, unzip, librerías requeridas y Box64 ARM64 precompilado.
     */
    suspend fun runStep3Box64AndTmux(onLog: (String) -> Unit): Result<String> {
        val mountRes = ChrootManager.ensureMounted(onLog)
        if (mountRes.isFailure) {
            return Result.failure(
                mountRes.exceptionOrNull() ?: IllegalStateException("Error montando chroot")
            )
        }

        onLog("Actualizando índices APT e instalando tmux, curl, unzip y librerías base...")
        val baseInstallScript = """
            set -e
            apt-get update
            apt-get install -y --no-install-recommends \
                tmux curl unzip wget gnupg ca-certificates \
                libcurl4 libssl3 zlib1g libstdc++6 procps
        """.trimIndent()

        val baseRes = RootShell.execChrootStreaming(baseInstallScript, timeoutMs = 600_000L, onLine = onLog)
        if (!baseRes.isSuccess) {
            return Result.failure(
                IllegalStateException("Error instalando dependencias base (código ${baseRes.exitCode})")
            )
        }

        onLog("Configurando repositorio oficial Pi-Apps-Coders/box64-debs para ARM64...")
        val box64Script = """
            set -e
            rm -f /etc/apt/sources.list.d/box64.list /etc/apt/sources.list.d/box64.sources /usr/share/keyrings/box64-archive-keyring.gpg
            mkdir -p /usr/share/keyrings
            curl -fsSL ${ChrootConstants.BOX64_GPG_KEY_URL} | gpg --dearmor -o /usr/share/keyrings/box64-archive-keyring.gpg
            cat <<'EOF' > /etc/apt/sources.list.d/box64.sources
Types: deb
URIs: ${ChrootConstants.BOX64_REPO_URI}
Suites: ./
Signed-By: /usr/share/keyrings/box64-archive-keyring.gpg
EOF
            apt-get update
            if ! apt-get install -y box64-android; then
                echo "box64-android no disponible, instalando box64-generic-arm..."
                apt-get install -y box64-generic-arm
            fi
            apt-get clean
        """.trimIndent()

        val boxRes = RootShell.execChrootStreaming(box64Script, timeoutMs = 600_000L, onLine = onLog)
        if (!boxRes.isSuccess) {
            return Result.failure(
                IllegalStateException("Error instalando Box64 precompilado (código ${boxRes.exitCode})")
            )
        }

        // Validación real ejecutando box64 --version y tmux -V
        onLog("Validando ejecución de box64 --version y tmux -V...")
        val boxVer = RootShell.execChroot("box64 --version", timeoutMs = 20_000L)
        if (!boxVer.isSuccess || boxVer.combinedOutput.isBlank()) {
            return Result.failure(
                IllegalStateException("Validación fallida de box64 --version: ${boxVer.combinedOutput}")
            )
        }
        val tmuxVer = RootShell.execChroot("tmux -V", timeoutMs = 15_000L)
        if (!tmuxVer.isSuccess) {
            return Result.failure(
                IllegalStateException("Validación fallida de tmux -V: ${tmuxVer.combinedOutput}")
            )
        }

        val boxLine = boxVer.combinedOutput.lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: "Box64 OK"
        val tmuxLine = tmuxVer.stdout.trim()
        onLog("box64 -> $boxLine")
        onLog("tmux  -> $tmuxLine")

        // Instalar ZeroTier One como complemento de baja latencia dentro del chroot
        val ztRes = ZeroTierController.installZeroTier(onLog)
        val ztSummary = if (ztRes.isSuccess) {
            " · ZeroTier OK"
        } else {
            onLog("Aviso: ZeroTier no se pudo instalar ahora (${ztRes.exceptionOrNull()?.message}). Puedes instalarlo luego en Mantenimiento.")
            ""
        }

        return Result.success("$boxLine · $tmuxLine$ztSummary")
    }

    /**
     * Etapa 4: Descarga el binario standalone oficial v0.15.26 ARM64 de Playit.gg (sin systemd/playitd)
     * en /usr/local/bin/playit con chmod +x y valida que sea ejecutable.
     */
    suspend fun runStep4Playit(context: Context, onLog: (String) -> Unit): Result<String> {
        val mountRes = ChrootManager.ensureMounted(onLog)
        if (mountRes.isFailure) {
            return Result.failure(
                mountRes.exceptionOrNull() ?: IllegalStateException("Error montando chroot")
            )
        }

        val downloadUrl = BedrockDownloader.resolvePlayitStandaloneArm64Url(onLog)
        val cacheBin = File(context.cacheDir, "playit-linux-aarch64")

        val downloadRes = BedrockDownloader.downloadFile(
            url = downloadUrl,
            destination = cacheBin,
            useBrowserHeaders = false,
            verifyZipMagic = false,
            onLog = onLog
        )
        if (downloadRes.isFailure) {
            return Result.failure(
                downloadRes.exceptionOrNull() ?: IllegalStateException("Error descargando Playit.gg v0.15.26")
            )
        }

        try {
            val quotedSrc = ChrootSafetyGuard.shellQuote(cacheBin.absolutePath)
            val destHost = ChrootConstants.HOST_PLAYIT_BIN
            val installCmd = """
                set -e
                mkdir -p ${ChrootConstants.CHROOT_DIR}/usr/local/bin ${ChrootConstants.CHROOT_DIR}${ChrootConstants.CHROOT_PLAYIT_SECRET_DIR}
                cp -f $quotedSrc $destHost
                chmod +x $destHost
            """.trimIndent()

            onLog("Instalando binario standalone v0.15.26 en ${ChrootConstants.CHROOT_PLAYIT_BIN} (chmod +x)...")
            val copyRes = RootShell.exec(installCmd, timeoutMs = 30_000L)
            if (!copyRes.isSuccess) {
                return Result.failure(
                    IllegalStateException("Error copiando binario playit: ${copyRes.combinedOutput}")
                )
            }
        } finally {
            cacheBin.delete()
        }

        onLog("Validando ejecución de playit v0.15.26 dentro del chroot...")
        val checkExec = RootShell.execChroot(
            "test -x ${ChrootConstants.CHROOT_PLAYIT_BIN} && (${ChrootConstants.CHROOT_PLAYIT_BIN} --version || ${ChrootConstants.CHROOT_PLAYIT_BIN} --help | head -n 3)",
            timeoutMs = 20_000L
        )
        if (!checkExec.isSuccess) {
            return Result.failure(
                IllegalStateException("El binario playit no es ejecutable: ${checkExec.combinedOutput}")
            )
        }

        val verLine = checkExec.combinedOutput.lineSequence().firstOrNull { it.isNotBlank() }?.trim()
            ?: "Playit v0.15.26 ARM64 OK"
        onLog("Validación Playit OK: $verLine")
        return Result.success(verLine)
    }

    /**
     * Etapa 5: Descarga Minecraft Bedrock Dedicated Server con cabeceras anti-403
     * (o usando el enlace manual .zip del Plan B), extrae y valida bedrock_server.
     */
    suspend fun runStep5BedrockServer(
        context: Context,
        manualZipUrl: String?,
        onLog: (String) -> Unit
    ): Result<String> {
        val mountRes = ChrootManager.ensureMounted(onLog)
        if (mountRes.isFailure) {
            return Result.failure(
                mountRes.exceptionOrNull() ?: IllegalStateException("Error montando chroot")
            )
        }

        val targetUrl = if (!manualZipUrl.isNullOrBlank()) {
            onLog("Usando enlace manual proporcionado (Plan B): ${manualZipUrl.trim()}")
            manualZipUrl.trim()
        } else {
            val resolved = BedrockDownloader.resolveLatestBedrockLinuxUrl(onLog)
            if (resolved.isFailure) {
                return Result.failure(
                    resolved.exceptionOrNull() ?: IllegalStateException("Error obteniendo URL de Bedrock")
                )
            }
            resolved.getOrThrow()
        }

        val cacheZip = File(context.cacheDir, "bedrock-server-linux.zip")
        val downloadRes = BedrockDownloader.downloadFile(
            url = targetUrl,
            destination = cacheZip,
            useBrowserHeaders = true,
            verifyZipMagic = true,
            onLog = onLog
        )
        if (downloadRes.isFailure) {
            return Result.failure(
                downloadRes.exceptionOrNull() ?: IllegalStateException("Error descargando Bedrock .zip")
            )
        }

        val chrootTmpZip = "${ChrootConstants.CHROOT_DIR}/tmp/bedrock-server.zip"
        try {
            onLog("Copiando archivo ZIP al chroot y extrayendo en ${ChrootConstants.CHROOT_SERVER_DIR}...")
            val quotedCache = ChrootSafetyGuard.shellQuote(cacheZip.absolutePath)
            val copyRes = RootShell.exec(
                "mkdir -p ${ChrootConstants.HOST_SERVER_DIR} && cp -f $quotedCache $chrootTmpZip",
                timeoutMs = 60_000L
            )
            if (!copyRes.isSuccess) {
                return Result.failure(
                    IllegalStateException("Error copiando ZIP al chroot: ${copyRes.combinedOutput}")
                )
            }

            val extractScript = """
                set -e
                mkdir -p ${ChrootConstants.CHROOT_SERVER_DIR}
                unzip -o /tmp/bedrock-server.zip -d ${ChrootConstants.CHROOT_SERVER_DIR}
                chmod +x ${ChrootConstants.CHROOT_SERVER_DIR}/bedrock_server
                rm -f /tmp/bedrock-server.zip
            """.trimIndent()

            val extractRes = RootShell.execChrootStreaming(extractScript, timeoutMs = 180_000L, onLine = onLog)
            if (!extractRes.isSuccess) {
                return Result.failure(
                    IllegalStateException("Error extrayendo Bedrock Server (código ${extractRes.exitCode})")
                )
            }
        } finally {
            cacheZip.delete()
            RootShell.exec("rm -f $chrootTmpZip", timeoutMs = 10_000L)
        }

        onLog("Validando ejecutable bedrock_server...")
        val verifyRes = RootShell.exec(
            "test -x ${ChrootConstants.HOST_SERVER_BINARY} && stat -c %s ${ChrootConstants.HOST_SERVER_BINARY}",
            timeoutMs = 10_000L
        )
        val binarySize = verifyRes.stdout.trim().toLongOrNull() ?: 0L
        if (!verifyRes.isSuccess || binarySize < 1_000_000L) {
            return Result.failure(
                IllegalStateException("Validación fallida: bedrock_server no es válido o está incompleto.")
            )
        }

        val version = BedrockDownloader.extractVersionFromUrl(targetUrl) ?: "instalada"
        val sizeMb = binarySize / (1024.0 * 1024.0)
        val summary = String.format("Bedrock %s lista (%.1f MB)", version, sizeMb)
        onLog("OK: $summary")
        return Result.success(summary)
    }
}
