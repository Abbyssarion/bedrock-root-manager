package com.abbyssarion.bedrockrootmanager

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.abbyssarion.bedrockrootmanager.ui.MainTab
import com.abbyssarion.bedrockrootmanager.ui.MainViewModel
import com.abbyssarion.bedrockrootmanager.ui.screens.ConsoleScreen
import com.abbyssarion.bedrockrootmanager.ui.screens.DashboardScreen
import com.abbyssarion.bedrockrootmanager.ui.screens.MaintenanceScreen
import com.abbyssarion.bedrockrootmanager.ui.screens.PropertiesScreen
import com.abbyssarion.bedrockrootmanager.ui.screens.SetupWizardScreen
import com.abbyssarion.bedrockrootmanager.ui.theme.BedrockRootManagerTheme
import com.abbyssarion.bedrockrootmanager.ui.theme.OpsColors

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* permiso gestionado opcionalmente por el usuario */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        requestNotificationPermissionIfNeeded()

        setContent {
            BedrockRootManagerTheme {
                BedrockManagerRootContent(viewModel = viewModel)
            }
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}

@Composable
private fun BedrockManagerRootContent(viewModel: MainViewModel) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    val showWizard by viewModel.showWizard.collectAsStateWithLifecycle()
    val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()
    val snackbarMessage by viewModel.snackbarMessage.collectAsStateWithLifecycle()

    LaunchedEffect(snackbarMessage) {
        snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeSnackbar()
        }
    }

    val copyToClipboard: (String, String) -> Unit = { label, text ->
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        viewModel.showMessage("$label copiado: $text")
    }

    if (showWizard) {
        val steps by viewModel.wizardSteps.collectAsStateWithLifecycle()
        val isRunning by viewModel.isWizardRunning.collectAsStateWithLifecycle()
        val manualUrl by viewModel.manualBedrockUrl.collectAsStateWithLifecycle()

        Scaffold(
            containerColor = OpsColors.Background,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                SetupWizardScreen(
                    steps = steps,
                    isRunning = isRunning,
                    manualBedrockUrl = manualUrl,
                    onManualUrlChange = viewModel::updateManualBedrockUrl,
                    onRunStep = viewModel::runSingleWizardStep,
                    onRunAllPending = viewModel::runAllPendingWizardSteps,
                    onVerifyState = viewModel::verifyWizardInstallationState,
                    onContinueToDashboard = viewModel::closeWizardToDashboard
                )
            }
        }
        return
    }

    val serverState by viewModel.serverState.collectAsStateWithLifecycle()
    val statusBanner by viewModel.statusBanner.collectAsStateWithLifecycle()
    val watchdogStatus by viewModel.watchdogStatus.collectAsStateWithLifecycle()
    val metrics by viewModel.metrics.collectAsStateWithLifecycle()
    val playitStatus by viewModel.playitStatus.collectAsStateWithLifecycle()
    val zeroTierStatus by viewModel.zeroTierStatus.collectAsStateWithLifecycle()
    val zeroTierNetworkId by viewModel.zeroTierNetworkId.collectAsStateWithLifecycle()
    val autoStartOnBoot by viewModel.autoStartOnBoot.collectAsStateWithLifecycle()
    val consoleOutput by viewModel.consoleOutput.collectAsStateWithLifecycle()
    val quickCommands by viewModel.quickCommands.collectAsStateWithLifecycle()
    val properties by viewModel.properties.collectAsStateWithLifecycle()
    val propertiesLoaded by viewModel.propertiesLoaded.collectAsStateWithLifecycle()
    val propertiesError by viewModel.propertiesError.collectAsStateWithLifecycle()
    val isSavingProperties by viewModel.isSavingProperties.collectAsStateWithLifecycle()
    val backups by viewModel.backups.collectAsStateWithLifecycle()
    val dailyBackupEnabled by viewModel.dailyBackupEnabled.collectAsStateWithLifecycle()
    val backupRetentionCount by viewModel.backupRetentionCount.collectAsStateWithLifecycle()
    val manualUrl by viewModel.manualBedrockUrl.collectAsStateWithLifecycle()
    val maintenanceLogs by viewModel.maintenanceLogs.collectAsStateWithLifecycle()
    val isMaintenanceBusy by viewModel.isMaintenanceBusy.collectAsStateWithLifecycle()
    val activeMounts by viewModel.activeMounts.collectAsStateWithLifecycle()
    val fileExplorerPath by viewModel.fileExplorerPath.collectAsStateWithLifecycle()
    val fileExplorerItems by viewModel.fileExplorerItems.collectAsStateWithLifecycle()
    val fileExplorerError by viewModel.fileExplorerError.collectAsStateWithLifecycle()
    val fileExplorerLoading by viewModel.fileExplorerLoading.collectAsStateWithLifecycle()
    val editingFile by viewModel.editingFile.collectAsStateWithLifecycle()

    Scaffold(
        containerColor = OpsColors.Background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            NavigationBar(
                containerColor = OpsColors.Surface,
                contentColor = OpsColors.TextPrimary
            ) {
                val tabs = listOf(
                    MainTab.DASHBOARD to Icons.Default.Dashboard,
                    MainTab.CONSOLE to Icons.Default.Terminal,
                    MainTab.PROPERTIES to Icons.Default.Tune,
                    MainTab.MAINTENANCE to Icons.Default.Build
                )
                tabs.forEach { (tab, icon) ->
                    NavigationBarItem(
                        selected = selectedTab == tab,
                        onClick = { viewModel.selectTab(tab) },
                        icon = { Icon(icon, contentDescription = tab.title) },
                        label = { Text(tab.title) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = OpsColors.Emerald,
                            selectedTextColor = OpsColors.Emerald,
                            indicatorColor = OpsColors.EmeraldContainer,
                            unselectedIconColor = OpsColors.TextSecondary,
                            unselectedTextColor = OpsColors.TextSecondary
                        )
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (selectedTab) {
                MainTab.DASHBOARD -> DashboardScreen(
                    serverState = serverState,
                    statusBanner = statusBanner,
                    watchdogStatus = watchdogStatus,
                    metrics = metrics,
                    serverPort = properties.serverPort,
                    playitStatus = playitStatus,
                    zeroTierStatus = zeroTierStatus,
                    zeroTierNetworkId = zeroTierNetworkId,
                    autoStartOnBoot = autoStartOnBoot,
                    onToggleServer = viewModel::toggleServerStartStop,
                    onForceKillServer = viewModel::forceKillServer,
                    onTogglePlayit = viewModel::togglePlayit,
                    onZeroTierNetworkIdChange = viewModel::updateZeroTierNetworkId,
                    onToggleZeroTier = viewModel::toggleZeroTier,
                    onToggleAutoStart = viewModel::setAutoStartOnBoot,
                    onCopyText = copyToClipboard
                )

                MainTab.CONSOLE -> ConsoleScreen(
                    serverState = serverState,
                    consoleOutput = consoleOutput,
                    quickCommands = quickCommands,
                    onSendCommand = viewModel::sendConsoleCommand,
                    onRefreshConsole = viewModel::refreshConsoleOnce,
                    onAddQuickCommand = viewModel::addQuickCommand,
                    onRemoveQuickCommand = viewModel::removeQuickCommand
                )

                MainTab.PROPERTIES -> PropertiesScreen(
                    properties = properties,
                    isLoaded = propertiesLoaded,
                    errorMessage = propertiesError,
                    isSaving = isSavingProperties,
                    onReload = viewModel::loadServerProperties,
                    onUpdateDraft = viewModel::updatePropertiesDraft,
                    onSaveOnly = { viewModel.saveProperties(restartServerAfter = false) },
                    onSaveAndRestart = { viewModel.saveProperties(restartServerAfter = true) }
                )

                MainTab.MAINTENANCE -> MaintenanceScreen(
                    serverState = serverState,
                    backups = backups,
                    dailyBackupEnabled = dailyBackupEnabled,
                    backupRetentionCount = backupRetentionCount,
                    manualBedrockUrl = manualUrl,
                    maintenanceLogs = maintenanceLogs,
                    isBusy = isMaintenanceBusy,
                    activeMounts = activeMounts,
                    fileExplorerPath = fileExplorerPath,
                    fileExplorerItems = fileExplorerItems,
                    fileExplorerError = fileExplorerError,
                    fileExplorerLoading = fileExplorerLoading,
                    editingFile = editingFile,
                    onImportWorld = viewModel::importWorldFromUri,
                    onRefreshFileExplorer = { viewModel.refreshFileExplorer() },
                    onOpenFileExplorerDir = viewModel::openFileExplorerDir,
                    onNavigateUpFileExplorer = viewModel::navigateUpFileExplorer,
                    onOpenTextFile = viewModel::openTextFileForEditing,
                    onUpdateEditingFileContent = viewModel::updateEditingFileContent,
                    onSaveEditingFile = viewModel::saveEditingFile,
                    onDismissEditingFile = viewModel::dismissEditingFile,
                    onUploadFileToCurrentDir = viewModel::uploadFileToCurrentDir,
                    onRenameServerFile = viewModel::renameServerFile,
                    onDeleteServerFile = viewModel::deleteServerFile,
                    onRunManualBackup = viewModel::runManualBackup,
                    onToggleDailyBackup = viewModel::setDailyBackupEnabled,
                    onChangeRetentionCount = viewModel::setBackupRetentionCount,
                    onDeleteBackup = viewModel::deleteBackup,
                    onManualUrlChange = viewModel::updateManualBedrockUrl,
                    onRunBedrockUpdate = viewModel::runBedrockUpdate,
                    zeroTierInstalled = zeroTierStatus.isInstalled,
                    onInstallZeroTier = viewModel::installZeroTier,
                    onOpenWizard = viewModel::openWizard,
                    onSafeUnmountChroot = viewModel::safeUnmountChroot,
                    onSafeDeleteChroot = viewModel::safeDeleteChrootAndResetWizard
                )
            }
        }
    }
}
