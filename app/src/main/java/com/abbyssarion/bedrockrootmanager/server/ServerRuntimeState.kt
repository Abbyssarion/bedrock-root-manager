package com.abbyssarion.bedrockrootmanager.server

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ServerRunState(val label: String) {
    STOPPED("Detenido"),
    STARTING("Iniciando..."),
    RUNNING("En ejecución"),
    STOPPING("Guardando y deteniendo..."),
    RESTARTING("Reiniciando..."),
    ERROR("Error")
}

data class PlayitStatus(
    val isRunning: Boolean = false,
    val claimUrl: String? = null,
    val publicAddress: String? = null,
    val lastSnippet: String = ""
)

data class ZeroTierStatus(
    val isInstalled: Boolean = false,
    val isRunning: Boolean = false,
    val networkId: String = "",
    val networkStatus: String = "Apagado",
    val assignedIp: String? = null,
    val nodeId: String? = null
)

data class WatchdogStatus(
    val serviceActive: Boolean = false,
    val wakeLockHeld: Boolean = false,
    val wifiLockHeld: Boolean = false,
    val protectedPids: List<Int> = emptyList(),
    val autoRestartCount: Int = 0,
    val lastMessage: String = "En espera"
)

/**
 * Estado reactivo compartido entre BedrockForegroundService y la interfaz Jetpack Compose.
 */
object ServerRuntimeState {
    private val _serverState = MutableStateFlow(ServerRunState.STOPPED)
    val serverState: StateFlow<ServerRunState> = _serverState.asStateFlow()

    private val _playitStatus = MutableStateFlow(PlayitStatus())
    val playitStatus: StateFlow<PlayitStatus> = _playitStatus.asStateFlow()

    private val _zeroTierStatus = MutableStateFlow(ZeroTierStatus())
    val zeroTierStatus: StateFlow<ZeroTierStatus> = _zeroTierStatus.asStateFlow()

    private val _watchdogStatus = MutableStateFlow(WatchdogStatus())
    val watchdogStatus: StateFlow<WatchdogStatus> = _watchdogStatus.asStateFlow()

    private val _statusBanner = MutableStateFlow("")
    val statusBanner: StateFlow<String> = _statusBanner.asStateFlow()

    fun updateServerState(state: ServerRunState, message: String? = null) {
        _serverState.value = state
        if (message != null) {
            _statusBanner.value = message
        }
    }

    fun updatePlayitStatus(status: PlayitStatus) {
        _playitStatus.value = status
    }

    fun updateZeroTierStatus(status: ZeroTierStatus) {
        _zeroTierStatus.value = status
    }

    fun updateWatchdog(transform: (WatchdogStatus) -> WatchdogStatus) {
        _watchdogStatus.value = transform(_watchdogStatus.value)
    }

    fun setBanner(message: String) {
        _statusBanner.value = message
    }
}
