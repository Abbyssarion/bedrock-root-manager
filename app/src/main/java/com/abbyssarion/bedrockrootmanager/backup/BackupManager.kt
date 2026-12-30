package com.abbyssarion.bedrockrootmanager.backup

import com.abbyssarion.bedrockrootmanager.core.ChrootConstants
import com.abbyssarion.bedrockrootmanager.core.ChrootSafetyGuard
import com.abbyssarion.bedrockrootmanager.core.RootShell
import com.abbyssarion.bedrockrootmanager.data.PreferencesManager
import com.abbyssarion.bedrockrootmanager.server.BedrockServerController
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class BackupEntry(
    val fileName: String,
    val fullPath: String,
    val sizeBytes: Long,
    val modifiedEpochSec: Long
)

/**
 * Gestor de respaldos seguros que SIEMPRE opera desde fuera del chroot hacia
 * /sdcard/Download/BedrockBackups (sin montar jamás /sdcard dentro del chroot),
 * coordinando `save hold` / `save query` / `save resume` y aplicando retención automática.
 */
object BackupManager {

    private val validBackupNameRegex = Regex("""^bedrock_backup_[0-9_]+\.tar\.gz$""")

    suspend fun listBackups(): List<BackupEntry> {
        val backupDir = ChrootConstants.HOST_BACKUP_DIR
        val script = """
            if [ -d "$backupDir" ]; then
                for f in "$backupDir"/bedrock_backup_*.tar.gz; do
                    [ -f "${'$'}f" ] || continue
                    size=${'$'}(stat -c %s "${'$'}f" 2>/dev/null || echo 0)
                    mtime=${'$'}(stat -c %Y "${'$'}f" 2>/dev/null || echo 0)
                    base=${'$'}(basename "${'$'}f")
                    echo "${'$'}base|${'$'}size|${'$'}mtime"
                done
            fi
        """.trimIndent()

        val res = RootShell.exec(script, timeoutMs = 15_000L)
        if (!res.isSuccess || res.stdout.isBlank()) return emptyList()

        return res.stdout.lineSequence()
            .mapNotNull { line ->
                val parts = line.split('|')
                if (parts.size != 3) return@mapNotNull null
                val name = parts[0].trim()
                if (!validBackupNameRegex.matches(name)) return@mapNotNull null
                val size = parts[1].trim().toLongOrNull() ?: 0L
                val mtime = parts[2].trim().toLongOrNull() ?: 0L
                BackupEntry(
                    fileName = name,
                    fullPath = "$backupDir/$name",
                    sizeBytes = size,
                    modifiedEpochSec = mtime
                )
            }
            .sortedByDescending { it.modifiedEpochSec }
            .toList()
    }

    /**
     * Ejecuta un respaldo seguro de worlds/ desde fuera del chroot y aplica retención automática.
     */
    suspend fun createBackup(
        prefs: PreferencesManager,
        onLog: (String) -> Unit
    ): Result<BackupEntry> {
        val worldsHostPath = "${ChrootConstants.HOST_SERVER_DIR}/worlds"
        val checkWorlds = RootShell.exec("test -d $worldsHostPath", timeoutMs = 10_000L)
        if (!checkWorlds.isSuccess) {
            val msg = "No existe la carpeta de mundos ($worldsHostPath). Inicia el servidor al menos una vez."
            onLog(msg)
            return Result.failure(IllegalStateException(msg))
        }

        val backupDir = ChrootConstants.HOST_BACKUP_DIR
        val mkdirRes = RootShell.exec("mkdir -p $backupDir", timeoutMs = 10_000L)
        if (!mkdirRes.isSuccess) {
            val msg = "No se pudo crear $backupDir: ${mkdirRes.combinedOutput}"
            onLog(msg)
            return Result.failure(IllegalStateException(msg))
        }

        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "bedrock_backup_$timestamp.tar.gz"
        val targetArchive = "$backupDir/$fileName"

        val wasRunning = BedrockServerController.isBedrockSessionAlive()
        var saveHeld = false

        try {
            if (wasRunning) {
                onLog("Servidor activo: enviando 'save hold' para congelar escrituras del mundo...")
                val holdRes = BedrockServerController.sendCommand("save hold")
                if (holdRes.isSuccess) {
                    saveHeld = true
                    var ready = false
                    for (attempt in 1..6) {
                        delay(1000L)
                        BedrockServerController.sendCommand("save query")
                        delay(400L)
                        val snippet = BedrockServerController.captureConsole(40)
                        if (snippet.contains("Data saved", ignoreCase = true) ||
                            snippet.contains("ready to be copied", ignoreCase = true)
                        ) {
                            ready = true
                            onLog("Confirmación recibida de Bedrock: archivos listos para copiar.")
                            break
                        }
                        onLog("Esperando confirmación de 'save query' ($attempt/6)...")
                    }
                    if (!ready) {
                        onLog("Aviso: continuando respaldo tras espera prudencial con 'save hold' activo.")
                    }
                }
            } else {
                onLog("Servidor detenido: respaldando worlds/ directamente de forma segura.")
            }

            onLog("Comprimiendo worlds/ desde fuera del chroot hacia $targetArchive...")
            val quotedArchive = ChrootSafetyGuard.shellQuote(targetArchive)
            val tarCmd = "tar -czf $quotedArchive -C ${ChrootConstants.HOST_SERVER_DIR} worlds"
            val tarRes = RootShell.exec(tarCmd, timeoutMs = 300_000L)
            if (!tarRes.isSuccess) {
                RootShell.exec("rm -f $quotedArchive", timeoutMs = 10_000L)
                val msg = "Error comprimiendo respaldo: ${tarRes.combinedOutput}"
                onLog(msg)
                return Result.failure(IllegalStateException(msg))
            }
        } finally {
            if (saveHeld) {
                onLog("Enviando 'save resume' para reanudar escrituras del mundo...")
                BedrockServerController.sendCommand("save resume")
            }
        }

        val statRes = RootShell.exec(
            "stat -c '%s|%Y' ${ChrootSafetyGuard.shellQuote(targetArchive)}",
            timeoutMs = 10_000L
        )
        val statParts = statRes.stdout.trim().split('|')
        val sizeBytes = statParts.getOrNull(0)?.toLongOrNull() ?: 0L
        val mtime = statParts.getOrNull(1)?.toLongOrNull() ?: (System.currentTimeMillis() / 1000L)

        if (sizeBytes <= 0L) {
            return Result.failure(IllegalStateException("El archivo de respaldo quedó vacío."))
        }

        val sizeMb = sizeBytes / (1024.0 * 1024.0)
        onLog(String.format("Respaldo creado: %s (%.2f MB)", fileName, sizeMb))

        // Aplicar límite automático de retención
        val retention = prefs.backupRetentionCount
        val pruned = enforceRetentionPolicy(retention, onLog)
        if (pruned > 0) {
            onLog("Política de retención ($retention): se eliminaron $pruned respaldo(s) antiguo(s).")
        }

        return Result.success(
            BackupEntry(
                fileName = fileName,
                fullPath = targetArchive,
                sizeBytes = sizeBytes,
                modifiedEpochSec = mtime
            )
        )
    }

    suspend fun enforceRetentionPolicy(
        retentionCount: Int,
        onLog: ((String) -> Unit)? = null
    ): Int {
        val all = listBackups()
        val toDelete = selectBackupsToPrune(all, retentionCount)
        var deleted = 0
        for (entry in toDelete) {
            val res = deleteBackup(entry.fileName)
            if (res.isSuccess) {
                deleted++
                onLog?.invoke("Eliminado respaldo antiguo: ${entry.fileName}")
            }
        }
        return deleted
    }

    fun selectBackupsToPrune(
        sortedNewestFirst: List<BackupEntry>,
        retentionCount: Int
    ): List<BackupEntry> {
        val keep = retentionCount.coerceAtLeast(1)
        return if (sortedNewestFirst.size > keep) {
            sortedNewestFirst.drop(keep)
        } else {
            emptyList()
        }
    }

    suspend fun deleteBackup(fileName: String): Result<Unit> {
        if (!validBackupNameRegex.matches(fileName)) {
            return Result.failure(SecurityException("Nombre de respaldo inválido: $fileName"))
        }
        val fullPath = "${ChrootConstants.HOST_BACKUP_DIR}/$fileName"
        val res = RootShell.exec("rm -f ${ChrootSafetyGuard.shellQuote(fullPath)}", timeoutMs = 10_000L)
        return if (res.isSuccess) Result.success(Unit)
        else Result.failure(IllegalStateException("Error eliminando respaldo: ${res.combinedOutput}"))
    }
}
