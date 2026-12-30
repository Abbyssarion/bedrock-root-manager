package com.abbyssarion.bedrockrootmanager.config

import com.abbyssarion.bedrockrootmanager.core.ChrootConstants
import com.abbyssarion.bedrockrootmanager.core.RootShell

data class BedrockServerProperties(
    // Rendimiento
    val viewDistance: Int = 32,
    val tickDistance: Int = 4,
    val maxThreads: Int = 8,
    val clientSideChunkGenerationEnabled: Boolean = true,

    // Mundo y Juego
    val serverName: String = "Servidor Bedrock Android",
    val levelName: String = "Bedrock level",
    val levelSeed: String = "",
    val gamemode: String = "survival",
    val forceGamemode: Boolean = false,
    val difficulty: String = "easy",
    val allowCheats: Boolean = false,
    val maxPlayers: Int = 10,
    val defaultPlayerPermissionLevel: String = "member",
    val playerIdleTimeout: Int = 30,

    // Red
    val serverPort: Int = 19132,
    val serverPortV6: Int = 19133,
    val onlineMode: Boolean = true,
    val allowList: Boolean = false,
    val enableLanVisibility: Boolean = true,
    val texturepackRequired: Boolean = false
)

/**
 * Lector y escritor de server.properties preservando comentarios originales y propiedades no listadas.
 */
object ServerPropertiesManager {

    val VALID_GAMEMODES = listOf("survival", "creative", "adventure")
    val VALID_DIFFICULTIES = listOf("peaceful", "easy", "normal", "hard")
    val VALID_PERMISSIONS = listOf("visitor", "member", "operator")

    suspend fun load(): Result<Pair<String, BedrockServerProperties>> {
        val raw = RootShell.readHostFile(ChrootConstants.HOST_SERVER_PROPERTIES)
            ?: return Result.failure(
                IllegalStateException(
                    "No se pudo leer ${ChrootConstants.HOST_SERVER_PROPERTIES}. Verifica que Bedrock esté instalado."
                )
            )
        return Result.success(raw to parse(raw))
    }

    suspend fun save(originalRaw: String, props: BedrockServerProperties): Result<String> {
        val merged = mergeIntoRaw(originalRaw, props)
        val ok = RootShell.writeHostFile(ChrootConstants.HOST_SERVER_PROPERTIES, merged)
        return if (ok) {
            Result.success(merged)
        } else {
            Result.failure(
                IllegalStateException("No se pudo guardar ${ChrootConstants.HOST_SERVER_PROPERTIES}")
            )
        }
    }

    fun parse(rawText: String): BedrockServerProperties {
        val map = mutableMapOf<String, String>()
        rawText.lineSequence().forEach { rawLine ->
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) return@forEach
            val idx = trimmed.indexOf('=')
            if (idx > 0) {
                val key = trimmed.substring(0, idx).trim()
                val value = trimmed.substring(idx + 1).trim()
                map[key] = value
            }
        }

        fun intVal(key: String, default: Int, min: Int, max: Int): Int {
            return (map[key]?.toIntOrNull() ?: default).coerceIn(min, max)
        }

        fun boolVal(key: String, default: Boolean): Boolean {
            return when (map[key]?.lowercase()) {
                "true" -> true
                "false" -> false
                else -> default
            }
        }

        return BedrockServerProperties(
            viewDistance = intVal("view-distance", 32, 4, 64),
            tickDistance = intVal("tick-distance", 4, 4, 12),
            maxThreads = intVal("max-threads", 8, 0, 16),
            clientSideChunkGenerationEnabled = boolVal("client-side-chunk-generation-enabled", true),
            serverName = map["server-name"] ?: "Servidor Bedrock Android",
            levelName = map["level-name"] ?: "Bedrock level",
            levelSeed = map["level-seed"] ?: "",
            gamemode = map["gamemode"]?.lowercase()?.takeIf { it in VALID_GAMEMODES } ?: "survival",
            forceGamemode = boolVal("force-gamemode", false),
            difficulty = map["difficulty"]?.lowercase()?.takeIf { it in VALID_DIFFICULTIES } ?: "easy",
            allowCheats = boolVal("allow-cheats", false),
            maxPlayers = intVal("max-players", 10, 1, 50),
            defaultPlayerPermissionLevel = map["default-player-permission-level"]?.lowercase()
                ?.takeIf { it in VALID_PERMISSIONS } ?: "member",
            playerIdleTimeout = intVal("player-idle-timeout", 30, 0, 120),
            serverPort = intVal("server-port", 19132, 1024, 65535),
            serverPortV6 = intVal("server-portv6", 19133, 1024, 65535),
            onlineMode = boolVal("online-mode", true),
            allowList = boolVal("allow-list", false),
            enableLanVisibility = boolVal("enable-lan-visibility", true),
            texturepackRequired = boolVal("texturepack-required", false)
        )
    }

    fun toKeyValueMap(props: BedrockServerProperties): LinkedHashMap<String, String> {
        return linkedMapOf(
            "server-name" to props.serverName.trim(),
            "gamemode" to props.gamemode,
            "force-gamemode" to props.forceGamemode.toString(),
            "difficulty" to props.difficulty,
            "allow-cheats" to props.allowCheats.toString(),
            "max-players" to props.maxPlayers.toString(),
            "online-mode" to props.onlineMode.toString(),
            "allow-list" to props.allowList.toString(),
            "server-port" to props.serverPort.toString(),
            "server-portv6" to props.serverPortV6.toString(),
            "enable-lan-visibility" to props.enableLanVisibility.toString(),
            "view-distance" to props.viewDistance.toString(),
            "tick-distance" to props.tickDistance.coerceIn(4, 12).toString(),
            "player-idle-timeout" to props.playerIdleTimeout.toString(),
            "max-threads" to props.maxThreads.toString(),
            "level-name" to props.levelName.trim().ifEmpty { "Bedrock level" },
            "level-seed" to props.levelSeed.trim(),
            "default-player-permission-level" to props.defaultPlayerPermissionLevel,
            "texturepack-required" to props.texturepackRequired.toString(),
            "client-side-chunk-generation-enabled" to props.clientSideChunkGenerationEnabled.toString()
        )
    }

    fun mergeIntoRaw(originalRaw: String, props: BedrockServerProperties): String {
        val updates = toKeyValueMap(props)
        val writtenKeys = mutableSetOf<String>()
        val resultLines = mutableListOf<String>()

        if (originalRaw.isNotBlank()) {
            originalRaw.lines().forEach { line ->
                val trimmed = line.trim()
                if (trimmed.isNotEmpty() && !trimmed.startsWith("#")) {
                    val idx = trimmed.indexOf('=')
                    if (idx > 0) {
                        val key = trimmed.substring(0, idx).trim()
                        val newVal = updates[key]
                        if (newVal != null) {
                            resultLines.add("$key=$newVal")
                            writtenKeys.add(key)
                            return@forEach
                        }
                    }
                }
                resultLines.add(line)
            }
        }

        val missing = updates.filterKeys { it !in writtenKeys }
        if (missing.isNotEmpty()) {
            if (resultLines.isNotEmpty() && resultLines.last().isNotBlank()) {
                resultLines.add("")
            }
            missing.forEach { (k, v) ->
                resultLines.add("$k=$v")
            }
        }

        return resultLines.joinToString("\n")
    }
}
