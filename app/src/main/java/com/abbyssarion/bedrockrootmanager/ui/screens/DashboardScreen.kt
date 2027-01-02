package com.abbyssarion.bedrockrootmanager.ui.screens

import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.abbyssarion.bedrockrootmanager.monitor.SystemMetrics
import com.abbyssarion.bedrockrootmanager.server.PlayitStatus
import com.abbyssarion.bedrockrootmanager.server.ServerRunState
import com.abbyssarion.bedrockrootmanager.server.WatchdogStatus
import com.abbyssarion.bedrockrootmanager.server.ZeroTierController
import com.abbyssarion.bedrockrootmanager.server.ZeroTierStatus
import com.abbyssarion.bedrockrootmanager.ui.theme.MonoTextStyle
import com.abbyssarion.bedrockrootmanager.ui.theme.OpsColors

@Composable
fun DashboardScreen(
    serverState: ServerRunState,
    statusBanner: String,
    watchdogStatus: WatchdogStatus,
    metrics: SystemMetrics,
    serverPort: Int,
    playitStatus: PlayitStatus,
    zeroTierStatus: ZeroTierStatus,
    zeroTierNetworkId: String,
    autoStartOnBoot: Boolean,
    onToggleServer: () -> Unit,
    onForceKillServer: () -> Unit,
    onTogglePlayit: (Boolean) -> Unit,
    onZeroTierNetworkIdChange: (String) -> Unit,
    onToggleZeroTier: (Boolean) -> Unit,
    onToggleAutoStart: (Boolean) -> Unit,
    onCopyText: (label: String, text: String) -> Unit
) {
    val context = LocalContext.current
    var showForceKillDialog by remember { mutableStateOf(false) }

    val pm = remember { context.getSystemService(PowerManager::class.java) }
    val ignoringBattery = pm?.isIgnoringBatteryOptimizations(context.packageName) == true

    if (showForceKillDialog) {
        AlertDialog(
            onDismissRequest = { showForceKillDialog = false },
            icon = { Icon(Icons.Default.Warning, contentDescription = null, tint = OpsColors.Crimson) },
            title = { Text("¿Forzar cierre de emergencia?") },
            text = {
                Text(
                    "Esta acción mata inmediatamente los procesos box64 y bedrock_server sin guardar el mundo. " +
                        "Úsala solo si el servidor se congeló y no responde al apagado limpio."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showForceKillDialog = false
                        onForceKillServer()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = OpsColors.Crimson)
                ) {
                    Text("Forzar cierre")
                }
            },
            dismissButton = {
                TextButton(onClick = { showForceKillDialog = false }) {
                    Text("Cancelar")
                }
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
        // 1. Control del servidor
        item {
            ServerControlCard(
                serverState = serverState,
                statusBanner = statusBanner,
                watchdogStatus = watchdogStatus,
                ignoringBattery = ignoringBattery,
                onToggleServer = onToggleServer,
                onRequestForceKill = { showForceKillDialog = true },
                onRequestBatteryExemption = {
                    val intent = Intent(
                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:${context.packageName}")
                    )
                    runCatching { context.startActivity(intent) }
                }
            )
        }

        // 2. Monitor en tiempo real
        item {
            SystemMonitorCard(metrics = metrics)
        }

        // 3. Red y Acceso (Wi-Fi local + Playit.gg)
        item {
            NetworkAndPlayitCard(
                localIp = metrics.localWifiIp,
                serverPort = serverPort,
                playitStatus = playitStatus,
                onTogglePlayit = onTogglePlayit,
                onCopyText = onCopyText,
                onOpenUrl = { url ->
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    }
                }
            )
        }

        // 4. Red Privada ZeroTier (Baja Latencia)
        item {
            ZeroTierPrivateNetworkCard(
                zeroTierStatus = zeroTierStatus,
                networkId = zeroTierNetworkId,
                serverPort = serverPort,
                onNetworkIdChange = onZeroTierNetworkIdChange,
                onToggleZeroTier = onToggleZeroTier,
                onCopyText = onCopyText
            )
        }

        // 5. Arranque automático al encender
        item {
            OpsCard(title = "Arranque automático (24/7)") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "Iniciar al encender el teléfono",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "Arranca automáticamente el servicio persistente y el servidor tras un reinicio (BOOT_COMPLETED).",
                            style = MaterialTheme.typography.bodySmall,
                            color = OpsColors.TextSecondary
                        )
                    }
                    Switch(
                        checked = autoStartOnBoot,
                        onCheckedChange = onToggleAutoStart
                    )
                }
            }
        }
    }
}

@Composable
private fun ServerControlCard(
    serverState: ServerRunState,
    statusBanner: String,
    watchdogStatus: WatchdogStatus,
    ignoringBattery: Boolean,
    onToggleServer: () -> Unit,
    onRequestForceKill: () -> Unit,
    onRequestBatteryExemption: () -> Unit
) {
    val (badgeColor, badgeBg) = when (serverState) {
        ServerRunState.RUNNING -> OpsColors.Emerald to OpsColors.EmeraldContainer
        ServerRunState.STARTING, ServerRunState.STOPPING, ServerRunState.RESTARTING ->
            OpsColors.Amber to OpsColors.AmberContainer
        ServerRunState.ERROR -> OpsColors.Crimson to OpsColors.CrimsonContainer
        ServerRunState.STOPPED -> OpsColors.TextSecondary to OpsColors.SurfaceVariant
    }

    val isBusy = serverState == ServerRunState.STARTING ||
        serverState == ServerRunState.STOPPING ||
        serverState == ServerRunState.RESTARTING

    OpsCard(title = "Control del Servidor Bedrock") {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Surface(
                color = badgeBg,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.6f))
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .background(badgeColor, CircleShape)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = serverState.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = badgeColor,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            if (watchdogStatus.protectedPids.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Shield,
                        contentDescription = null,
                        tint = OpsColors.Emerald,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "OOM -1000 (${watchdogStatus.protectedPids.size})",
                        style = MaterialTheme.typography.bodySmall,
                        color = OpsColors.Emerald
                    )
                }
            }
        }

        if (statusBanner.isNotBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = statusBanner,
                style = MaterialTheme.typography.bodySmall,
                color = OpsColors.TextSecondary
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        val isRunning = serverState == ServerRunState.RUNNING
        Button(
            onClick = onToggleServer,
            enabled = !isBusy,
            colors = if (isRunning) {
                ButtonDefaults.buttonColors(
                    containerColor = OpsColors.Amber,
                    contentColor = Color(0xFF1F1300)
                )
            } else {
                ButtonDefaults.buttonColors(
                    containerColor = OpsColors.Emerald,
                    contentColor = Color(0xFF04220E)
                )
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
        ) {
            Icon(
                imageVector = if (isRunning) Icons.Default.Stop else Icons.Default.PlayArrow,
                contentDescription = null
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = when {
                    isRunning -> "Detener servidor (apagado limpio)"
                    isBusy -> serverState.label
                    else -> "Iniciar servidor Bedrock"
                },
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Fila secundaria: estado de locks + botón discreto de Forzar cierre
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = buildString {
                    append("WakeLock: ${if (watchdogStatus.wakeLockHeld) "OK" else "Off"}")
                    append(" · WiFiLock: ${if (watchdogStatus.wifiLockHeld) "OK" else "Off"}")
                    if (watchdogStatus.autoRestartCount > 0) {
                        append(" · Watchdog: ${watchdogStatus.autoRestartCount}")
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = OpsColors.TextSecondary
            )

            TextButton(
                onClick = onRequestForceKill,
                enabled = serverState != ServerRunState.STOPPED,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
            ) {
                Text(
                    text = "Forzar cierre",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (serverState != ServerRunState.STOPPED) OpsColors.Crimson else OpsColors.TextSecondary
                )
            }
        }

        if (!ignoringBattery) {
            Spacer(modifier = Modifier.height(6.dp))
            OutlinedButton(
                onClick = onRequestBatteryExemption,
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.BatterySaver,
                    contentDescription = null,
                    tint = OpsColors.Amber,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Permitir uso sin restricciones de batería (recomendado 24/7)",
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }
    }
}

@Composable
private fun SystemMonitorCard(metrics: SystemMetrics) {
    OpsCard(title = "Monitor del Sistema en Tiempo Real") {
        // RAM
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Memoria RAM (/proc/meminfo)",
                style = MaterialTheme.typography.bodySmall,
                color = OpsColors.TextSecondary
            )
            Text(
                text = "${metrics.ramUsedMb} / ${metrics.ramTotalMb} MB (${(metrics.ramPercent * 100).toInt()}%)",
                style = MonoTextStyle,
                color = OpsColors.TextPrimary
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        LinearProgressIndicator(
            progress = { metrics.ramPercent.coerceIn(0f, 1f) },
            color = when {
                metrics.ramPercent > 0.85f -> OpsColors.Crimson
                metrics.ramPercent > 0.70f -> OpsColors.Amber
                else -> OpsColors.Emerald
            },
            trackColor = OpsColors.SurfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
        )
        Text(
            text = "Libre disponible: ${metrics.ramFreeMb} MB",
            style = MaterialTheme.typography.bodySmall,
            color = OpsColors.TextSecondary,
            modifier = Modifier.padding(top = 2.dp)
        )

        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // CPU
            Surface(
                color = OpsColors.SurfaceVariant,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Text(
                        text = "Carga CPU",
                        style = MaterialTheme.typography.bodySmall,
                        color = OpsColors.TextSecondary
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = String.format("%.1f%%", metrics.cpuUsagePercent),
                        style = MaterialTheme.typography.titleMedium,
                        color = OpsColors.Sky
                    )
                    Text(
                        text = "Load 1m: ${metrics.loadAvg1m}",
                        style = MaterialTheme.typography.bodySmall,
                        color = OpsColors.TextSecondary
                    )
                }
            }

            // Temperatura
            Surface(
                color = OpsColors.SurfaceVariant,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Text(
                        text = "Temperatura SoC",
                        style = MaterialTheme.typography.bodySmall,
                        color = OpsColors.TextSecondary
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    val temp = metrics.temperatureCelsius
                    val tempColor = when {
                        temp == null -> OpsColors.TextSecondary
                        temp >= 70f -> OpsColors.Crimson
                        temp >= 55f -> OpsColors.Amber
                        else -> OpsColors.Emerald
                    }
                    Text(
                        text = if (temp != null) String.format("%.1f °C", temp) else "N/D",
                        style = MaterialTheme.typography.titleMedium,
                        color = tempColor
                    )
                    Text(
                        text = metrics.thermalZoneName.ifBlank { "/sys/class/thermal" },
                        style = MaterialTheme.typography.bodySmall,
                        color = OpsColors.TextSecondary,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun NetworkAndPlayitCard(
    localIp: String,
    serverPort: Int,
    playitStatus: PlayitStatus,
    onTogglePlayit: (Boolean) -> Unit,
    onCopyText: (String, String) -> Unit,
    onOpenUrl: (String) -> Unit
) {
    val localEndpoint = "$localIp:$serverPort"

    OpsCard(title = "Red Local y Túnel Playit.gg") {
        // IP Wi-Fi Local
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(OpsColors.SurfaceVariant, RoundedCornerShape(8.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "IP Wi-Fi local + puerto",
                    style = MaterialTheme.typography.bodySmall,
                    color = OpsColors.TextSecondary
                )
                Text(
                    text = localEndpoint,
                    style = MonoTextStyle.copy(fontWeight = FontWeight.Bold),
                    color = OpsColors.Sky
                )
            }
            IconButton(onClick = { onCopyText("Dirección local", localEndpoint) }) {
                Icon(
                    imageVector = Icons.Default.ContentCopy,
                    contentDescription = "Copiar IP local",
                    tint = OpsColors.TextPrimary
                )
            }
        }

        HorizontalDivider(
            color = OpsColors.Border,
            modifier = Modifier.padding(vertical = 12.dp)
        )

        // Interruptor Playit.gg
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = "Túnel público Playit.gg",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = if (playitStatus.isRunning) "Sesión tmux 'playit' activa" else "Apagado",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (playitStatus.isRunning) OpsColors.Emerald else OpsColors.TextSecondary
                )
            }
            Switch(
                checked = playitStatus.isRunning,
                onCheckedChange = onTogglePlayit
            )
        }

        if (playitStatus.isRunning) {
            Spacer(modifier = Modifier.height(10.dp))

            if (!playitStatus.claimUrl.isNullOrBlank()) {
                Surface(
                    color = OpsColors.AmberContainer,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, OpsColors.Amber.copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text(
                            text = "Enlace de vinculación (Claim Link):",
                            style = MaterialTheme.typography.labelMedium,
                            color = OpsColors.Amber
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = playitStatus.claimUrl,
                            style = MonoTextStyle,
                            color = OpsColors.TextPrimary
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { onCopyText("Claim Link", playitStatus.claimUrl) }
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Copiar")
                            }
                            Button(
                                onClick = { onOpenUrl(playitStatus.claimUrl) }
                            ) {
                                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Abrir")
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
            }

            if (!playitStatus.publicAddress.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(OpsColors.EmeraldContainer, RoundedCornerShape(8.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Dirección pública Playit.gg",
                            style = MaterialTheme.typography.labelMedium,
                            color = OpsColors.Emerald
                        )
                        Text(
                            text = playitStatus.publicAddress,
                            style = MonoTextStyle.copy(fontWeight = FontWeight.Bold),
                            color = OpsColors.TextPrimary
                        )
                    }
                    IconButton(onClick = { onCopyText("Dirección pública", playitStatus.publicAddress) }) {
                        Icon(
                            imageVector = Icons.Default.ContentCopy,
                            contentDescription = "Copiar dirección pública",
                            tint = OpsColors.Emerald
                        )
                    }
                }
            } else if (playitStatus.lastSnippet.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(OpsColors.ConsoleBg, RoundedCornerShape(6.dp))
                        .padding(8.dp)
                ) {
                    Text(
                        text = playitStatus.lastSnippet,
                        style = MonoTextStyle
                    )
                }
            }
        }
    }
}

@Composable
private fun ZeroTierPrivateNetworkCard(
    zeroTierStatus: ZeroTierStatus,
    networkId: String,
    serverPort: Int,
    onNetworkIdChange: (String) -> Unit,
    onToggleZeroTier: (Boolean) -> Unit,
    onCopyText: (String, String) -> Unit
) {
    val isValidId = ZeroTierController.isValidNetworkId(networkId)

    OpsCard(title = "Red Privada ZeroTier (Baja Latencia)") {
        if (!zeroTierStatus.isInstalled) {
            Surface(
                color = OpsColors.AmberContainer,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, OpsColors.Amber.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "ZeroTier One aún no está instalado en el chroot. Puedes instalarlo desde la pestaña Mantenimiento -> 'Instalar ZeroTier'.",
                    style = MaterialTheme.typography.bodySmall,
                    color = OpsColors.Amber,
                    modifier = Modifier.padding(10.dp)
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
        }

        OutlinedTextField(
            value = networkId,
            onValueChange = onNetworkIdChange,
            label = { Text("Network ID (16 caracteres)") },
            placeholder = { Text("ej. 8056c2e21c000001") },
            supportingText = {
                Text(
                    text = "${networkId.length}/16 hex" +
                        if (networkId.isNotEmpty() && !isValidId) " · Completa los 16 caracteres" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isValidId) OpsColors.Emerald else OpsColors.TextSecondary
                )
            },
            singleLine = true,
            textStyle = MonoTextStyle,
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(6.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = "Encender / Apagar ZeroTier",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = buildString {
                        append("Estado: ${zeroTierStatus.networkStatus}")
                        if (!zeroTierStatus.nodeId.isNullOrBlank()) {
                            append(" · Nodo: ${zeroTierStatus.nodeId}")
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = when {
                        zeroTierStatus.assignedIp != null -> OpsColors.Emerald
                        zeroTierStatus.isRunning -> OpsColors.Amber
                        else -> OpsColors.TextSecondary
                    }
                )
            }
            Switch(
                checked = zeroTierStatus.isRunning,
                onCheckedChange = onToggleZeroTier
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Cuadro de IP virtual asignada con botón de copiar
        val virtualIp = zeroTierStatus.assignedIp
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    if (virtualIp != null) OpsColors.EmeraldContainer else OpsColors.SurfaceVariant,
                    RoundedCornerShape(8.dp)
                )
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "IP virtual ZeroTier (puerto $serverPort)",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (virtualIp != null) OpsColors.Emerald else OpsColors.TextSecondary
                )
                Text(
                    text = virtualIp ?: if (zeroTierStatus.isRunning) {
                        "Esperando IP... (autoriza este nodo en my.zerotier.com)"
                    } else {
                        "Sin IP asignada (apagado)"
                    },
                    style = MonoTextStyle.copy(
                        fontWeight = if (virtualIp != null) FontWeight.Bold else FontWeight.Normal
                    ),
                    color = if (virtualIp != null) OpsColors.TextPrimary else OpsColors.TextSecondary
                )
            }
            IconButton(
                onClick = {
                    if (virtualIp != null) {
                        onCopyText("IP ZeroTier", virtualIp)
                    }
                },
                enabled = virtualIp != null
            ) {
                Icon(
                    imageVector = Icons.Default.ContentCopy,
                    contentDescription = "Copiar IP ZeroTier",
                    tint = if (virtualIp != null) OpsColors.Emerald else OpsColors.TextSecondary
                )
            }
        }
    }
}

@Composable
fun OpsCard(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = OpsColors.Surface),
        border = BorderStroke(1.dp, OpsColors.Border),
        shape = RoundedCornerShape(10.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = OpsColors.TextPrimary
            )
            Spacer(modifier = Modifier.height(10.dp))
            content()
        }
    }
}
