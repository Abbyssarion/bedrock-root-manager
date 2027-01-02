package com.abbyssarion.bedrockrootmanager.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.abbyssarion.bedrockrootmanager.backup.BackupEntry
import com.abbyssarion.bedrockrootmanager.backup.BackupManager
import com.abbyssarion.bedrockrootmanager.backup.DailyBackupScheduler
import com.abbyssarion.bedrockrootmanager.backup.WorldImporter
import com.abbyssarion.bedrockrootmanager.chroot.ChrootManager
import com.abbyssarion.bedrockrootmanager.config.BedrockServerProperties
import com.abbyssarion.bedrockrootmanager.config.ServerPropertiesManager
import com.abbyssarion.bedrockrootmanager.core.RootShell
import com.abbyssarion.bedrockrootmanager.data.PreferencesManager
import com.abbyssarion.bedrockrootmanager.files.ServerFileItem
import com.abbyssarion.bedrockrootmanager.files.ServerFileManager
import com.abbyssarion.bedrockrootmanager.installer.SetupWizardManager
import com.abbyssarion.bedrockrootmanager.installer.StepStatus
import com.abbyssarion.bedrockrootmanager.installer.WizardStepId
import com.abbyssarion.bedrockrootmanager.installer.WizardStepState
import com.abbyssarion.bedrockrootmanager.monitor.SystemMetrics
import com.abbyssarion.bedrockrootmanager.monitor.SystemMonitor
import com.abbyssarion.bedrockrootmanager.server.BedrockServerController
import com.abbyssarion.bedrockrootmanager.server.BedrockUpdater
import com.abbyssarion.bedrockrootmanager.server.PlayitController
import com.abbyssarion.bedrockrootmanager.server.PlayitStatus
import com.abbyssarion.bedrockrootmanager.server.ServerRunState
import com.abbyssarion.bedrockrootmanager.server.ServerRuntimeState
import com.abbyssarion.bedrockrootmanager.server.WatchdogStatus
import com.abbyssarion.bedrockrootmanager.server.ZeroTierController
import com.abbyssarion.bedrockrootmanager.server.ZeroTierStatus
import com.abbyssarion.bedrockrootmanager.service.BedrockForegroundService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class MainTab(val title: String) {
    DASHBOARD("Panel"),
    CONSOLE("Consola"),
    PROPERTIES("Ajustes"),
    MAINTENANCE("Mantenimiento")
}

data class EditingFileState(
    val relativePath: String,
    val fileName: String,
    val content: String,
    val isSaving: Boolean = false
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val prefs = PreferencesManager(appContext)

    // Navegación principal y asistente
    private val _showWizard = MutableStateFlow(!prefs.isSetupCompleted)
    val showWizard: StateFlow<Boolean> = _showWizard.asStateFlow()

    private val _selectedTab = MutableStateFlow(MainTab.DASHBOARD)
    val selectedTab: StateFlow<MainTab> = _selectedTab.asStateFlow()

    // Estado del Asistente de 5 etapas
    private val _wizardSteps = MutableStateFlow(
        WizardStepId.entries.map { id ->
            val completed = prefs.isStepCompleted(id.number)
            WizardStepState(
                id = id,
                status = if (completed) StepStatus.SUCCESS else StepStatus.PENDING,
                summary = if (completed) "Completado previamente" else ""
            )
        }
    )
    val wizardSteps: StateFlow<List<WizardStepState>> = _wizardSteps.asStateFlow()

    private val _isWizardRunning = MutableStateFlow(false)
    val isWizardRunning: StateFlow<Boolean> = _isWizardRunning.asStateFlow()

    private val _manualBedrockUrl = MutableStateFlow(prefs.manualBedrockUrl)
    val manualBedrockUrl: StateFlow<String> = _manualBedrockUrl.asStateFlow()

    // Estado en tiempo real del servidor, Playit, ZeroTier y Watchdog
    val serverState: StateFlow<ServerRunState> = ServerRuntimeState.serverState
    val playitStatus: StateFlow<PlayitStatus> = ServerRuntimeState.playitStatus
    val zeroTierStatus: StateFlow<ZeroTierStatus> = ServerRuntimeState.zeroTierStatus
    val watchdogStatus: StateFlow<WatchdogStatus> = ServerRuntimeState.watchdogStatus
    val statusBanner: StateFlow<String> = ServerRuntimeState.statusBanner

    private val _zeroTierNetworkId = MutableStateFlow(prefs.zeroTierNetworkId)
    val zeroTierNetworkId: StateFlow<String> = _zeroTierNetworkId.asStateFlow()

    // Monitor de recursos
    private val _metrics = MutableStateFlow(SystemMetrics())
    val metrics: StateFlow<SystemMetrics> = _metrics.asStateFlow()

    private val _autoStartOnBoot = MutableStateFlow(prefs.autoStartOnBoot)
    val autoStartOnBoot: StateFlow<Boolean> = _autoStartOnBoot.asStateFlow()

    // Consola en vivo
    private val _consoleOutput = MutableStateFlow("")
    val consoleOutput: StateFlow<String> = _consoleOutput.asStateFlow()

    private val _quickCommands = MutableStateFlow(prefs.getQuickCommands())
    val quickCommands: StateFlow<List<String>> = _quickCommands.asStateFlow()

    // Ajustes server.properties
    private var rawPropertiesText: String = ""
    private val _properties = MutableStateFlow(BedrockServerProperties())
    val properties: StateFlow<BedrockServerProperties> = _properties.asStateFlow()

    private val _propertiesLoaded = MutableStateFlow(false)
    val propertiesLoaded: StateFlow<Boolean> = _propertiesLoaded.asStateFlow()

    private val _propertiesError = MutableStateFlow<String?>(null)
    val propertiesError: StateFlow<String?> = _propertiesError.asStateFlow()

    private val _isSavingProperties = MutableStateFlow(false)
    val isSavingProperties: StateFlow<Boolean> = _isSavingProperties.asStateFlow()

    // Mantenimiento, respaldos y chroot
    private val _backups = MutableStateFlow<List<BackupEntry>>(emptyList())
    val backups: StateFlow<List<BackupEntry>> = _backups.asStateFlow()

    private val _dailyBackupEnabled = MutableStateFlow(prefs.dailyBackupEnabled)
    val dailyBackupEnabled: StateFlow<Boolean> = _dailyBackupEnabled.asStateFlow()

    private val _backupRetentionCount = MutableStateFlow(prefs.backupRetentionCount)
    val backupRetentionCount: StateFlow<Int> = _backupRetentionCount.asStateFlow()

    private val _maintenanceLogs = MutableStateFlow<List<String>>(emptyList())
    val maintenanceLogs: StateFlow<List<String>> = _maintenanceLogs.asStateFlow()

    private val _isMaintenanceBusy = MutableStateFlow(false)
    val isMaintenanceBusy: StateFlow<Boolean> = _isMaintenanceBusy.asStateFlow()

    private val _activeMounts = MutableStateFlow<List<String>>(emptyList())
    val activeMounts: StateFlow<List<String>> = _activeMounts.asStateFlow()

    // Explorador de archivos restringido a /opt/bedrock
    private val _fileExplorerPath = MutableStateFlow("")
    val fileExplorerPath: StateFlow<String> = _fileExplorerPath.asStateFlow()

    private val _fileExplorerItems = MutableStateFlow<List<ServerFileItem>>(emptyList())
    val fileExplorerItems: StateFlow<List<ServerFileItem>> = _fileExplorerItems.asStateFlow()

    private val _fileExplorerError = MutableStateFlow<String?>(null)
    val fileExplorerError: StateFlow<String?> = _fileExplorerError.asStateFlow()

    private val _fileExplorerLoading = MutableStateFlow(false)
    val fileExplorerLoading: StateFlow<Boolean> = _fileExplorerLoading.asStateFlow()

    private val _editingFile = MutableStateFlow<EditingFileState?>(null)
    val editingFile: StateFlow<EditingFileState?> = _editingFile.asStateFlow()

    // Mensajes Snackbar
    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    private var consolePollJob: Job? = null

    init {
        viewModelScope.launch(Dispatchers.IO) {
            // Solicitud inicial con `su -c id` (con reintento automático si Magisk tarda tras reiniciar)
            RootShell.waitForRootAccess(
                maxAttempts = if (prefs.isSetupCompleted) 5 else 2,
                retryDelayMs = 1500L
            )
            startMetricsAndStatusPolling()
            verifyWizardInstallationState()
            loadServerProperties()
            refreshBackupsAndMounts()
            refreshFileExplorer("")
        }
    }

    fun consumeSnackbar() {
        _snackbarMessage.value = null
    }

    fun showMessage(msg: String) {
        _snackbarMessage.value = msg
    }

    fun selectTab(tab: MainTab) {
        _selectedTab.value = tab
        when (tab) {
            MainTab.CONSOLE -> startConsolePolling()
            MainTab.PROPERTIES -> {
                stopConsolePolling()
                loadServerProperties()
            }
            MainTab.MAINTENANCE -> {
                stopConsolePolling()
                refreshBackupsAndMounts()
                refreshFileExplorer(_fileExplorerPath.value)
            }
            MainTab.DASHBOARD -> {
                stopConsolePolling()
                syncServerAndPlayitNow()
            }
        }
    }

    fun openWizard() {
        _showWizard.value = true
        verifyWizardInstallationState()
    }

    fun closeWizardToDashboard() {
        _showWizard.value = false
        loadServerProperties()
        refreshBackupsAndMounts()
        syncServerAndPlayitNow()
    }

    fun updateManualBedrockUrl(url: String) {
        _manualBedrockUrl.value = url
        prefs.manualBedrockUrl = url
    }

    // ==================== ASISTENTE DE 5 ETAPAS ====================

    fun verifyWizardInstallationState() {
        viewModelScope.launch(Dispatchers.IO) {
            val detected = SetupWizardManager.detectInstalledSteps(
                expectInstalled = prefs.isSetupCompleted
            ) ?: return@launch // Si Magisk aún no responde, conservar estado guardado sin falsos negativos

            var allDone = true
            _wizardSteps.update { current ->
                current.map { step ->
                    val ok = detected[step.id] == true
                    prefs.setStepCompleted(step.id.number, ok)
                    if (!ok) allDone = false
                    if (step.status == StepStatus.RUNNING) {
                        step
                    } else if (ok) {
                        step.copy(
                            status = StepStatus.SUCCESS,
                            summary = step.summary.ifBlank { "Verificado en el sistema" }
                        )
                    } else {
                        step.copy(
                            status = if (step.status == StepStatus.ERROR) StepStatus.ERROR else StepStatus.PENDING
                        )
                    }
                }
            }
            if (allDone) {
                prefs.isSetupCompleted = true
                _showWizard.value = false
            }
        }
    }

    fun runSingleWizardStep(stepId: WizardStepId) {
        if (_isWizardRunning.value) return
        viewModelScope.launch {
            _isWizardRunning.value = true
            executeStepInternal(stepId)
            _isWizardRunning.value = false
        }
    }

    fun runAllPendingWizardSteps() {
        if (_isWizardRunning.value) return
        viewModelScope.launch {
            _isWizardRunning.value = true
            for (stepId in WizardStepId.entries) {
                val currentState = _wizardSteps.value.first { it.id == stepId }
                if (currentState.status == StepStatus.SUCCESS) continue
                val ok = executeStepInternal(stepId)
                if (!ok) {
                    showMessage("Etapa ${stepId.number} detenida por error. Puedes reintentar solo esta etapa.")
                    break
                }
            }
            _isWizardRunning.value = false
            if (areAllWizardStepsComplete()) {
                prefs.isSetupCompleted = true
                showMessage("¡Instalación completa! Ya puedes administrar tu servidor Bedrock.")
            }
        }
    }

    private suspend fun executeStepInternal(stepId: WizardStepId): Boolean {
        updateStep(stepId) {
            it.copy(
                status = StepStatus.RUNNING,
                logs = listOf("[Etapa ${stepId.number}] Iniciando ${stepId.title}..."),
                summary = "Ejecutando..."
            )
        }

        val logAppender: (String) -> Unit = { line ->
            updateStep(stepId) { step ->
                val updatedLogs = (step.logs + line).takeLast(120)
                step.copy(logs = updatedLogs)
            }
        }

        val result = withContext(Dispatchers.IO) {
            when (stepId) {
                WizardStepId.ROOT_AND_SPACE -> SetupWizardManager.runStep1RootAndSpace(logAppender)
                WizardStepId.DEBIAN_ROOTFS -> SetupWizardManager.runStep2DebianRootfs(appContext, logAppender)
                WizardStepId.BOX64_AND_TMUX -> SetupWizardManager.runStep3Box64AndTmux(logAppender)
                WizardStepId.PLAYIT_TUNNEL -> SetupWizardManager.runStep4Playit(appContext, logAppender)
                WizardStepId.BEDROCK_SERVER -> SetupWizardManager.runStep5BedrockServer(
                    context = appContext,
                    manualZipUrl = _manualBedrockUrl.value.takeIf { it.isNotBlank() },
                    onLog = logAppender
                )
            }
        }

        return if (result.isSuccess) {
            val summary = result.getOrDefault("Completado")
            prefs.setStepCompleted(stepId.number, true)
            updateStep(stepId) {
                it.copy(status = StepStatus.SUCCESS, summary = summary)
            }
            if (areAllWizardStepsComplete()) {
                prefs.isSetupCompleted = true
            }
            true
        } else {
            val errMsg = result.exceptionOrNull()?.message ?: "Error desconocido"
            prefs.setStepCompleted(stepId.number, false)
            updateStep(stepId) {
                it.copy(
                    status = StepStatus.ERROR,
                    summary = errMsg,
                    logs = (it.logs + "ERROR: $errMsg").takeLast(120)
                )
            }
            false
        }
    }

    private fun updateStep(stepId: WizardStepId, transform: (WizardStepState) -> WizardStepState) {
        _wizardSteps.update { list ->
            list.map { if (it.id == stepId) transform(it) else it }
        }
    }

    fun areAllWizardStepsComplete(): Boolean {
        return _wizardSteps.value.all { it.status == StepStatus.SUCCESS }
    }

    // ==================== PANEL PRINCIPAL Y SERVICIO 24/7 ====================

    fun toggleServerStartStop() {
        when (serverState.value) {
            ServerRunState.RUNNING -> {
                BedrockForegroundService.sendAction(
                    appContext,
                    BedrockForegroundService.ACTION_STOP_SERVER_CLEAN
                )
                showMessage("Enviando 'stop' para apagado limpio...")
            }
            ServerRunState.STOPPED, ServerRunState.ERROR -> {
                BedrockForegroundService.sendAction(
                    appContext,
                    BedrockForegroundService.ACTION_START_SERVER
                )
                showMessage("Iniciando servidor Bedrock 24/7...")
            }
            else -> {
                showMessage("Espera a que finalice la operación actual.")
            }
        }
    }

    fun forceKillServer() {
        BedrockForegroundService.sendAction(
            appContext,
            BedrockForegroundService.ACTION_FORCE_KILL_SERVER
        )
        showMessage("Ejecutando cierre forzado de emergencia...")
    }

    fun togglePlayit(enable: Boolean) {
        val action = if (enable) {
            BedrockForegroundService.ACTION_START_PLAYIT
        } else {
            BedrockForegroundService.ACTION_STOP_PLAYIT
        }
        BedrockForegroundService.sendAction(appContext, action)
        showMessage(if (enable) "Iniciando túnel Playit.gg..." else "Deteniendo túnel Playit.gg...")
    }

    fun updateZeroTierNetworkId(rawInput: String) {
        val cleaned = ZeroTierController.sanitizeNetworkId(rawInput)
        _zeroTierNetworkId.value = cleaned
        prefs.zeroTierNetworkId = cleaned
    }

    fun toggleZeroTier(enable: Boolean) {
        if (enable) {
            val nwid = ZeroTierController.sanitizeNetworkId(_zeroTierNetworkId.value)
            if (!ZeroTierController.isValidNetworkId(nwid)) {
                showMessage("Ingresa un Network ID de ZeroTier válido (16 caracteres hexadecimales).")
                return
            }
            prefs.zeroTierNetworkId = nwid
            _zeroTierNetworkId.value = nwid
            if (!zeroTierStatus.value.isInstalled) {
                showMessage("ZeroTier no está instalado. Instálalo en la pestaña Mantenimiento.")
                return
            }
            BedrockForegroundService.sendAction(
                appContext,
                BedrockForegroundService.ACTION_START_ZEROTIER
            )
            showMessage("Iniciando ZeroTier One y uniéndose a $nwid...")
        } else {
            BedrockForegroundService.sendAction(
                appContext,
                BedrockForegroundService.ACTION_STOP_ZEROTIER
            )
            showMessage("Deteniendo ZeroTier One...")
        }
    }

    fun installZeroTier() {
        if (_isMaintenanceBusy.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isMaintenanceBusy.value = true
            _maintenanceLogs.value = listOf("Iniciando instalación de ZeroTier One en el chroot Debian...")
            val res = ZeroTierController.installZeroTier(::appendMaintenanceLog)
            ZeroTierController.refreshStatus(prefs.zeroTierNetworkId)
            if (res.isSuccess) {
                showMessage(res.getOrThrow())
            } else {
                showMessage(res.exceptionOrNull()?.message ?: "Error instalando ZeroTier")
            }
            _isMaintenanceBusy.value = false
        }
    }

    fun setAutoStartOnBoot(enabled: Boolean) {
        prefs.autoStartOnBoot = enabled
        _autoStartOnBoot.value = enabled
        showMessage(
            if (enabled) "Arranque automático al encender el teléfono activado"
            else "Arranque automático desactivado"
        )
    }

    private fun startMetricsAndStatusPolling() {
        viewModelScope.launch(Dispatchers.IO) {
            // Sincronización inicial rápida de sesiones reales
            syncServerAndPlayitInternal()

            var tick = 0
            while (isActive) {
                val sample = SystemMonitor.sampleMetrics(appContext)
                _metrics.value = sample

                if (tick % 2 == 0) {
                    syncServerAndPlayitInternal()
                }
                tick++
                delay(3000L)
            }
        }
    }

    private fun syncServerAndPlayitNow() {
        viewModelScope.launch(Dispatchers.IO) {
            syncServerAndPlayitInternal()
        }
    }

    private suspend fun syncServerAndPlayitInternal() {
        val currentState = ServerRuntimeState.serverState.value
        val alive = BedrockServerController.isBedrockSessionAlive()
        if (currentState != ServerRunState.STARTING &&
            currentState != ServerRunState.STOPPING &&
            currentState != ServerRunState.RESTARTING
        ) {
            ServerRuntimeState.updateServerState(
                if (alive) ServerRunState.RUNNING else ServerRunState.STOPPED
            )
        }
        PlayitController.refreshStatus()
        ZeroTierController.refreshStatus(prefs.zeroTierNetworkId)
    }

    // ==================== CONSOLA EN VIVO ====================

    private fun startConsolePolling() {
        if (consolePollJob?.isActive == true) return
        consolePollJob = viewModelScope.launch(Dispatchers.IO) {
            while (isActive) {
                val text = BedrockServerController.captureConsole(450)
                _consoleOutput.value = text
                delay(1500L)
            }
        }
    }

    private fun stopConsolePolling() {
        consolePollJob?.cancel()
        consolePollJob = null
    }

    fun refreshConsoleOnce() {
        viewModelScope.launch(Dispatchers.IO) {
            _consoleOutput.value = BedrockServerController.captureConsole(450)
        }
    }

    fun sendConsoleCommand(command: String) {
        val clean = command.trim().removePrefix("/").trim()
        if (clean.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val res = BedrockServerController.sendCommand(clean)
            if (res.isSuccess) {
                delay(400L)
                _consoleOutput.value = BedrockServerController.captureConsole(450)
            } else {
                showMessage(res.exceptionOrNull()?.message ?: "No se pudo enviar el comando")
            }
        }
    }

    fun addQuickCommand(command: String) {
        val clean = command.trim().removePrefix("/").trim()
        if (clean.isEmpty()) return
        val updated = (_quickCommands.value + clean).distinct()
        prefs.saveQuickCommands(updated)
        _quickCommands.value = updated
    }

    fun removeQuickCommand(command: String) {
        val updated = _quickCommands.value.filterNot { it == command }
        prefs.saveQuickCommands(updated)
        _quickCommands.value = prefs.getQuickCommands()
    }

    // ==================== AJUSTES server.properties ====================

    fun loadServerProperties() {
        viewModelScope.launch(Dispatchers.IO) {
            val res = ServerPropertiesManager.load()
            if (res.isSuccess) {
                val (raw, parsed) = res.getOrThrow()
                rawPropertiesText = raw
                _properties.value = parsed
                _propertiesLoaded.value = true
                _propertiesError.value = null
            } else {
                _propertiesLoaded.value = false
                _propertiesError.value = res.exceptionOrNull()?.message
            }
        }
    }

    fun updatePropertiesDraft(transform: (BedrockServerProperties) -> BedrockServerProperties) {
        _properties.update(transform)
    }

    fun saveProperties(restartServerAfter: Boolean) {
        if (_isSavingProperties.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isSavingProperties.value = true
            val res = ServerPropertiesManager.save(rawPropertiesText, _properties.value)
            if (res.isSuccess) {
                rawPropertiesText = res.getOrThrow()
                _propertiesLoaded.value = true
                _propertiesError.value = null
                if (restartServerAfter) {
                    val isRunning = BedrockServerController.isBedrockSessionAlive()
                    if (isRunning) {
                        BedrockForegroundService.sendAction(
                            appContext,
                            BedrockForegroundService.ACTION_RESTART_SERVER
                        )
                        showMessage("server.properties guardado. Reiniciando servidor limpiamente...")
                    } else {
                        showMessage("server.properties guardado (el servidor está detenido).")
                    }
                } else {
                    showMessage("server.properties guardado correctamente.")
                }
            } else {
                showMessage(res.exceptionOrNull()?.message ?: "Error guardando server.properties")
            }
            _isSavingProperties.value = false
        }
    }

    // ==================== MANTENIMIENTO Y RESPALDOS ====================

    fun refreshBackupsAndMounts() {
        viewModelScope.launch(Dispatchers.IO) {
            _backups.value = BackupManager.listBackups()
            _activeMounts.value = runCatching { ChrootManager.getActiveMounts() }.getOrDefault(emptyList())
        }
    }

    fun setDailyBackupEnabled(enabled: Boolean) {
        prefs.dailyBackupEnabled = enabled
        _dailyBackupEnabled.value = enabled
        DailyBackupScheduler.syncSchedule(appContext, enabled)
        showMessage(
            if (enabled) "Respaldo automático diario activado"
            else "Respaldo automático diario desactivado"
        )
    }

    fun setBackupRetentionCount(count: Int) {
        val clamped = count.coerceIn(1, 30)
        prefs.backupRetentionCount = clamped
        _backupRetentionCount.value = clamped
    }

    private fun appendMaintenanceLog(line: String) {
        _maintenanceLogs.update { (it + line).takeLast(120) }
    }

    fun runManualBackup() {
        if (_isMaintenanceBusy.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isMaintenanceBusy.value = true
            _maintenanceLogs.value = listOf("Iniciando respaldo seguro de mundos...")
            val res = BackupManager.createBackup(prefs, ::appendMaintenanceLog)
            _backups.value = BackupManager.listBackups()
            if (res.isSuccess) {
                showMessage("Respaldo creado: ${res.getOrThrow().fileName}")
            } else {
                showMessage(res.exceptionOrNull()?.message ?: "Error creando respaldo")
            }
            _isMaintenanceBusy.value = false
        }
    }

    fun deleteBackup(entry: BackupEntry) {
        viewModelScope.launch(Dispatchers.IO) {
            val res = BackupManager.deleteBackup(entry.fileName)
            _backups.value = BackupManager.listBackups()
            if (res.isSuccess) {
                showMessage("Respaldo eliminado: ${entry.fileName}")
            } else {
                showMessage(res.exceptionOrNull()?.message ?: "Error eliminando respaldo")
            }
        }
    }

    fun runBedrockUpdate() {
        if (_isMaintenanceBusy.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isMaintenanceBusy.value = true
            _maintenanceLogs.value = listOf("Iniciando actualización de Minecraft Bedrock Server...")
            val res = BedrockUpdater.updateBedrockServer(
                context = appContext,
                prefs = prefs,
                manualZipUrl = _manualBedrockUrl.value.takeIf { it.isNotBlank() },
                onLog = ::appendMaintenanceLog
            )
            if (res.isSuccess) {
                showMessage(res.getOrThrow())
                loadServerProperties()
            } else {
                showMessage(res.exceptionOrNull()?.message ?: "Error actualizando Bedrock")
            }
            _isMaintenanceBusy.value = false
        }
    }

    fun safeUnmountChroot() {
        if (_isMaintenanceBusy.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isMaintenanceBusy.value = true
            _maintenanceLogs.value = listOf("Verificando /proc/mounts y desmontando chroot de forma segura...")
            prefs.intentionalStop = true
            prefs.serverDesiredRunning = false
            val res = ChrootManager.safeUnmountAll(::appendMaintenanceLog)
            _activeMounts.value = runCatching { ChrootManager.getActiveMounts() }.getOrDefault(emptyList())
            syncServerAndPlayitInternal()
            if (res.isSuccess) {
                showMessage("Chroot desmontado de forma segura.")
            } else {
                showMessage(res.exceptionOrNull()?.message ?: "Error desmontando chroot")
            }
            _isMaintenanceBusy.value = false
        }
    }

    fun safeDeleteChrootAndResetWizard() {
        if (_isMaintenanceBusy.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isMaintenanceBusy.value = true
            _maintenanceLogs.value = listOf("Iniciando eliminación segura de /data/local/debian_bedrock...")
            prefs.intentionalStop = true
            prefs.serverDesiredRunning = false
            val res = ChrootManager.safeDeleteChroot(::appendMaintenanceLog)
            _activeMounts.value = runCatching { ChrootManager.getActiveMounts() }.getOrDefault(emptyList())
            if (res.isSuccess) {
                prefs.resetWizardSteps()
                _wizardSteps.value = WizardStepId.entries.map { WizardStepState(id = it) }
                ServerRuntimeState.updateServerState(ServerRunState.STOPPED, "Entorno eliminado")
                ServerRuntimeState.updatePlayitStatus(PlayitStatus(isRunning = false))
                ServerRuntimeState.updateZeroTierStatus(ZeroTierStatus())
                _fileExplorerPath.value = ""
                _fileExplorerItems.value = emptyList()
                showMessage("Entorno eliminado de forma segura. Abriendo asistente...")
                _showWizard.value = true
            } else {
                showMessage(res.exceptionOrNull()?.message ?: "Eliminación abortada por seguridad")
            }
            _isMaintenanceBusy.value = false
        }
    }

    // ==================== IMPORTAR MUNDO EXISTENTE ====================

    fun importWorldFromUri(
        uri: Uri,
        worldName: String,
        updateServerProperties: Boolean
    ) {
        if (_isMaintenanceBusy.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isMaintenanceBusy.value = true
            _maintenanceLogs.value = listOf("Iniciando importación de mundo existente...")
            val res = WorldImporter.importWorld(
                context = appContext,
                uri = uri,
                desiredWorldName = worldName,
                updateServerProperties = updateServerProperties,
                prefs = prefs,
                onLog = ::appendMaintenanceLog
            )
            if (res.isSuccess) {
                val info = res.getOrThrow()
                if (info.serverPropertiesUpdated) {
                    loadServerProperties()
                }
                refreshFileExplorer(_fileExplorerPath.value)
                syncServerAndPlayitInternal()
                val propNote = if (info.serverPropertiesUpdated) {
                    " y level-name actualizado en server.properties"
                } else {
                    ""
                }
                showMessage("Mundo '${info.worldName}' importado$propNote.")
            } else {
                showMessage(res.exceptionOrNull()?.message ?: "Error al importar el mundo")
            }
            _isMaintenanceBusy.value = false
        }
    }

    // ==================== EXPLORADOR DE ARCHIVOS (/opt/bedrock) ====================

    fun refreshFileExplorer(relativePath: String = _fileExplorerPath.value) {
        viewModelScope.launch(Dispatchers.IO) {
            _fileExplorerLoading.value = true
            val safeRel = runCatching { ServerFileManager.resolveSandboxedPath(relativePath).first }
                .getOrDefault("")
            val res = ServerFileManager.listDirectory(safeRel)
            if (res.isSuccess) {
                _fileExplorerPath.value = safeRel
                _fileExplorerItems.value = res.getOrThrow()
                _fileExplorerError.value = null
            } else {
                _fileExplorerError.value = res.exceptionOrNull()?.message ?: "Error listando archivos"
            }
            _fileExplorerLoading.value = false
        }
    }

    fun openFileExplorerDir(relativePath: String) {
        refreshFileExplorer(relativePath)
    }

    fun navigateUpFileExplorer() {
        val current = _fileExplorerPath.value
        if (current.isEmpty()) return
        val parent = ServerFileManager.getParentRelativePath(current)
        refreshFileExplorer(parent)
    }

    fun openTextFileForEditing(item: ServerFileItem) {
        if (item.isDirectory) return
        viewModelScope.launch(Dispatchers.IO) {
            val res = ServerFileManager.readTextFile(item.relativePath)
            if (res.isSuccess) {
                _editingFile.value = EditingFileState(
                    relativePath = item.relativePath,
                    fileName = item.name,
                    content = res.getOrThrow()
                )
            } else {
                showMessage(res.exceptionOrNull()?.message ?: "No se pudo abrir el archivo")
            }
        }
    }

    fun updateEditingFileContent(newContent: String) {
        _editingFile.update { it?.copy(content = newContent) }
    }

    fun dismissEditingFile() {
        _editingFile.value = null
    }

    fun saveEditingFile() {
        val current = _editingFile.value ?: return
        if (current.isSaving) return
        viewModelScope.launch(Dispatchers.IO) {
            _editingFile.update { it?.copy(isSaving = true) }
            val res = ServerFileManager.writeTextFile(current.relativePath, current.content)
            if (res.isSuccess) {
                _editingFile.value = null
                if (current.relativePath == "server.properties") {
                    loadServerProperties()
                }
                refreshFileExplorer(_fileExplorerPath.value)
                showMessage("Archivo guardado: ${current.fileName}")
            } else {
                _editingFile.update { it?.copy(isSaving = false) }
                showMessage(res.exceptionOrNull()?.message ?: "Error guardando ${current.fileName}")
            }
        }
    }

    fun uploadFileToCurrentDir(uri: Uri) {
        if (_isMaintenanceBusy.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isMaintenanceBusy.value = true
            val targetDir = _fileExplorerPath.value
            val res = ServerFileManager.uploadFileFromUri(appContext, uri, targetDir)
            if (res.isSuccess) {
                val uploadedName = res.getOrThrow()
                refreshFileExplorer(targetDir)
                showMessage("Archivo subido a /opt/bedrock${if (targetDir.isEmpty()) "" else "/$targetDir"}: $uploadedName")
            } else {
                showMessage(res.exceptionOrNull()?.message ?: "Error subiendo archivo")
            }
            _isMaintenanceBusy.value = false
        }
    }

    fun renameServerFile(item: ServerFileItem, newName: String) {
        if (_isMaintenanceBusy.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isMaintenanceBusy.value = true
            val res = ServerFileManager.renameEntry(item.relativePath, newName)
            if (res.isSuccess) {
                refreshFileExplorer(_fileExplorerPath.value)
                showMessage("Renombrado a: ${res.getOrThrow()}")
            } else {
                showMessage(res.exceptionOrNull()?.message ?: "No se pudo renombrar")
            }
            _isMaintenanceBusy.value = false
        }
    }

    fun deleteServerFile(item: ServerFileItem) {
        if (_isMaintenanceBusy.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isMaintenanceBusy.value = true
            val res = ServerFileManager.deleteEntry(item.relativePath)
            if (res.isSuccess) {
                refreshFileExplorer(_fileExplorerPath.value)
                showMessage("Eliminado: ${item.name}")
            } else {
                showMessage(res.exceptionOrNull()?.message ?: "No se pudo eliminar")
            }
            _isMaintenanceBusy.value = false
        }
    }
}
