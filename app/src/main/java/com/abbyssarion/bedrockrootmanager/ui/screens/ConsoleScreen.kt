package com.abbyssarion.bedrockrootmanager.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.abbyssarion.bedrockrootmanager.server.ServerRunState
import com.abbyssarion.bedrockrootmanager.ui.theme.MonoTextStyle
import com.abbyssarion.bedrockrootmanager.ui.theme.OpsColors

@Composable
fun ConsoleScreen(
    serverState: ServerRunState,
    consoleOutput: String,
    quickCommands: List<String>,
    onSendCommand: (String) -> Unit,
    onRefreshConsole: () -> Unit,
    onAddQuickCommand: (String) -> Unit,
    onRemoveQuickCommand: (String) -> Unit
) {
    var commandInput by remember { mutableStateOf("") }
    var autoScroll by remember { mutableStateOf(true) }
    var showEditQuickDialog by remember { mutableStateOf(false) }

    val scrollState = rememberScrollState()

    LaunchedEffect(consoleOutput, autoScroll) {
        if (autoScroll) {
            scrollState.scrollTo(scrollState.maxValue)
        }
    }

    if (showEditQuickDialog) {
        EditQuickCommandsDialog(
            commands = quickCommands,
            onAdd = onAddQuickCommand,
            onRemove = onRemoveQuickCommand,
            onDismiss = { showEditQuickDialog = false }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(OpsColors.Background)
            .padding(12.dp)
    ) {
        // Barra superior de estado de consola
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    text = "Consola en Vivo (tmux: bedrock)",
                    style = MaterialTheme.typography.titleMedium,
                    color = OpsColors.TextPrimary
                )
                Text(
                    text = "Estado: ${serverState.label}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (serverState == ServerRunState.RUNNING) OpsColors.Emerald else OpsColors.TextSecondary
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilterChip(
                    selected = autoScroll,
                    onClick = { autoScroll = !autoScroll },
                    label = { Text("Auto-scroll", style = MaterialTheme.typography.labelMedium) }
                )
                IconButton(onClick = onRefreshConsole) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Refrescar consola",
                        tint = OpsColors.TextPrimary
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Visor de salida en tiempo real
        Surface(
            color = OpsColors.ConsoleBg,
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, OpsColors.Border),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(10.dp)
                    .verticalScroll(scrollState)
            ) {
                val displayText = consoleOutput.ifBlank {
                    if (serverState == ServerRunState.RUNNING) {
                        "Esperando salida de la sesión tmux 'bedrock'..."
                    } else {
                        "El servidor está detenido. Inicia el servidor desde el Panel Principal para ver la consola en vivo."
                    }
                }
                Text(
                    text = displayText,
                    style = MonoTextStyle
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Fila de botones rápidos personalizables
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            quickCommands.forEach { cmd ->
                AssistChip(
                    onClick = { onSendCommand(cmd) },
                    label = { Text(cmd, style = MonoTextStyle) },
                    colors = AssistChipDefaults.assistChipColors(
                        containerColor = OpsColors.Surface,
                        labelColor = OpsColors.TextPrimary
                    ),
                    border = BorderStroke(1.dp, OpsColors.Border)
                )
            }
            AssistChip(
                onClick = { showEditQuickDialog = true },
                leadingIcon = {
                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                },
                label = { Text("Personalizar") },
                colors = AssistChipDefaults.assistChipColors(
                    containerColor = OpsColors.SkyContainer,
                    labelColor = OpsColors.Sky,
                    leadingIconContentColor = OpsColors.Sky
                ),
                border = BorderStroke(1.dp, OpsColors.Sky.copy(alpha = 0.5f))
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Campo inferior de entrada directa de comandos sin '/'
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = commandInput,
                onValueChange = { commandInput = it },
                placeholder = { Text("Comando sin / (ej. op Jugador, list, say Hola)") },
                singleLine = true,
                textStyle = MonoTextStyle,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(
                    onSend = {
                        if (commandInput.isNotBlank()) {
                            onSendCommand(commandInput)
                            commandInput = ""
                        }
                    }
                ),
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = {
                    if (commandInput.isNotBlank()) {
                        onSendCommand(commandInput)
                        commandInput = ""
                    }
                },
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp)
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Enviar comando")
            }
        }
    }
}

@Composable
private fun EditQuickCommandsDialog(
    commands: List<String>,
    onAdd: (String) -> Unit,
    onRemove: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var newCmd by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Botones rápidos de consola") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Agrega o quita comandos frecuentes (sin '/' inicial).",
                    style = MaterialTheme.typography.bodySmall,
                    color = OpsColors.TextSecondary
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedTextField(
                        value = newCmd,
                        onValueChange = { newCmd = it },
                        placeholder = { Text("ej. gamerule keepinventory true") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = {
                            if (newCmd.isNotBlank()) {
                                onAdd(newCmd)
                                newCmd = ""
                            }
                        }
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "Agregar", tint = OpsColors.Emerald)
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))
                commands.forEach { cmd ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(OpsColors.SurfaceVariant, RoundedCornerShape(6.dp))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(text = cmd, style = MonoTextStyle, modifier = Modifier.weight(1f))
                        IconButton(
                            onClick = { onRemove(cmd) },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Eliminar",
                                tint = OpsColors.Crimson,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Listo")
            }
        }
    )
}
