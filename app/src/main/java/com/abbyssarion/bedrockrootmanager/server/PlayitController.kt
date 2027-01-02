package com.abbyssarion.bedrockrootmanager.server

import com.abbyssarion.bedrockrootmanager.chroot.ChrootManager
import com.abbyssarion.bedrockrootmanager.core.ChrootConstants
import com.abbyssarion.bedrockrootmanager.core.RootShell
import kotlinx.coroutines.delay

/**
 * Controla el túnel Playit.gg en su propia sesión independiente de tmux dentro del chroot,
 * extrayendo automáticamente el enlace de vinculación (claim link) o la dirección pública asignada.
 */
object PlayitController {

    private val claimLinkRegex = Regex("""https?://playit\.gg/claim/[A-Za-z0-9_-]+""")
    private val publicAddressRegex = Regex(
        """\b([a-zA-Z0-9-]+(?:\.[a-zA-Z0-9-]+)*\.(?:(?:gl\.)?(?:at\.|auto\.)?ply\.gg|joinmc\.link|playit\.gg)(?::\d{2,5})?)\b"""
    )

    suspend fun isPlayitRunning(): Boolean {
        val res = RootShell.execChroot(
            "tmux -S ${ChrootConstants.TMUX_SOCKET} has-session -t ${ChrootConstants.TMUX_PLAYIT_SESSION} 2>/dev/null",
            timeoutMs = 10_000L
        )
        return res.isSuccess
    }

    fun buildPlayitRunCommand(): String {
        return "${ChrootConstants.CHROOT_PLAYIT_BIN} --secret_path ${ChrootConstants.CHROOT_PLAYIT_SECRET_PATH} -s"
    }

    suspend fun startPlayit(): Result<Unit> {
        val mountRes = ChrootManager.ensureMounted()
        if (mountRes.isFailure) {
            return Result.failure(mountRes.exceptionOrNull() ?: IllegalStateException("Error montando chroot"))
        }
        if (!ChrootManager.isPlayitInstalled()) {
            return Result.failure(IllegalStateException("Playit.gg no está instalado. Ejecuta la Etapa 4 del asistente."))
        }
        if (isPlayitRunning()) {
            refreshStatus()
            return Result.success(Unit)
        }

        val playitCmd = buildPlayitRunCommand()
        val cmd = """
            set -e
            mkdir -p ${ChrootConstants.CHROOT_PLAYIT_SECRET_DIR} /tmp
            chmod 1777 /tmp
            tmux -S ${ChrootConstants.TMUX_SOCKET} new-session -d -s ${ChrootConstants.TMUX_PLAYIT_SESSION} \
                "export PATH=${ChrootConstants.CHROOT_PATH_ENV} HOME=/root; $playitCmd"
        """.trimIndent()
        val res = RootShell.execChroot(cmd, timeoutMs = 15_000L)
        if (!res.isSuccess) {
            return Result.failure(IllegalStateException("No se pudo iniciar Playit.gg: ${res.combinedOutput}"))
        }
        delay(1200L)
        BedrockServerController.applyOomShield()
        refreshStatus()
        return Result.success(Unit)
    }

    suspend fun stopPlayit(): Result<Unit> {
        if (!isPlayitRunning()) {
            ServerRuntimeState.updatePlayitStatus(PlayitStatus(isRunning = false))
            return Result.success(Unit)
        }
        RootShell.execChroot(
            "tmux -S ${ChrootConstants.TMUX_SOCKET} send-keys -t ${ChrootConstants.TMUX_PLAYIT_SESSION} C-c 2>/dev/null || true",
            timeoutMs = 5_000L
        )
        delay(800L)
        RootShell.execChroot(
            "tmux -S ${ChrootConstants.TMUX_SOCKET} kill-session -t ${ChrootConstants.TMUX_PLAYIT_SESSION} 2>/dev/null || true",
            timeoutMs = 10_000L
        )
        ServerRuntimeState.updatePlayitStatus(PlayitStatus(isRunning = false))
        return Result.success(Unit)
    }

    suspend fun refreshStatus(): PlayitStatus {
        val alive = isPlayitRunning()
        if (!alive) {
            val stopped = PlayitStatus(isRunning = false)
            ServerRuntimeState.updatePlayitStatus(stopped)
            return stopped
        }
        val res = RootShell.execChroot(
            "tmux -S ${ChrootConstants.TMUX_SOCKET} capture-pane -t ${ChrootConstants.TMUX_PLAYIT_SESSION} -p -S -120 2>/dev/null || true",
            timeoutMs = 10_000L
        )
        val clean = BedrockServerController.stripAnsi(res.stdout)
        val parsed = parsePlayitOutput(clean)
        val status = PlayitStatus(
            isRunning = true,
            claimUrl = parsed.claimUrl,
            publicAddress = parsed.publicAddress,
            lastSnippet = parsed.snippet
        )
        ServerRuntimeState.updatePlayitStatus(status)
        return status
    }

    data class ParsedPlayitOutput(
        val claimUrl: String?,
        val publicAddress: String?,
        val snippet: String
    )

    /**
     * Analiza la salida de tmux de playit para detectar claim links o direcciones públicas activas.
     */
    fun parsePlayitOutput(cleanOutput: String): ParsedPlayitOutput {
        val claimUrl = claimLinkRegex.findAll(cleanOutput).lastOrNull()?.value

        val addressMatches = publicAddressRegex.findAll(cleanOutput)
            .map { it.groupValues[1] }
            .filter { addr ->
                !addr.equals("playit.gg", ignoreCase = true) &&
                    !addr.equals("nethernet.playit.gg", ignoreCase = true) &&
                    !addr.startsWith("api.", ignoreCase = true) &&
                    !addr.startsWith("control.", ignoreCase = true)
            }
            .toList()

        // Priorizar direcciones que incluyan puerto explícito (ej. xxx.gl.at.ply.gg:19132)
        val publicAddress = addressMatches.lastOrNull { it.contains(":") }
            ?: addressMatches.lastOrNull()

        val snippet = cleanOutput.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()
            .takeLast(6)
            .joinToString("\n")

        return ParsedPlayitOutput(
            claimUrl = claimUrl,
            publicAddress = publicAddress,
            snippet = snippet
        )
    }
}
