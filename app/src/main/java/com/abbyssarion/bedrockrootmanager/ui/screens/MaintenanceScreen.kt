package com.abbyssarion.bedrockrootmanager.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SystemUpdateAlt
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.abbyssarion.bedrockrootmanager.backup.BackupEntry
import com.abbyssarion.bedrockrootmanager.backup.WorldImporter
import com.abbyssarion.bedrockrootmanager.core.ChrootConstants
import com.abbyssarion.bedrockrootmanager.files.ServerFileItem
import com.abbyssarion.bedrockrootmanager.files.ServerFileManager
import com.abbyssarion.bedrockrootmanager.server.ServerRunState
import com.abbyssarion.bedrockrootmanager.ui.EditingFileState
import com.abbyssarion.bedrockrootmanager.ui.theme.MonoTextStyle
import com.abbyssarion.bedrockrootmanager.ui.theme.OpsColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private data class PendingWorldImport(
    val uri: Uri,
    val displayFileName: String,
    val suggestedWorldName: String
)

@Composable
fun MaintenanceScreen(
    serverState: ServerRunState,
    backups: List<BackupEntry>,
    dailyBackupEnabled: Boolean,
    backupRetentionCount: Int,
    manualBedrockUrl: String,
    maintenanceLogs: List<String>,
    isBusy: Boolean,
    activeMounts: List<String>,
    fileExplorerPath: String,
    fileExplorerItems: List<ServerFileItem>,
    fileExplorerError: String?,
    fileExplorerLoading: Boolean,
    editingFile: EditingFileState?,
    onImportWorld: (uri: Uri, worldName: String, updateServerProperties: Boolean) -> Unit,
    onRefreshFileExplorer: () -> Unit,
    onOpenFileExplorerDir: (String) -> Unit,
    onNavigateUpFileExplorer: () -> Unit,
    onOpenTextFile: (ServerFileItem) -> Unit,
    onUpdateEditingFileContent: (String) -> Unit,
    onSaveEditingFile: () -> Unit,
    onDismissEditingFile: () -> Unit,
    onUploadFileToCurrentDir: (Uri) -> Unit,
    onRenameServerFile: (ServerFileItem, String) -> Unit,
    onDeleteServerFile: (ServerFileItem) -> Unit,
    onRunManualBackup: () -> Unit,
    onToggleDailyBackup: (Boolean) -> Unit,
    onChangeRetentionCount: (Int) -> Unit,
    onDeleteBackup: (BackupEntry) -> Unit,
    onManualUrlChange: (String) -> Unit,
    onRunBedrockUpdate: () -> Unit,
    zeroTierInstalled: Boolean,
    onInstallZeroTier: () -> Unit,
    onOpenWizard: () -> Unit,
    onSafeUnmountChroot: () -> Unit,
    onSafeDeleteChroot: () -> Unit
) {
    val context = LocalContext.current

    var showManualUrl by remember { mutableStateOf(manualBedrockUrl.isNotBlank()) }
    var backupToDelete by remember { mutableStateOf<BackupEntry?>(null) }
    var showUnmountConfirm by remember { mutableStateOf(false) }
    var showDeleteChrootConfirm by remember { mutableStateOf(false) }

    // Estado de importación de mundo (.mcworld / .zip)
    var pendingImport by remember { mutableStateOf<PendingWorldImport?>(null) }
    var importWorldNameDraft by remember { mutableStateOf("") }
    var importUpdateLevelName by remember { mutableStateOf(true) }

    // Estado de diálogos del explorador de archivos
    var fileToRename by remember { mutableStateOf<ServerFileItem?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    var fileToDelete by remember { mutableStateOf<ServerFileItem?>(null) }

    // Selector de archivos Android para Importar Mundo (.mcworld o .zip)
    val worldPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val displayName = WorldImporter.getDisplayName(context, uri)
            val suggested = WorldImporter.sanitizeWorldName(displayName)
            importWorldNameDraft = suggested
            importUpdateLevelName = true
            pendingImport = PendingWorldImport(
                uri = uri,
                displayFileName = displayName,
                suggestedWorldName = suggested
            )
        }
    }

    // Selector de archivos Android para subir un archivo individual a la carpeta actual de /opt/bedrock
    val fileUploadLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            onUploadFileToCurrentDir(uri)
        }
    }

    // ==================== DIÁLOGOS DE CONFIRMACIÓN Y EDICIÓN ====================

    // Diálogo de confirmación para Importar Mundo Existente
    pendingImport?.let { req ->
        val isServerRunning = serverState == ServerRunState.RUNNING ||
            serverState == ServerRunState.STARTING ||
            serverState == ServerRunState.RESTARTING

        AlertDialog(
            onDismissRequest = { pendingImport = null },
            icon = { Icon(Icons.Default.Public, contentDescription = null, tint = OpsColors.Emerald) },
            title = { Text("Confirmar importación de mundo") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Archivo: ${req.displayFileName}",
                        style = MonoTextStyle,
                        color = OpsColors.Sky
                    )
                    if (isServerRunning) {
                        Surface(
                            color = OpsColors.AmberContainer,
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, OpsColors.Amber.copy(alpha = 0.6f))
                        ) {
                            Text(
                                text = "El servidor está encendido. Al confirmar, se ejecutará un apagado limpio ('stop') antes de copiar el mundo.",
                                style = MaterialTheme.typography.bodySmall,
                                color = OpsColors.Amber,
                                modifier = Modifier.padding(8.dp)
                            )
                        }
                    }
                    OutlinedTextField(
                        value = importWorldNameDraft,
                        onValueChange = { importWorldNameDraft = it },
                        label = { Text("Nombre de carpeta en worlds/") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = "Destino: /opt/bedrock/worlds/${WorldImporter.sanitizeWorldName(importWorldNameDraft)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = OpsColors.TextSecondary
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = "Activar en server.properties",
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                text = "Actualiza 'level-name' al mundo importado.",
                                style = MaterialTheme.typography.bodySmall,
                                color = OpsColors.TextSecondary
                            )
                        }
                        Switch(
                            checked = importUpdateLevelName,
                            onCheckedChange = { importUpdateLevelName = it }
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val safeName = WorldImporter.sanitizeWorldName(importWorldNameDraft)
                        val selectedUri = req.uri
                        val updateProps = importUpdateLevelName
                        pendingImport = null
                        onImportWorld(selectedUri, safeName, updateProps)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = OpsColors.Emerald,
                        contentColor = Color(0xFF04220E)
                    )
                ) {
                    Text(
                        text = if (isServerRunning) "Detener e importar" else "Importar mundo",
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingImport = null }) {
                    Text("Cancelar")
                }
            }
        )
    }

    // Diálogo Editor de Archivos de Texto (/opt/bedrock)
    editingFile?.let { fileState ->
        AlertDialog(
            onDismissRequest = { if (!fileState.isSaving) onDismissEditingFile() },
            title = {
                Column {
                    Text(text = fileState.fileName, style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "/opt/bedrock/${fileState.relativePath}",
                        style = MaterialTheme.typography.bodySmall,
                        color = OpsColors.TextSecondary
                    )
                }
            },
            text = {
                OutlinedTextField(
                    value = fileState.content,
                    onValueChange = onUpdateEditingFileContent,
                    textStyle = MonoTextStyle,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(300.dp)
                )
            },
            confirmButton = {
                Button(
                    onClick = onSaveEditingFile,
                    enabled = !fileState.isSaving,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = OpsColors.Emerald,
                        contentColor = Color(0xFF04220E)
                    )
                ) {
                    Text(
                        text = if (fileState.isSaving) "Guardando..." else "Guardar",
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = onDismissEditingFile,
                    enabled = !fileState.isSaving
                ) {
                    Text("Cerrar")
                }
            }
        )
    }

    // Diálogo Renombrar archivo/carpeta
    fileToRename?.let { target ->
        AlertDialog(
            onDismissRequest = { fileToRename = null },
            title = { Text("Renombrar ${if (target.isDirectory) "carpeta" else "archivo"}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Actual: ${target.name}",
                        style = MaterialTheme.typography.bodySmall,
                        color = OpsColors.TextSecondary
                    )
                    OutlinedTextField(
                        value = renameDraft,
                        onValueChange = { renameDraft = it },
                        label = { Text("Nuevo nombre") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = renameDraft.trim()
                        if (trimmed.isNotEmpty() && trimmed != target.name) {
                            fileToRename = null
                            onRenameServerFile(target, trimmed)
                        }
                    },
                    enabled = renameDraft.trim().isNotEmpty() && renameDraft.trim() != target.name
                ) {
                    Text("Renombrar")
                }
            },
            dismissButton = {
                TextButton(onClick = { fileToRename = null }) { Text("Cancelar") }
            }
        )
    }

    // Diálogo Eliminar archivo/carpeta dentro de /opt/bedrock
    fileToDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { fileToDelete = null },
            icon = { Icon(Icons.Default.Warning, contentDescription = null, tint = OpsColors.Crimson) },
            title = { Text("¿Eliminar ${if (target.isDirectory) "carpeta" else "archivo"}?") },
            text = {
                Text(
                    "Se eliminará permanentemente '/opt/bedrock/${target.relativePath}'" +
                        if (target.isDirectory) " y todo su contenido." else "."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        fileToDelete = null
                        onDeleteServerFile(target)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = OpsColors.Crimson)
                ) {
                    Text("Eliminar")
                }
            },
            dismissButton = {
                TextButton(onClick = { fileToDelete = null }) { Text("Cancelar") }
            }
        )
    }

    // Diálogo confirmación borrar respaldo individual
    backupToDelete?.let { entry ->
        AlertDialog(
            onDismissRequest = { backupToDelete = null },
            title = { Text("¿Eliminar respaldo?") },
            text = { Text("Se borrará permanentemente el archivo ${entry.fileName}.") },
            confirmButton = {
                Button(
                    onClick = {
                        backupToDelete = null
                        onDeleteBackup(entry)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = OpsColors.Crimson)
                ) {
                    Text("Eliminar")
                }
            },
            dismissButton = {
                TextButton(onClick = { backupToDelete = null }) { Text("Cancelar") }
            }
        )
    }

    // Diálogo confirmación desmontar chroot
    if (showUnmountConfirm) {
        AlertDialog(
            onDismissRequest = { showUnmountConfirm = false },
            title = { Text("¿Desmontar entorno chroot?") },
            text = {
                Text(
                    "Se detendrán los procesos dentro de ${ChrootConstants.CHROOT_DIR} y se desmontarán " +
                        "de forma segura todos los puntos listados en /proc/mounts."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showUnmountConfirm = false
                        onSafeUnmountChroot()
                    }
                ) {
                    Text("Desmontar")
                }
            },
            dismissButton = {
                TextButton(onClick = { showUnmountConfirm = false }) { Text("Cancelar") }
            }
        )
    }

    // Diálogo confirmación destructiva: eliminar/reinstalar entorno chroot
    if (showDeleteChrootConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteChrootConfirm = false },
            icon = { Icon(Icons.Default.Warning, contentDescription = null, tint = OpsColors.Crimson) },
            title = { Text("¿Eliminar entorno y reinstalar?") },
            text = {
                Text(
                    "ACCIÓN DESTRUCTIVA: Se verificarán y desmontarán primero todos los montajes activos en /proc/mounts " +
                        "y luego se borrará completamente ${ChrootConstants.CHROOT_DIR} (incluyendo mundos no respaldados). " +
                        "Tus respaldos en ${ChrootConstants.HOST_BACKUP_DIR} NO se tocarán.\n\n" +
                        "¿Confirmas que deseas eliminar el entorno?"
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteChrootConfirm = false
                        onSafeDeleteChroot()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = OpsColors.Crimson)
                ) {
                    Text("Sí, eliminar entorno")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteChrootConfirm = false }) { Text("Cancelar") }
            }
        )
    }

    // ==================== CONTENIDO PRINCIPAL DE MANTENIMIENTO ====================

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(OpsColors.Background),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Importar Mundo Existente (.mcworld / .zip)
        item {
            OpsCard(title = "Importar Mundo Existente") {
                Surface(
                    color = OpsColors.EmeraldContainer,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, OpsColors.Emerald.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Puedes cargar cualquier mundo exportado desde Minecraft (.mcworld o .zip). " +
                            "La app valida 'level.dat' y la carpeta 'db/', lo instala en worlds/ y puede activar " +
                            "automáticamente el mundo en server.properties.",
                        style = MaterialTheme.typography.bodySmall,
                        color = OpsColors.TextPrimary,
                        modifier = Modifier.padding(10.dp)
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = { worldPickerLauncher.launch(arrayOf("*/*")) },
                    enabled = !isBusy,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = OpsColors.Emerald,
                        contentColor = Color(0xFF04220E)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Public, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isBusy) "Operación en curso..." else "Seleccionar archivo .mcworld o .zip",
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        // 2. Explorador de Archivos del Servidor (restringido a /opt/bedrock)
        item {
            OpsCard(title = "Explorador de Archivos del Servidor") {
                Text(
                    text = "Acceso seguro restringido únicamente a ${ChrootConstants.CHROOT_SERVER_DIR} " +
                        "(sin acceso a / ni /sdcard). Toca carpetas para explorar o archivos de texto para editarlos.",
                    style = MaterialTheme.typography.bodySmall,
                    color = OpsColors.TextSecondary
                )
                Spacer(modifier = Modifier.height(10.dp))

                // Barra de ruta actual + botones de navegación y subida
                val currentBreadcrumb = if (fileExplorerPath.isEmpty()) {
                    "/opt/bedrock"
                } else {
                    "/opt/bedrock/$fileExplorerPath"
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(OpsColors.SurfaceVariant, RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onNavigateUpFileExplorer,
                        enabled = fileExplorerPath.isNotEmpty() && !fileExplorerLoading && !isBusy,
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Subir carpeta",
                            tint = if (fileExplorerPath.isNotEmpty()) OpsColors.Sky else OpsColors.TextSecondary
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = currentBreadcrumb,
                        style = MonoTextStyle,
                        color = OpsColors.Sky,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = onRefreshFileExplorer,
                        enabled = !fileExplorerLoading,
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Actualizar carpeta",
                            tint = OpsColors.TextPrimary
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                OutlinedButton(
                    onClick = { fileUploadLauncher.launch(arrayOf("*/*")) },
                    enabled = !isBusy && !fileExplorerLoading,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Subir archivo a esta carpeta")
                }

                Spacer(modifier = Modifier.height(8.dp))

                when {
                    fileExplorerLoading -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(vertical = 8.dp)
                        ) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = OpsColors.Sky,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Cargando archivos...",
                                style = MaterialTheme.typography.bodySmall,
                                color = OpsColors.TextSecondary
                            )
                        }
                    }

                    !fileExplorerError.isNullOrBlank() -> {
                        Text(
                            text = fileExplorerError,
                            style = MaterialTheme.typography.bodySmall,
                            color = OpsColors.Amber
                        )
                    }

                    fileExplorerItems.isEmpty() -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(vertical = 6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.FolderOpen,
                                contentDescription = null,
                                tint = OpsColors.TextSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Carpeta vacía.",
                                style = MaterialTheme.typography.bodySmall,
                                color = OpsColors.TextSecondary
                            )
                        }
                    }

                    else -> {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            fileExplorerItems.forEach { item ->
                                ServerFileRow(
                                    item = item,
                                    enabled = !isBusy,
                                    onPrimaryClick = {
                                        if (item.isDirectory) {
                                            onOpenFileExplorerDir(item.relativePath)
                                        } else {
                                            onOpenTextFile(item)
                                        }
                                    },
                                    onRenameClick = {
                                        renameDraft = item.name
                                        fileToRename = item
                                    },
                                    onDeleteClick = {
                                        fileToDelete = item
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        // 3. Log en vivo de mantenimiento (importación, respaldos, actualizaciones, chroot)
        if (maintenanceLogs.isNotEmpty()) {
            item {
                OpsCard(title = "Registro de Mantenimiento") {
                    val logScroll = rememberScrollState()
                    LaunchedEffect(maintenanceLogs.size) {
                        logScroll.scrollTo(logScroll.maxValue)
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 80.dp, max = 180.dp)
                            .background(OpsColors.ConsoleBg, RoundedCornerShape(6.dp))
                            .padding(8.dp)
                            .verticalScroll(logScroll)
                    ) {
                        Text(
                            text = maintenanceLogs.joinToString("\n"),
                            style = MonoTextStyle
                        )
                    }
                }
            }
        }

        // 4. Respaldos seguros
        item {
            OpsCard(title = "Respaldos Seguros del Mundo") {
                Text(
                    text = "Envía 'save hold' -> comprime worlds/ desde fuera del chroot hacia ${ChrootConstants.HOST_BACKUP_DIR} -> envía 'save resume'.",
                    style = MaterialTheme.typography.bodySmall,
                    color = OpsColors.TextSecondary
                )
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = onRunManualBackup,
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Backup, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(if (isBusy) "Operación en curso..." else "Crear respaldo manual ahora")
                }

                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        Text(text = "Respaldo automático diario", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = "Ejecuta un respaldo seguro cada 24 horas en segundo plano.",
                            style = MaterialTheme.typography.bodySmall,
                            color = OpsColors.TextSecondary
                        )
                    }
                    Switch(
                        checked = dailyBackupEnabled,
                        onCheckedChange = onToggleDailyBackup
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Retención automática (conservar últimos):",
                        style = MaterialTheme.typography.bodySmall,
                        color = OpsColors.TextPrimary
                    )
                    Text(
                        text = "$backupRetentionCount respaldos",
                        style = MaterialTheme.typography.labelMedium,
                        color = OpsColors.Emerald,
                        fontWeight = FontWeight.Bold
                    )
                }
                Slider(
                    value = backupRetentionCount.toFloat(),
                    onValueChange = { onChangeRetentionCount(it.roundToInt()) },
                    valueRange = 1f..20f,
                    steps = 18
                )

                HorizontalDivider(color = OpsColors.Border, modifier = Modifier.padding(vertical = 8.dp))

                Text(
                    text = "Respaldos guardados (${backups.size}):",
                    style = MaterialTheme.typography.labelMedium,
                    color = OpsColors.TextSecondary
                )
                Spacer(modifier = Modifier.height(6.dp))
                if (backups.isEmpty()) {
                    Text(
                        text = "Aún no hay respaldos en ${ChrootConstants.HOST_BACKUP_DIR}.",
                        style = MaterialTheme.typography.bodySmall,
                        color = OpsColors.TextSecondary
                    )
                } else {
                    val dateFormat = remember { SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()) }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        backups.forEach { entry ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(OpsColors.SurfaceVariant, RoundedCornerShape(6.dp))
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = entry.fileName,
                                        style = MonoTextStyle,
                                        color = OpsColors.TextPrimary
                                    )
                                    val sizeMb = entry.sizeBytes / (1024.0 * 1024.0)
                                    val dateStr = dateFormat.format(Date(entry.modifiedEpochSec * 1000L))
                                    Text(
                                        text = String.format("%s · %.2f MB", dateStr, sizeMb),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = OpsColors.TextSecondary
                                    )
                                }
                                IconButton(
                                    onClick = { backupToDelete = entry },
                                    enabled = !isBusy
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Delete,
                                        contentDescription = "Eliminar respaldo",
                                        tint = OpsColors.Crimson
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 5. Actualizador de Bedrock
        item {
            OpsCard(title = "Actualizador de Minecraft Bedrock") {
                Text(
                    text = "Descarga la última versión oficial con cabeceras anti-bloqueo 403 y actualiza los binarios " +
                        "conservando intactos worlds/, server.properties, allowlist.json y permissions.json.",
                    style = MaterialTheme.typography.bodySmall,
                    color = OpsColors.TextSecondary
                )
                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showManualUrl = !showManualUrl }
                        .padding(vertical = 4.dp)
                ) {
                    Icon(
                        imageVector = if (showManualUrl) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null,
                        tint = OpsColors.Sky,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Usar enlace manual .zip (Plan B)",
                        style = MaterialTheme.typography.labelMedium,
                        color = OpsColors.Sky
                    )
                }

                if (showManualUrl) {
                    OutlinedTextField(
                        value = manualBedrockUrl,
                        onValueChange = onManualUrlChange,
                        label = { Text("Enlace directo .zip (opcional)") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp)
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = onRunBedrockUpdate,
                    enabled = !isBusy,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = OpsColors.Sky,
                        contentColor = Color(0xFF041D29)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.SystemUpdateAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Actualizar servidor Bedrock", fontWeight = FontWeight.Bold)
                }
            }
        }

        // 6. Red Privada ZeroTier One (Instalación en chroot)
        item {
            OpsCard(title = "Red Privada ZeroTier One") {
                Text(
                    text = if (zeroTierInstalled) {
                        "Estado: Instalado en el chroot Debian (/usr/sbin/zerotier-one). Puedes activarlo y unirte a tu red desde el Panel Principal."
                    } else {
                        "Estado: No instalado. Instala ZeroTier One dentro del chroot Debian Bookworm ARM64 para jugar con baja latencia sin abrir puertos."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (zeroTierInstalled) OpsColors.Emerald else OpsColors.TextSecondary
                )
                Spacer(modifier = Modifier.height(10.dp))
                if (zeroTierInstalled) {
                    OutlinedButton(
                        onClick = onInstallZeroTier,
                        enabled = !isBusy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (isBusy) "Operación en curso..." else "Reinstalar / Actualizar ZeroTier")
                    }
                } else {
                    Button(
                        onClick = onInstallZeroTier,
                        enabled = !isBusy,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = OpsColors.Emerald,
                            contentColor = Color(0xFF04220E)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Public, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (isBusy) "Instalando..." else "Instalar ZeroTier",
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        // 7. Entorno Chroot y Zona de Peligro
        item {
            OpsCard(title = "Entorno Chroot y Zona de Peligro") {
                Text(
                    text = "Ruta fija: ${ChrootConstants.CHROOT_DIR}",
                    style = MonoTextStyle,
                    color = OpsColors.TextPrimary
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = if (activeMounts.isEmpty()) {
                        "Montajes activos (/proc/mounts): Ninguno"
                    } else {
                        "Montajes activos (/proc/mounts): ${activeMounts.joinToString(", ")}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = OpsColors.TextSecondary
                )

                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onOpenWizard,
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Abrir Asistente de Configuración (5 etapas)")
                }

                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { showUnmountConfirm = true },
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Desmontar chroot de forma segura")
                }

                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { showDeleteChrootConfirm = true },
                    enabled = !isBusy,
                    border = BorderStroke(1.dp, OpsColors.Crimson),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = OpsColors.Crimson),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.DeleteForever, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Eliminar / Reinstalar entorno chroot")
                }
            }
        }
    }
}

@Composable
private fun ServerFileRow(
    item: ServerFileItem,
    enabled: Boolean,
    onPrimaryClick: () -> Unit,
    onRenameClick: () -> Unit,
    onDeleteClick: () -> Unit
) {
    val isEditableText = !item.isDirectory && ServerFileManager.isLikelyEditableTextFile(item.name)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(OpsColors.SurfaceVariant, RoundedCornerShape(6.dp))
            .clickable(enabled = enabled) { onPrimaryClick() }
            .padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = when {
                item.isDirectory -> Icons.Default.Folder
                isEditableText -> Icons.Default.Description
                else -> Icons.AutoMirrored.Filled.InsertDriveFile
            },
            contentDescription = null,
            tint = when {
                item.isDirectory -> OpsColors.Amber
                isEditableText -> OpsColors.Sky
                else -> OpsColors.TextSecondary
            },
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.name,
                style = MonoTextStyle,
                color = OpsColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val subtitle = if (item.isDirectory) {
                "Carpeta"
            } else {
                val sizeLabel = formatReadableBytes(item.sizeBytes)
                if (isEditableText) "$sizeLabel · Tocar para editar" else sizeLabel
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = OpsColors.TextSecondary
            )
        }
        IconButton(
            onClick = onRenameClick,
            enabled = enabled,
            modifier = Modifier.size(34.dp)
        ) {
            Icon(
                imageVector = Icons.Default.DriveFileRenameOutline,
                contentDescription = "Renombrar",
                tint = OpsColors.TextSecondary,
                modifier = Modifier.size(18.dp)
            )
        }
        IconButton(
            onClick = onDeleteClick,
            enabled = enabled,
            modifier = Modifier.size(34.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Delete,
                contentDescription = "Eliminar",
                tint = OpsColors.Crimson,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

private fun formatReadableBytes(bytes: Long): String {
    return when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> String.format("%.1f KB", bytes / 1024.0)
        else -> String.format("%.2f MB", bytes / (1024.0 * 1024.0))
    }
}
