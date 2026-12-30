package com.abbyssarion.bedrockrootmanager.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.abbyssarion.bedrockrootmanager.config.BedrockServerProperties
import com.abbyssarion.bedrockrootmanager.config.ServerPropertiesManager
import com.abbyssarion.bedrockrootmanager.ui.theme.OpsColors
import kotlin.math.roundToInt

@Composable
fun PropertiesScreen(
    properties: BedrockServerProperties,
    isLoaded: Boolean,
    errorMessage: String?,
    isSaving: Boolean,
    onReload: () -> Unit,
    onUpdateDraft: ((BedrockServerProperties) -> BedrockServerProperties) -> Unit,
    onSaveOnly: () -> Unit,
    onSaveAndRestart: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(OpsColors.Background)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(OpsColors.Surface)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    text = "Ajustes de server.properties",
                    style = MaterialTheme.typography.titleMedium,
                    color = OpsColors.TextPrimary
                )
                Text(
                    text = if (isLoaded) "/opt/bedrock/server.properties" else "Archivo aún no cargado",
                    style = MaterialTheme.typography.bodySmall,
                    color = OpsColors.TextSecondary
                )
            }
            IconButton(onClick = onReload) {
                Icon(Icons.Default.Refresh, contentDescription = "Recargar", tint = OpsColors.TextPrimary)
            }
        }

        if (!errorMessage.isNullOrBlank()) {
            Text(
                text = errorMessage,
                style = MaterialTheme.typography.bodySmall,
                color = OpsColors.Amber,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(OpsColors.AmberContainer)
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            )
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // SECCIÓN 1: RENDIMIENTO
            item {
                OpsCard(title = "Rendimiento") {
                    SliderPropertyRow(
                        label = "Distancia de visión (view-distance)",
                        value = properties.viewDistance,
                        valueRange = 4f..64f,
                        steps = 59,
                        unit = "chunks",
                        onValueChange = { v -> onUpdateDraft { it.copy(viewDistance = v) } }
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    SliderPropertyRow(
                        label = "Distancia de simulación (tick-distance)",
                        value = properties.tickDistance,
                        valueRange = 4f..12f,
                        steps = 7,
                        unit = "chunks",
                        onValueChange = { v -> onUpdateDraft { it.copy(tickDistance = v) } }
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    SliderPropertyRow(
                        label = "Hilos máximos (max-threads, 0 = auto)",
                        value = properties.maxThreads,
                        valueRange = 0f..16f,
                        steps = 15,
                        unit = "",
                        onValueChange = { v -> onUpdateDraft { it.copy(maxThreads = v) } }
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    SwitchPropertyRow(
                        label = "Generación de chunks en cliente",
                        subtitle = "client-side-chunk-generation-enabled",
                        checked = properties.clientSideChunkGenerationEnabled,
                        onCheckedChange = { c ->
                            onUpdateDraft { it.copy(clientSideChunkGenerationEnabled = c) }
                        }
                    )
                }
            }

            // SECCIÓN 2: MUNDO Y JUEGO
            item {
                OpsCard(title = "Mundo y Juego") {
                    OutlinedTextField(
                        value = properties.serverName,
                        onValueChange = { v -> onUpdateDraft { it.copy(serverName = v) } },
                        label = { Text("Nombre del servidor (server-name)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = properties.levelName,
                        onValueChange = { v -> onUpdateDraft { it.copy(levelName = v) } },
                        label = { Text("Carpeta del mundo (level-name)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = properties.levelSeed,
                        onValueChange = { v -> onUpdateDraft { it.copy(levelSeed = v) } },
                        label = { Text("Semilla del mundo (level-seed)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(12.dp))
                    ChipSelectorProperty(
                        label = "Modo de juego (gamemode)",
                        options = ServerPropertiesManager.VALID_GAMEMODES,
                        labelsMap = mapOf(
                            "survival" to "Supervivencia",
                            "creative" to "Creativo",
                            "adventure" to "Aventura"
                        ),
                        selected = properties.gamemode,
                        onSelect = { v -> onUpdateDraft { it.copy(gamemode = v) } }
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    SwitchPropertyRow(
                        label = "Forzar modo de juego",
                        subtitle = "force-gamemode",
                        checked = properties.forceGamemode,
                        onCheckedChange = { c -> onUpdateDraft { it.copy(forceGamemode = c) } }
                    )

                    Spacer(modifier = Modifier.height(10.dp))
                    ChipSelectorProperty(
                        label = "Dificultad (difficulty)",
                        options = ServerPropertiesManager.VALID_DIFFICULTIES,
                        labelsMap = mapOf(
                            "peaceful" to "Pacífico",
                            "easy" to "Fácil",
                            "normal" to "Normal",
                            "hard" to "Difícil"
                        ),
                        selected = properties.difficulty,
                        onSelect = { v -> onUpdateDraft { it.copy(difficulty = v) } }
                    )

                    Spacer(modifier = Modifier.height(8.dp))
                    SwitchPropertyRow(
                        label = "Permitir trucos / comandos",
                        subtitle = "allow-cheats",
                        checked = properties.allowCheats,
                        onCheckedChange = { c -> onUpdateDraft { it.copy(allowCheats = c) } }
                    )

                    Spacer(modifier = Modifier.height(8.dp))
                    SliderPropertyRow(
                        label = "Jugadores máximos (max-players)",
                        value = properties.maxPlayers,
                        valueRange = 1f..50f,
                        steps = 48,
                        unit = "",
                        onValueChange = { v -> onUpdateDraft { it.copy(maxPlayers = v) } }
                    )

                    Spacer(modifier = Modifier.height(10.dp))
                    ChipSelectorProperty(
                        label = "Permiso por defecto (default-player-permission-level)",
                        options = ServerPropertiesManager.VALID_PERMISSIONS,
                        labelsMap = mapOf(
                            "visitor" to "Visitante",
                            "member" to "Miembro",
                            "operator" to "Operador"
                        ),
                        selected = properties.defaultPlayerPermissionLevel,
                        onSelect = { v -> onUpdateDraft { it.copy(defaultPlayerPermissionLevel = v) } }
                    )

                    Spacer(modifier = Modifier.height(8.dp))
                    SliderPropertyRow(
                        label = "Expulsión por inactividad (player-idle-timeout)",
                        value = properties.playerIdleTimeout,
                        valueRange = 0f..120f,
                        steps = 23,
                        unit = "min (0=off)",
                        onValueChange = { v -> onUpdateDraft { it.copy(playerIdleTimeout = v) } }
                    )
                }
            }

            // SECCIÓN 3: RED
            item {
                OpsCard(title = "Red") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = properties.serverPort.toString(),
                            onValueChange = { txt ->
                                txt.toIntOrNull()?.let { port ->
                                    onUpdateDraft { it.copy(serverPort = port.coerceIn(1, 65535)) }
                                }
                            },
                            label = { Text("Puerto IPv4 (server-port)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = properties.serverPortV6.toString(),
                            onValueChange = { txt ->
                                txt.toIntOrNull()?.let { port ->
                                    onUpdateDraft { it.copy(serverPortV6 = port.coerceIn(1, 65535)) }
                                }
                            },
                            label = { Text("Puerto IPv6 (server-portv6)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    SwitchPropertyRow(
                        label = "Autenticación Xbox Live",
                        subtitle = "online-mode",
                        checked = properties.onlineMode,
                        onCheckedChange = { c -> onUpdateDraft { it.copy(onlineMode = c) } }
                    )
                    SwitchPropertyRow(
                        label = "Lista blanca (allow-list)",
                        subtitle = "Solo jugadores en allowlist.json",
                        checked = properties.allowList,
                        onCheckedChange = { c -> onUpdateDraft { it.copy(allowList = c) } }
                    )
                    SwitchPropertyRow(
                        label = "Visibilidad en red LAN",
                        subtitle = "enable-lan-visibility",
                        checked = properties.enableLanVisibility,
                        onCheckedChange = { c -> onUpdateDraft { it.copy(enableLanVisibility = c) } }
                    )
                    SwitchPropertyRow(
                        label = "Requerir paquetes de texturas",
                        subtitle = "texturepack-required",
                        checked = properties.texturepackRequired,
                        onCheckedChange = { c -> onUpdateDraft { it.copy(texturepackRequired = c) } }
                    )
                }
            }

            // Botones de guardado
            item {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(bottom = 12.dp)
                ) {
                    Button(
                        onClick = onSaveAndRestart,
                        enabled = !isSaving,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = OpsColors.Emerald,
                            contentColor = Color(0xFF04220E)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Icon(Icons.Default.Save, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (isSaving) "Guardando..." else "Guardar y reiniciar servidor",
                            fontWeight = FontWeight.Bold
                        )
                    }
                    OutlinedButton(
                        onClick = onSaveOnly,
                        enabled = !isSaving,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Solo guardar cambios sin reiniciar")
                    }
                }
            }
        }
    }
}

@Composable
private fun SliderPropertyRow(
    label: String,
    value: Int,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    unit: String,
    onValueChange: (Int) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = OpsColors.TextPrimary
            )
            Text(
                text = if (unit.isNotBlank()) "$value $unit" else "$value",
                style = MaterialTheme.typography.labelMedium,
                color = OpsColors.Emerald,
                fontWeight = FontWeight.Bold
            )
        }
        Slider(
            value = value.toFloat().coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = { onValueChange(it.roundToInt()) },
            valueRange = valueRange,
            steps = steps
        )
    }
}

@Composable
private fun SwitchPropertyRow(
    label: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(text = label, style = MaterialTheme.typography.bodyMedium)
            Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = OpsColors.TextSecondary)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun ChipSelectorProperty(
    label: String,
    options: List<String>,
    labelsMap: Map<String, String>,
    selected: String,
    onSelect: (String) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = OpsColors.TextSecondary
        )
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            options.forEach { option ->
                FilterChip(
                    selected = selected == option,
                    onClick = { onSelect(option) },
                    label = {
                        Text(
                            text = labelsMap[option] ?: option,
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                )
            }
        }
    }
}
