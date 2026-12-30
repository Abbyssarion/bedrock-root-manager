package com.abbyssarion.bedrockrootmanager.ui.screens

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
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.SystemUpdateAlt
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.abbyssarion.bedrockrootmanager.backup.BackupEntry
import com.abbyssarion.bedrockrootmanager.core.ChrootConstants
import com.abbyssarion.bedrockrootmanager.ui.theme.MonoTextStyle
import com.abbyssarion.bedrockrootmanager.ui.theme.OpsColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun MaintenanceScreen(
    backups: List<BackupEntry>,
    dailyBackupEnabled: Boolean,
    backupRetentionCount: Int,
    manualBedrockUrl: String,
    maintenanceLogs: List<String>,
    isBusy: Boolean,
    activeMounts: List<String>,
    onRunManualBackup: () -> Unit,
    onToggleDailyBackup: (Boolean) -> Unit,
    onChangeRetentionCount: (Int) -> Unit,
    onDeleteBackup: (BackupEntry) -> Unit,
    onManualUrlChange: (String) -> Unit,
    onRunBedrockUpdate: () -> Unit,
    onOpenWizard: () -> Unit,
    onSafeUnmountChroot: () -> Unit,
    onSafeDeleteChroot: () -> Unit
) {
    var showManualUrl by remember { mutableStateOf(manualBedrockUrl.isNotBlank()) }
    var backupToDelete by remember { mutableStateOf<BackupEntry?>(null) }
    var showUnmountConfirm by remember { mutableStateOf(false) }
    var showDeleteChrootConfirm by remember { mutableStateOf(false) }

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

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(OpsColors.Background),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Respaldos seguros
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

        // 2. Actualizador de Bedrock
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

        // 3. Log en vivo de mantenimiento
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

        // 4. Entorno Chroot y Zona de Peligro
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
