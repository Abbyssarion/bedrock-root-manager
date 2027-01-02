package com.abbyssarion.bedrockrootmanager.server

import com.abbyssarion.bedrockrootmanager.chroot.ChrootManager
import com.abbyssarion.bedrockrootmanager.core.ChrootConstants
import com.abbyssarion.bedrockrootmanager.core.RootShell
import kotlinx.coroutines.delay

/**
 * Controla ZeroTier One dentro del entorno chroot Debian Bookworm ARM64 como alternativa
 * o complemento de baja latencia a Playit.gg.
 */
object ZeroTierController {

    private val networkIdRegex = Regex("""^[0-9a-fA-F]{16}$""")
    private val ipv4Regex = Regex("""\b(\d{1,3}(?:\.\d{1,3}){3})(?:/\d{1,2})?\b""")
    private val statusTokens = setOf(
        "OK",
        "ACCESS_DENIED",
        "REQUESTING_CONFIGURATION",
        "NOT_FOUND",
        "PORT_ERROR",
        "CLIENT_TOO_OLD"
    )

    fun sanitizeNetworkId(input: String): String {
        return input.trim().filter { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' }
            .take(16)
            .lowercase()
    }

    fun isValidNetworkId(networkId: String): Boolean {
        return networkIdRegex.matches(networkId.trim())
    }

    /**
     * Instala `zerotier-one` dentro del chroot Debian Bookworm ARM64 usando el instalador oficial
     * (`curl -s https://install.zerotier.com | bash`), protegiendo la instalación en entornos chroot
     * sin systemd mediante `policy-rc.d` y con respaldo al repositorio APT oficial de ZeroTier.
     */
    suspend fun installZeroTier(onLog: (String) -> Unit): Result<String> {
        val mountRes = ChrootManager.ensureMounted(onLog)
        if (mountRes.isFailure) {
            return Result.failure(
                mountRes.exceptionOrNull() ?: IllegalStateException("Error montando chroot")
            )
        }

        onLog("Instalando ZeroTier One dentro del chroot Debian Bookworm ARM64...")
        val installScript = """
            set -e
            apt-get update
            apt-get install -y --no-install-recommends curl gnupg ca-certificates procps lsb-release

            # Evitar que postinst de Debian falle al intentar arrancar systemd en un chroot
            printf '#!/bin/sh\nexit 101\n' > /usr/sbin/policy-rc.d
            chmod +x /usr/sbin/policy-rc.d
            cleanup() { rm -f /usr/sbin/policy-rc.d; }
            trap cleanup EXIT

            echo "Ejecutando instalador oficial: curl -s ${ChrootConstants.ZEROTIER_INSTALL_SCRIPT_URL} | bash"
            if ! (curl -s ${ChrootConstants.ZEROTIER_INSTALL_SCRIPT_URL} | bash); then
                echo "Aviso: instalador oficial finalizó con advertencia; verificando paquete zerotier-one..."
            fi

            if [ ! -x ${ChrootConstants.CHROOT_ZEROTIER_DAEMON} ]; then
                echo "Configurando repositorio oficial APT de ZeroTier para Debian Bookworm arm64..."
                mkdir -p /usr/share/keyrings
                curl -fsSL https://raw.githubusercontent.com/zerotier/ZeroTierOne/main/doc/contact%40zerotier.com.gpg \
                    | gpg --dearmor -o /usr/share/keyrings/zerotierone-archive-keyring.gpg
                echo "deb [signed-by=/usr/share/keyrings/zerotierone-archive-keyring.gpg] http://download.zerotier.com/debian/bookworm bookworm main" \
                    > /etc/apt/sources.list.d/zerotier.list
                apt-get update
                apt-get install -y zerotier-one
            fi
            apt-get clean
        """.trimIndent()

        val res = RootShell.execChrootStreaming(installScript, timeoutMs = 420_000L, onLine = onLog)
        if (!res.isSuccess && !ChrootManager.isZeroTierInstalled()) {
            return Result.failure(
                IllegalStateException("Error instalando ZeroTier One (código ${res.exitCode})")
            )
        }

        val verRes = RootShell.execChroot(
            "test -x ${ChrootConstants.CHROOT_ZEROTIER_DAEMON} && ${ChrootConstants.CHROOT_ZEROTIER_DAEMON} -v",
            timeoutMs = 15_000L
        )
        if (!verRes.isSuccess) {
            return Result.failure(
                IllegalStateException("Validación fallida de zerotier-one: ${verRes.combinedOutput}")
            )
        }

        val version = verRes.stdout.trim().ifBlank { "instalado" }
        val summary = "ZeroTier One $version listo en el chroot"
        onLog("OK: $summary")
        refreshStatus(ServerRuntimeState.zeroTierStatus.value.networkId)
        return Result.success(summary)
    }

    suspend fun isZeroTierRunning(): Boolean {
        val res = RootShell.execChroot("pgrep -x zerotier-one >/dev/null 2>&1", timeoutMs = 10_000L)
        return res.isSuccess
    }

    /**
     * Inicia el demonio `/usr/sbin/zerotier-one -d` dentro del chroot (con PATH/HOME explícitos),
     * espera 2 segundos y ejecuta `zerotier-cli join <NETWORK_ID>`.
     */
    suspend fun startZeroTier(networkId: String): Result<ZeroTierStatus> {
        val cleanId = sanitizeNetworkId(networkId)
        if (!isValidNetworkId(cleanId)) {
            return Result.failure(
                IllegalArgumentException("El Network ID de ZeroTier debe tener exactamente 16 caracteres hexadecimales.")
            )
        }

        val mountRes = ChrootManager.ensureMounted()
        if (mountRes.isFailure) {
            return Result.failure(
                mountRes.exceptionOrNull() ?: IllegalStateException("Error montando chroot")
            )
        }

        if (!ChrootManager.isZeroTierInstalled()) {
            return Result.failure(
                IllegalStateException("ZeroTier no está instalado. Instálalo desde la pestaña Mantenimiento o el Asistente.")
            )
        }

        // Asegurar interfaz /dev/net/tun en kernels Android (muchos exponen /dev/tun en lugar de /dev/net/tun)
        val tunAndStartCmd = """
            set -e
            if [ ! -c /dev/net/tun ]; then
                mkdir -p /dev/net
                if [ -c /dev/tun ]; then
                    ln -sf /dev/tun /dev/net/tun
                else
                    mknod /dev/net/tun c 10 200 2>/dev/null || true
                    chmod 666 /dev/net/tun 2>/dev/null || true
                fi
            fi
            if ! pgrep -x zerotier-one >/dev/null 2>&1; then
                ${ChrootConstants.CHROOT_ZEROTIER_DAEMON} -d
            fi
        """.trimIndent()

        val startRes = RootShell.execChroot(tunAndStartCmd, timeoutMs = 20_000L)
        if (!startRes.isSuccess) {
            return Result.failure(
                IllegalStateException("Error iniciando zerotier-one -d: ${startRes.combinedOutput}")
            )
        }

        // Esperar 2 segundos antes de ejecutar zerotier-cli join
        delay(2000L)

        val joinRes = RootShell.execChroot("zerotier-cli join $cleanId", timeoutMs = 15_000L)
        if (!joinRes.isSuccess) {
            val status = refreshStatus(cleanId)
            return Result.failure(
                IllegalStateException(
                    "zerotier-one inició, pero 'zerotier-cli join $cleanId' falló: ${joinRes.combinedOutput}"
                )
            )
        }

        BedrockServerController.applyOomShield()
        delay(1000L)
        val updated = refreshStatus(cleanId)
        return Result.success(updated)
    }

    /**
     * Detiene ZeroTier ejecutando `pkill zerotier-one` dentro del chroot.
     */
    suspend fun stopZeroTier(savedNetworkId: String = ""): Result<Unit> {
        RootShell.execChroot("pkill zerotier-one 2>/dev/null || true", timeoutMs = 10_000L)
        delay(400L)
        val installed = ChrootManager.isZeroTierInstalled()
        ServerRuntimeState.updateZeroTierStatus(
            ZeroTierStatus(
                isInstalled = installed,
                isRunning = false,
                networkId = sanitizeNetworkId(savedNetworkId),
                networkStatus = "Apagado",
                assignedIp = null,
                nodeId = null
            )
        )
        return Result.success(Unit)
    }

    /**
     * Consulta `zerotier-cli listnetworks` (y `zerotier-cli info`) dentro del chroot
     * para mostrar la IP virtual asignada y el estado actual en la UI.
     */
    suspend fun refreshStatus(preferredNetworkId: String): ZeroTierStatus {
        val cleanPref = sanitizeNetworkId(preferredNetworkId)
        val installed = ChrootManager.isZeroTierInstalled()
        if (!installed) {
            val status = ZeroTierStatus(
                isInstalled = false,
                isRunning = false,
                networkId = cleanPref,
                networkStatus = "No instalado"
            )
            ServerRuntimeState.updateZeroTierStatus(status)
            return status
        }

        val running = isZeroTierRunning()
        if (!running) {
            val status = ZeroTierStatus(
                isInstalled = true,
                isRunning = false,
                networkId = cleanPref,
                networkStatus = "Apagado"
            )
            ServerRuntimeState.updateZeroTierStatus(status)
            return status
        }

        val listRes = RootShell.execChroot("zerotier-cli listnetworks 2>/dev/null || true", timeoutMs = 10_000L)
        val infoRes = RootShell.execChroot("zerotier-cli info 2>/dev/null || true", timeoutMs = 10_000L)

        val parsed = parseListNetworksOutput(listRes.stdout, cleanPref)
        val nodeId = parseNodeIdFromInfo(infoRes.stdout)

        val status = ZeroTierStatus(
            isInstalled = true,
            isRunning = true,
            networkId = parsed.networkId.ifBlank { cleanPref },
            networkStatus = parsed.status,
            assignedIp = parsed.assignedIp,
            nodeId = nodeId
        )
        ServerRuntimeState.updateZeroTierStatus(status)
        return status
    }

    data class ParsedZeroTierNetwork(
        val networkId: String = "",
        val status: String = "Conectando...",
        val assignedIp: String? = null
    )

    fun parseNodeIdFromInfo(infoOutput: String): String? {
        // Ejemplo: "200 info a1b2c3d4e5 1.14.2 ONLINE"
        val match = Regex("""200\s+info\s+([0-9a-fA-F]{10})\b""").find(infoOutput)
        return match?.groupValues?.get(1)?.lowercase()
    }

    /**
     * Analiza la salida de `zerotier-cli listnetworks` y extrae estado e IPv4 virtual (sin máscara CIDR).
     */
    fun parseListNetworksOutput(
        output: String,
        preferredNetworkId: String = ""
    ): ParsedZeroTierNetwork {
        val pref = sanitizeNetworkId(preferredNetworkId)
        val networkLines = output.lineSequence()
            .map { it.trim() }
            .filter { line ->
                line.startsWith("200 listnetworks ") && !line.contains("<nwid>")
            }
            .toList()

        if (networkLines.isEmpty()) {
            return ParsedZeroTierNetwork(
                networkId = pref,
                status = "Sin red unida",
                assignedIp = null
            )
        }

        val targetLine = if (pref.isNotEmpty()) {
            networkLines.firstOrNull { line ->
                line.split(Regex("\\s+")).getOrNull(2).equals(pref, ignoreCase = true)
            } ?: networkLines.first()
        } else {
            networkLines.first()
        }

        val tokens = targetLine.split(Regex("\\s+"))
        val nwid = tokens.getOrNull(2)?.lowercase().orEmpty()
        val foundStatus = tokens.firstOrNull { it in statusTokens } ?: "Conectando..."

        // Extraer la primera IPv4 asignada en la línea (quitando sufijo /24, /16, etc.)
        val ipSection = tokens.lastOrNull().orEmpty()
        val ipv4 = ipv4Regex.find(ipSection)?.groupValues?.get(1)
            ?: ipv4Regex.find(targetLine)?.groupValues?.get(1)

        val friendlyStatus = when (foundStatus) {
            "OK" -> if (ipv4 != null) "Conectado (OK)" else "Conectado (esperando IP)"
            "ACCESS_DENIED" -> "Autorización pendiente (ACCESS_DENIED)"
            "REQUESTING_CONFIGURATION" -> "Solicitando configuración..."
            "NOT_FOUND" -> "Red no encontrada (NOT_FOUND)"
            "PORT_ERROR" -> "Error de puerto (PORT_ERROR)"
            else -> foundStatus
        }

        return ParsedZeroTierNetwork(
            networkId = nwid,
            status = friendlyStatus,
            assignedIp = ipv4
        )
    }
}
