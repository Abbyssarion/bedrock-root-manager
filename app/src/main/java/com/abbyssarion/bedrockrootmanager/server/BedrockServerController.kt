package com.abbyssarion.bedrockrootmanager.server

import com.abbyssarion.bedrockrootmanager.chroot.ChrootManager
import com.abbyssarion.bedrockrootmanager.core.ChrootConstants
import com.abbyssarion.bedrockrootmanager.core.ChrootSafetyGuard
import com.abbyssarion.bedrockrootmanager.core.RootShell
import com.abbyssarion.bedrockrootmanager.data.PreferencesManager
import kotlinx.coroutines.delay

/**
 * Controla el ciclo de vida del servidor dedicado de Minecraft Bedrock en tmux + Box64,
 * aplica el escudo anti-cierre OOM (-1000) y gestiona comandos/salida de la consola.
 */
object BedrockServerController {

    private val ansiEscapeRegex = Regex("""\u001B\[[;?0-9]*[a-zA-Z]|\u001B\][^\u0007]*\u0007|\r""")

    fun stripAnsi(input: String): String {
        return ansiEscapeRegex.replace(input, "")
    }

    suspend fun isBedrockSessionAlive(): Boolean {
        val res = RootShell.execChroot(
            "tmux -S ${ChrootConstants.TMUX_SOCKET} has-session -t ${ChrootConstants.TMUX_BEDROCK_SESSION} 2>/dev/null",
            timeoutMs = 10_000L
        )
        return res.isSuccess
    }

    /**
     * Inicia el servidor Bedrock en su propia sesión de tmux dentro del chroot usando Box64.
     */
    suspend fun startServer(
        prefs: PreferencesManager,
        onStatus: ((String) -> Unit)? = null
    ): Result<Unit> {
        ServerRuntimeState.updateServerState(ServerRunState.STARTING, "Montando entorno chroot...")
        onStatus?.invoke("Verificando montajes del chroot...")

        val mountRes = ChrootManager.ensureMounted(onStatus)
        if (mountRes.isFailure) {
            val err = mountRes.exceptionOrNull() ?: IllegalStateException("Error montando chroot")
            ServerRuntimeState.updateServerState(ServerRunState.ERROR, err.message)
            return Result.failure(err)
        }

        if (!ChrootManager.isBedrockInstalled()) {
            val err = IllegalStateException("No se encontró bedrock_server. Completa el asistente de configuración.")
            ServerRuntimeState.updateServerState(ServerRunState.ERROR, err.message)
            return Result.failure(err)
        }

        prefs.intentionalStop = false
        prefs.serverDesiredRunning = true

        if (isBedrockSessionAlive()) {
            val pids = applyOomShield()
            ServerRuntimeState.updateWatchdog { it.copy(protectedPids = pids) }
            ServerRuntimeState.updateServerState(ServerRunState.RUNNING, "Servidor ya estaba en ejecución")
            return Result.success(Unit)
        }

        onStatus?.invoke("Iniciando sesión tmux '${ChrootConstants.TMUX_BEDROCK_SESSION}' con Box64...")
        val launchCmd = """
            set -e
            mkdir -p /tmp
            chmod 1777 /tmp
            tmux -S ${ChrootConstants.TMUX_SOCKET} new-session -d -s ${ChrootConstants.TMUX_BEDROCK_SESSION} \
                "export PATH=${ChrootConstants.CHROOT_PATH_ENV} HOME=/root; cd ${ChrootConstants.CHROOT_SERVER_DIR} && LD_LIBRARY_PATH=. BOX64_DYNAREC=1 BOX64_LOG=0 box64 ./bedrock_server"
            tmux -S ${ChrootConstants.TMUX_SOCKET} set-option -t ${ChrootConstants.TMUX_BEDROCK_SESSION} history-limit 2500 >/dev/null 2>&1 || true
        """.trimIndent()

        val startRes = RootShell.execChroot(launchCmd, timeoutMs = 20_000L)
        if (!startRes.isSuccess) {
            val err = IllegalStateException("No se pudo iniciar tmux/Box64: ${startRes.combinedOutput}")
            ServerRuntimeState.updateServerState(ServerRunState.ERROR, err.message)
            return Result.failure(err)
        }

        delay(1500L)
        if (!isBedrockSessionAlive()) {
            val err = IllegalStateException(
                "El servidor cerró inesperadamente al iniciar. Verifica Box64 y server.properties."
            )
            ServerRuntimeState.updateServerState(ServerRunState.ERROR, err.message)
            return Result.failure(err)
        }

        val pids = applyOomShield()
        ServerRuntimeState.updateWatchdog {
            it.copy(
                protectedPids = pids,
                lastMessage = "Escudo OOM (-1000) aplicado en ${pids.size} proceso(s)"
            )
        }
        ServerRuntimeState.updateServerState(ServerRunState.RUNNING, "Servidor Bedrock activo")
        return Result.success(Unit)
    }

    /**
     * Apagado limpio obligatorio: envía `stop` a la consola de tmux y espera a que
     * Minecraft guarde el mundo y termine el proceso ordenadamente.
     */
    suspend fun stopServerCleanly(
        prefs: PreferencesManager,
        timeoutSeconds: Int = 25,
        onStatus: ((String) -> Unit)? = null
    ): Result<Unit> {
        // Desactivar watchdog inmediatamente antes de enviar stop
        prefs.intentionalStop = true
        prefs.serverDesiredRunning = false

        if (!isBedrockSessionAlive()) {
            ServerRuntimeState.updateServerState(ServerRunState.STOPPED, "Servidor detenido")
            return Result.success(Unit)
        }

        ServerRuntimeState.updateServerState(ServerRunState.STOPPING, "Enviando 'stop' para guardar el mundo...")
        onStatus?.invoke("Enviando comando 'stop' a la consola de Bedrock...")

        sendCommand("stop")

        val totalChecks = timeoutSeconds * 2
        for (i in 0 until totalChecks) {
            delay(500L)
            if (!isBedrockSessionAlive()) {
                ServerRuntimeState.updateWatchdog { it.copy(protectedPids = emptyList()) }
                ServerRuntimeState.updateServerState(ServerRunState.STOPPED, "Mundo guardado y servidor detenido")
                onStatus?.invoke("Servidor detenido limpiamente tras ${(i + 1) * 500} ms.")
                return Result.success(Unit)
            }
        }

        val msg = "El servidor no terminó tras ${timeoutSeconds}s. Puedes esperar un poco más o usar 'Forzar cierre'."
        ServerRuntimeState.updateServerState(ServerRunState.ERROR, msg)
        return Result.failure(IllegalStateException(msg))
    }

    /**
     * Cierre forzado de emergencia únicamente si bedrock_server se congela.
     */
    suspend fun forceKillServer(prefs: PreferencesManager): Result<Unit> {
        prefs.intentionalStop = true
        prefs.serverDesiredRunning = false
        ServerRuntimeState.updateServerState(ServerRunState.STOPPING, "Forzando cierre de emergencia...")

        RootShell.execChroot(
            "tmux -S ${ChrootConstants.TMUX_SOCKET} kill-session -t ${ChrootConstants.TMUX_BEDROCK_SESSION} 2>/dev/null || true",
            timeoutMs = 10_000L
        )

        val chrootDir = ChrootConstants.CHROOT_DIR
        val killScript = """
            for p in /proc/[0-9]*; do
                pid=${'$'}{p#/proc/}
                rootlink=${'$'}(readlink "${'$'}p/root" 2>/dev/null || true)
                case "${'$'}rootlink" in
                    $chrootDir|$chrootDir/*)
                        cmd=${'$'}(tr '\0' ' ' < "${'$'}p/cmdline" 2>/dev/null || true)
                        case "${'$'}cmd" in
                            *bedrock_server*|*box64*)
                                kill -KILL "${'$'}pid" 2>/dev/null || true
                                ;;
                        esac
                        ;;
                esac
            done
        """.trimIndent()
        RootShell.exec(killScript, timeoutMs = 10_000L)

        ServerRuntimeState.updateWatchdog { it.copy(protectedPids = emptyList()) }
        ServerRuntimeState.updateServerState(ServerRunState.STOPPED, "Proceso cerrado forzadamente")
        return Result.success(Unit)
    }

    /**
     * Envía un comando directo a la consola de Minecraft Bedrock (sin '/' inicial).
     */
    suspend fun sendCommand(rawCommand: String): Result<Unit> {
        val clean = rawCommand.trim().removePrefix("/").trim()
        if (clean.isEmpty()) {
            return Result.failure(IllegalArgumentException("El comando está vacío"))
        }
        val quoted = ChrootSafetyGuard.shellQuote(clean)
        val cmd = "tmux -S ${ChrootConstants.TMUX_SOCKET} send-keys -t ${ChrootConstants.TMUX_BEDROCK_SESSION} -l $quoted && " +
            "tmux -S ${ChrootConstants.TMUX_SOCKET} send-keys -t ${ChrootConstants.TMUX_BEDROCK_SESSION} C-m"
        val res = RootShell.execChroot(cmd, timeoutMs = 10_000L)
        return if (res.isSuccess) {
            Result.success(Unit)
        } else {
            Result.failure(IllegalStateException("Error enviando comando: ${res.combinedOutput}"))
        }
    }

    /**
     * Captura las últimas líneas de la sesión tmux de Bedrock.
     */
    suspend fun captureConsole(lines: Int = 400): String {
        val res = RootShell.execChroot(
            "tmux -S ${ChrootConstants.TMUX_SOCKET} capture-pane -t ${ChrootConstants.TMUX_BEDROCK_SESSION} -p -S -$lines 2>/dev/null || true",
            timeoutMs = 10_000L
        )
        return if (res.isSuccess) stripAnsi(res.stdout).trimEnd() else ""
    }

    /**
     * Escudo anti-cierre OOM: ajusta /proc/<pid>/oom_score_adj a -1000 en los procesos críticos
     * (box64, bedrock_server, tmux, playit, zerotier-one) dentro del chroot para impedir que Android los cierre por RAM.
     */
    suspend fun applyOomShield(): List<Int> {
        val chrootDir = ChrootConstants.CHROOT_DIR
        val script = """
            for p in /proc/[0-9]*; do
                pid=${'$'}{p#/proc/}
                rootlink=${'$'}(readlink "${'$'}p/root" 2>/dev/null || true)
                case "${'$'}rootlink" in
                    $chrootDir|$chrootDir/*)
                        cmd=${'$'}(tr '\0' ' ' < "${'$'}p/cmdline" 2>/dev/null || true)
                        comm=${'$'}(cat "${'$'}p/comm" 2>/dev/null || true)
                        case "${'$'}cmd ${'$'}comm" in
                            *box64*|*bedrock_server*|*tmux*|*playit*|*zerotier-one*)
                                if echo -1000 > "${'$'}p/oom_score_adj" 2>/dev/null; then
                                    echo "${'$'}pid"
                                fi
                                ;;
                        esac
                        ;;
                esac
            done
        """.trimIndent()
        val res = RootShell.exec(script, timeoutMs = 10_000L)
        if (!res.isSuccess) return emptyList()
        return res.stdout.lineSequence()
            .mapNotNull { it.trim().toIntOrNull() }
            .distinct()
            .toList()
    }
}
