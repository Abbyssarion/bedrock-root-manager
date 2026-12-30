package com.abbyssarion.bedrockrootmanager.backup

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.abbyssarion.bedrockrootmanager.config.ServerPropertiesManager
import com.abbyssarion.bedrockrootmanager.core.ChrootConstants
import com.abbyssarion.bedrockrootmanager.core.ChrootSafetyGuard
import com.abbyssarion.bedrockrootmanager.core.RootShell
import com.abbyssarion.bedrockrootmanager.data.PreferencesManager
import com.abbyssarion.bedrockrootmanager.server.BedrockServerController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

data class ImportedWorldResult(
    val worldName: String,
    val destinationPath: String,
    val serverPropertiesUpdated: Boolean,
    val serverWasStopped: Boolean
)

/**
 * Importa mundos exportados de Minecraft Bedrock (.mcworld o .zip):
 * 1. Si el servidor está activo, lo detiene limpiamente con `stop`.
 * 2. Descomprime el archivo en una carpeta temporal con protección contra Zip Slip.
 * 3. Valida la presencia de `level.dat` y el directorio `db/`.
 * 4. Copia el mundo a /data/local/debian_bedrock/opt/bedrock/worlds/<nombre_mundo>.
 * 5. Opcionalmente actualiza `level-name` en server.properties.
 * 6. Limpia siempre todos los archivos temporales.
 */
object WorldImporter {

    private const val MAX_EXTRACT_BYTES = 2L * 1024L * 1024L * 1024L // 2 GB límite de seguridad

    /**
     * Obtiene el nombre de archivo visible desde un Uri de Storage Access Framework.
     */
    fun getDisplayName(context: Context, uri: Uri): String {
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = cursor.getString(idx)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { "mundo_importado.mcworld" }
            ?: "mundo_importado.mcworld"
    }

    /**
     * Limpia y sanitiza el nombre de carpeta destino del mundo para evitar caracteres peligrosos
     * o escapes de ruta (`..`, `/`, `\`).
     */
    fun sanitizeWorldName(rawName: String): String {
        val withoutExt = rawName
            .trim()
            .replace(Regex("""(?i)\.(mcworld|zip)$"""), "")
            .trim()

        val cleaned = withoutExt
            .replace(Regex("""[/\\:*?"<>|\u0000-\u001F]"""), "_")
            .replace(Regex("""\.\.+"""), "_")
            .trim(' ', '.', '_')

        return cleaned.take(64).ifBlank { "Mundo_Importado" }
    }

    /**
     * Busca la carpeta raíz válida de un mundo Bedrock (la que contiene `level.dat` y `db/`).
     * Soporta tanto archivos .mcworld con `level.dat` en la raíz como archivos .zip envueltos
     * en una subcarpeta.
     */
    fun findValidBedrockWorldRoot(extractedRoot: File): File? {
        if (isValidBedrockWorldDir(extractedRoot)) {
            return extractedRoot
        }
        val queue = ArrayDeque<Pair<File, Int>>()
        queue.add(extractedRoot to 0)
        while (queue.isNotEmpty()) {
            val (dir, depth) = queue.removeFirst()
            if (depth >= 3) continue
            val children = dir.listFiles { f -> f.isDirectory && !f.name.startsWith("__MACOSX") }
                ?: continue
            for (child in children.sortedBy { it.name }) {
                if (isValidBedrockWorldDir(child)) {
                    return child
                }
                queue.add(child to depth + 1)
            }
        }
        return null
    }

    fun isValidBedrockWorldDir(dir: File): Boolean {
        val levelDat = File(dir, "level.dat")
        val dbDir = File(dir, "db")
        return levelDat.isFile && levelDat.length() > 0L && dbDir.isDirectory
    }

    /**
     * Descomprime un archivo .mcworld/.zip en [destDir] validando Zip Slip y tamaño máximo.
     */
    fun extractZipSafely(zipFile: File, destDir: File) {
        destDir.mkdirs()
        val canonicalDest = destDir.canonicalPath + File.separator
        var totalExtractedBytes = 0L
        var entriesCount = 0

        ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zis ->
            val buffer = ByteArray(64 * 1024)
            var entry = zis.nextEntry
            while (entry != null) {
                entriesCount++
                val normalizedName = entry.name.replace('\\', '/')
                val outFile = File(destDir, normalizedName)
                val canonicalOut = outFile.canonicalPath
                if (!canonicalOut.startsWith(canonicalDest)) {
                    throw SecurityException("Archivo ZIP inválido (intento de Zip Slip): ${entry.name}")
                }

                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    FileOutputStream(outFile).use { fos ->
                        var read: Int
                        while (zis.read(buffer).also { read = it } != -1) {
                            totalExtractedBytes += read
                            if (totalExtractedBytes > MAX_EXTRACT_BYTES) {
                                throw IllegalStateException("El archivo excede el límite seguro de 2 GB al descomprimir.")
                            }
                            fos.write(buffer, 0, read)
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        if (entriesCount == 0) {
            throw IllegalStateException("El archivo seleccionado está vacío o no es un ZIP/.mcworld válido.")
        }
    }

    suspend fun importWorld(
        context: Context,
        uri: Uri,
        desiredWorldName: String,
        updateServerProperties: Boolean,
        prefs: PreferencesManager,
        onLog: (String) -> Unit
    ): Result<ImportedWorldResult> = withContext(Dispatchers.IO) {
        val worldName = sanitizeWorldName(desiredWorldName)
        val worldsBaseHost = "${ChrootConstants.HOST_SERVER_DIR}/worlds"
        val destHostDir = "$worldsBaseHost/$worldName"

        if (!destHostDir.startsWith("$worldsBaseHost/") || worldName.contains("/") || worldName.contains("..")) {
            return@withContext Result.failure(
                SecurityException("Nombre de mundo no permitido: '$worldName'")
            )
        }

        val tempRoot = File(context.cacheDir, "world_import_${System.currentTimeMillis()}")
        val tempArchive = File(tempRoot, "world_archive.zip")
        val extractDir = File(tempRoot, "extracted")

        try {
            tempRoot.mkdirs()
            val displayName = getDisplayName(context, uri)
            onLog("Leyendo archivo seleccionado: $displayName")

            val inputStream = context.contentResolver.openInputStream(uri)
                ?: return@withContext Result.failure(
                    IllegalStateException("No se pudo abrir el archivo seleccionado.")
                )

            var copiedBytes = 0L
            inputStream.use { input ->
                FileOutputStream(tempArchive).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var read: Int
                    while (input.read(buffer).also { read = it } != -1) {
                        output.write(buffer, 0, read)
                        copiedBytes += read
                    }
                }
            }
            onLog(String.format("Archivo copiado a carpeta temporal (%.2f MB).", copiedBytes / (1024.0 * 1024.0)))

            onLog("Descomprimiendo archivo en carpeta temporal segura...")
            extractZipSafely(tempArchive, extractDir)

            onLog("Validando estructura de mundo Bedrock (level.dat y carpeta db/)...")
            val worldRoot = findValidBedrockWorldRoot(extractDir)
                ?: return@withContext Result.failure(
                    IllegalStateException(
                        "Archivo inválido: no se encontraron 'level.dat' y la carpeta 'db/'. " +
                            "Asegúrate de seleccionar un mundo exportado de Minecraft Bedrock (.mcworld o .zip)."
                    )
                )
            onLog("Estructura válida confirmada en: ${worldRoot.name}")

            // Si el servidor está encendido, hacer apagado limpio con `stop` antes de copiar
            val wasRunning = BedrockServerController.isBedrockSessionAlive()
            if (wasRunning) {
                onLog("El servidor está activo: enviando 'stop' para apagado limpio antes de importar...")
                val stopRes = BedrockServerController.stopServerCleanly(prefs, onStatus = onLog)
                if (stopRes.isFailure) {
                    return@withContext Result.failure(
                        IllegalStateException(
                            "Importación cancelada: no se pudo detener limpiamente el servidor " +
                                "(${stopRes.exceptionOrNull()?.message})."
                        )
                    )
                }
            }

            // Copiar mundo a /data/local/debian_bedrock/opt/bedrock/worlds/<nombre_mundo>
            onLog("Copiando mundo a $destHostDir...")
            val quotedSrc = ChrootSafetyGuard.shellQuote(worldRoot.absolutePath)
            val quotedWorldsBase = ChrootSafetyGuard.shellQuote(worldsBaseHost)
            val quotedDest = ChrootSafetyGuard.shellQuote(destHostDir)

            val copyScript = """
                set -e
                mkdir -p $quotedWorldsBase
                if [ -d $quotedDest ]; then
                    if ! rm --one-file-system -rf $quotedDest 2>/dev/null; then
                        find $quotedDest -xdev -depth -delete
                        rmdir $quotedDest 2>/dev/null || true
                    fi
                fi
                mkdir -p $quotedDest
                cp -a $quotedSrc/. $quotedDest/
                chmod -R u+rwX,go+rX $quotedDest
                test -f $quotedDest/level.dat && test -d $quotedDest/db
            """.trimIndent()

            val copyRes = RootShell.exec(copyScript, timeoutMs = 180_000L)
            if (!copyRes.isSuccess) {
                return@withContext Result.failure(
                    IllegalStateException("Error copiando el mundo al servidor: ${copyRes.combinedOutput}")
                )
            }
            onLog("Mundo copiado y verificado correctamente en worlds/$worldName.")

            var updatedProps = false
            if (updateServerProperties) {
                onLog("Actualizando 'level-name=$worldName' en server.properties...")
                val loadRes = ServerPropertiesManager.load()
                if (loadRes.isSuccess) {
                    val (raw, currentProps) = loadRes.getOrThrow()
                    val saveRes = ServerPropertiesManager.save(
                        raw,
                        currentProps.copy(levelName = worldName)
                    )
                    if (saveRes.isSuccess) {
                        updatedProps = true
                        onLog("server.properties actualizado: level-name=$worldName")
                    } else {
                        onLog("Aviso: el mundo se importó, pero no se pudo actualizar server.properties.")
                    }
                } else {
                    onLog("Aviso: no se encontró server.properties para actualizar level-name.")
                }
            }

            Result.success(
                ImportedWorldResult(
                    worldName = worldName,
                    destinationPath = destHostDir,
                    serverPropertiesUpdated = updatedProps,
                    serverWasStopped = wasRunning
                )
            )
        } catch (e: Exception) {
            onLog("Error importando mundo: ${e.message}")
            Result.failure(e)
        } finally {
            onLog("Limpiando archivos temporales de importación...")
            tempRoot.deleteRecursively()
        }
    }
}
