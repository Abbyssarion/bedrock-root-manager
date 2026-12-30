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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import com.abbyssarion.bedrockrootmanager.core.ChrootConstants
import com.abbyssarion.bedrockrootmanager.installer.StepStatus
import com.abbyssarion.bedrockrootmanager.installer.WizardStepId
import com.abbyssarion.bedrockrootmanager.installer.WizardStepState
import com.abbyssarion.bedrockrootmanager.ui.theme.MonoTextStyle
import com.abbyssarion.bedrockrootmanager.ui.theme.OpsColors

@Composable
fun SetupWizardScreen(
    steps: List<WizardStepState>,
    isRunning: Boolean,
    manualBedrockUrl: String,
    onManualUrlChange: (String) -> Unit,
    onRunStep: (WizardStepId) -> Unit,
    onRunAllPending: () -> Unit,
    onVerifyState: () -> Unit,
    onContinueToDashboard: () -> Unit
) {
    val completedCount = steps.count { it.status == StepStatus.SUCCESS }
    val allComplete = completedCount == steps.size

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(OpsColors.Background)
    ) {
        // Cabecera compacta
        Surface(
            color = OpsColors.Surface,
            tonalElevation = 0.dp,
            border = BorderStroke(1.dp, OpsColors.Border)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                Text(
                    text = "Asistente de Configuración (5 Etapas)",
                    style = MaterialTheme.typography.titleLarge,
                    color = OpsColors.TextPrimary
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Entorno aislado fijo: ${ChrootConstants.CHROOT_DIR} · Completadas: $completedCount/${steps.size}",
                    style = MaterialTheme.typography.bodySmall,
                    color = OpsColors.TextSecondary
                )
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onRunAllPending,
                        enabled = !isRunning && !allComplete,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Ejecutar pendientes")
                    }
                    OutlinedButton(
                        onClick = onVerifyState,
                        enabled = !isRunning
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Verificar")
                    }
                }
                if (allComplete) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(
                        onClick = onContinueToDashboard,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = OpsColors.Emerald,
                            contentColor = Color(0xFF04220E)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Abrir Panel Principal", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(steps, key = { it.id.number }) { step ->
                WizardStepCard(
                    step = step,
                    isGlobalRunning = isRunning,
                    manualBedrockUrl = manualBedrockUrl,
                    onManualUrlChange = onManualUrlChange,
                    onRunClick = { onRunStep(step.id) }
                )
            }

            if (!allComplete) {
                item {
                    OutlinedButton(
                        onClick = onContinueToDashboard,
                        enabled = !isRunning,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp, bottom = 16.dp)
                    ) {
                        Text("Ir al Panel Principal (omitir por ahora)")
                    }
                }
            }
        }
    }
}

@Composable
private fun WizardStepCard(
    step: WizardStepState,
    isGlobalRunning: Boolean,
    manualBedrockUrl: String,
    onManualUrlChange: (String) -> Unit,
    onRunClick: () -> Unit
) {
    var showLogs by remember(step.id) { mutableStateOf(false) }
    var showManualUrlField by remember(step.id) { mutableStateOf(manualBedrockUrl.isNotBlank()) }

    // Auto-desplegar log en vivo cuando la etapa corre o falla
    LaunchedEffect(step.status) {
        if (step.status == StepStatus.RUNNING || step.status == StepStatus.ERROR) {
            showLogs = true
        }
    }

    val borderColor = when (step.status) {
        StepStatus.SUCCESS -> OpsColors.Emerald.copy(alpha = 0.6f)
        StepStatus.RUNNING -> OpsColors.Sky
        StepStatus.ERROR -> OpsColors.Crimson
        StepStatus.PENDING -> OpsColors.Border
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = OpsColors.Surface),
        border = BorderStroke(1.dp, borderColor),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                StepStatusIndicator(step = step)
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${step.id.number}. ${step.id.title}",
                        style = MaterialTheme.typography.titleMedium,
                        color = OpsColors.TextPrimary
                    )
                    Text(
                        text = step.id.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = OpsColors.TextSecondary
                    )
                }
            }

            if (step.summary.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                val summaryColor = when (step.status) {
                    StepStatus.SUCCESS -> OpsColors.Emerald
                    StepStatus.ERROR -> OpsColors.Crimson
                    StepStatus.RUNNING -> OpsColors.Sky
                    StepStatus.PENDING -> OpsColors.TextSecondary
                }
                Text(
                    text = step.summary,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = summaryColor
                )
            }

            // Plan B desplegable para Etapa 5 (Minecraft Bedrock Dedicated Server)
            if (step.id == WizardStepId.BEDROCK_SERVER) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showManualUrlField = !showManualUrlField }
                        .padding(vertical = 4.dp)
                ) {
                    Icon(
                        imageVector = if (showManualUrlField) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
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
                if (showManualUrlField) {
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedTextField(
                        value = manualBedrockUrl,
                        onValueChange = onManualUrlChange,
                        label = { Text("Enlace directo bedrock-server-*.zip (opcional)") },
                        placeholder = { Text("https://www.minecraft.net/bedrockdedicatedserver/bin-linux/...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = "Déjalo vacío para usar la descarga automática anti-bloqueo 403.",
                        style = MaterialTheme.typography.bodySmall,
                        color = OpsColors.TextSecondary,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val buttonText = when (step.status) {
                    StepStatus.PENDING -> "Ejecutar etapa"
                    StepStatus.RUNNING -> "Ejecutando..."
                    StepStatus.SUCCESS -> "Reinstalar etapa"
                    StepStatus.ERROR -> "Reintentar etapa"
                }
                val isRetry = step.status == StepStatus.ERROR
                if (step.status == StepStatus.SUCCESS) {
                    OutlinedButton(
                        onClick = onRunClick,
                        enabled = !isGlobalRunning
                    ) {
                        Text(buttonText)
                    }
                } else {
                    Button(
                        onClick = onRunClick,
                        enabled = !isGlobalRunning,
                        colors = if (isRetry) {
                            ButtonDefaults.buttonColors(
                                containerColor = OpsColors.Amber,
                                contentColor = Color(0xFF1F1300)
                            )
                        } else {
                            ButtonDefaults.buttonColors()
                        }
                    ) {
                        Text(buttonText)
                    }
                }

                if (step.logs.isNotEmpty()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clickable { showLogs = !showLogs }
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = if (showLogs) "Ocultar log" else "Ver log (${step.logs.size})",
                            style = MaterialTheme.typography.labelMedium,
                            color = OpsColors.TextSecondary
                        )
                        Icon(
                            imageVector = if (showLogs) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = null,
                            tint = OpsColors.TextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            if (showLogs && step.logs.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                val logScroll = rememberScrollState()
                LaunchedEffect(step.logs.size) {
                    logScroll.scrollTo(logScroll.maxValue)
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 72.dp, max = 180.dp)
                        .background(OpsColors.ConsoleBg, RoundedCornerShape(6.dp))
                        .padding(8.dp)
                        .verticalScroll(logScroll)
                ) {
                    Text(
                        text = step.logs.joinToString("\n"),
                        style = MonoTextStyle
                    )
                }
            }
        }
    }
}

@Composable
private fun StepStatusIndicator(step: WizardStepState) {
    when (step.status) {
        StepStatus.SUCCESS -> Icon(
            imageVector = Icons.Default.CheckCircle,
            contentDescription = "Completado",
            tint = OpsColors.Emerald,
            modifier = Modifier.size(26.dp)
        )
        StepStatus.ERROR -> Icon(
            imageVector = Icons.Default.Error,
            contentDescription = "Error",
            tint = OpsColors.Crimson,
            modifier = Modifier.size(26.dp)
        )
        StepStatus.RUNNING -> CircularProgressIndicator(
            strokeWidth = 2.5.dp,
            color = OpsColors.Sky,
            modifier = Modifier.size(24.dp)
        )
        StepStatus.PENDING -> Surface(
            shape = RoundedCornerShape(13.dp),
            color = OpsColors.SurfaceVariant,
            border = BorderStroke(1.dp, OpsColors.Border),
            modifier = Modifier.size(26.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = step.id.number.toString(),
                    style = MaterialTheme.typography.labelMedium,
                    color = OpsColors.TextSecondary
                )
            }
        }
    }
}
