package com.abbyssarion.bedrockrootmanager.files

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.abbyssarion.bedrockrootmanager.core.ChrootConstants
import com.abbyssarion.bedrockrootmanager.core.ChrootSafetyGuard
import com.abbyssarion.bedrockrootmanager.core.RootShell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

data class ServerFileItem(
    val name: String,
    val relativePath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val modifiedEpochSec: Long
)

/**
 * Explorador y editor de archivos restringido estrictamente a
 * /data/local/debian_bedrock/opt/bedrock.
 * Bloquea cualquier intento de traversal (`..`, rutas absolutas externas o symlinks fuera del root).
 */
object ServerFileManager {

    const val SERVER_ROOT = ChrootConstants.HOST_SERVER_DIR
    const val MAX_EDITABLE_TEXT_BYTES = 512L * 1024L // 512 KB

    private val textExtensions = setOf(
        "json", "properties", "txt", "cfg", "conf", "yml", "yaml",
        "log", "md", "ini", "lang", "mcmeta", "sh", "xml", "csv"
    )

    private val nonEditableBinaryExtensions = setOf(
        "ldb", "dat", "dat_old", "so", "zip", "gz", "tar", "xz",
        "mcworld", "mcpack", "mcaddon", "png", "jpg", "jpeg", "ogg", "fsb"
    )

    fun isLikelyEditableTextFile(fileName: String): Boolean {
        if (fileName == "bedrock_server") return false
        val ext = fileName.substringAfterLast('.', "").lowercase()
        if (ext.isEmpty()) return false
        if (ext in nonEditableBinaryExtensions) return false
        return ext in textExtensions
    }

    /**
     * Normaliza y valida una ruta relativa dentro de `/opt/bedrock`.
     * Devuelve Pair(normalizedRelativePath, absoluteHostPath).
     * Lanza SecurityException si hay cualquier intento de escapar fuera de SERVER_ROOT.
     */
    fun resolveSandboxedPath(relativePath: String): Pair<String, String> {
        val raw = relativePath.trim()
        if (raw.contains('\u0000') || raw.contains('\\')) {
            throw SecurityException("Ruta bloqueada: caracteres no permitidos.")
        }
        if (raw.startsWith("/")) {
            throw SecurityException("Ruta bloqueada: no se permiten rutas absolutas fuera de /opt/bedrock.")
        }

        val segments = raw.split('/').filter { it.isNotEmpty() }
        for (segment in segments) {
            if (segment == "." || segment == "..") {
                throw SecurityException("Ruta bloqueada: navegación fuera de /opt/bedrock prohibida ('$segment').")
            }
        }

        val normalizedRel = segments.joinToString("/")
        val fullPath = if (normalizedRel.isEmpty()) SERVER_ROOT else "$SERVER_ROOT/$normalizedRel"

        if (fullPath != SERVER_ROOT && !fullPath.startsWith("$SERVER_ROOT/")) {
            throw SecurityException("Acceso denegado fuera de $SERVER_ROOT")
        }

        return normalizedRel to fullPath
    }

    /**
     * Valida el nombre simple de un archivo o subcarpeta (sin separadores ni referencias relativas).
     */
    fun validateSingleEntryName(name: String): String {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || trimmed == "." || trimmed == "..") {
            throw SecurityException("Nombre de archivo o carpeta inválido.")
        }
        if (trimmed.contains('/') || trimmed.contains('\\') || trimmed.contains('\u0000')) {
            throw SecurityException("El nombre no puede contener '/' ni caracteres de control.")
        }
        return trimmed
    }

    fun getParentRelativePath(relativePath: String): String {
        val (norm, _) = resolveSandboxedPath(relativePath)
        if (norm.isEmpty()) return ""
        val idx = norm.lastIndexOf('/')
        return if (idx < 0) "" else norm.substring(0, idx)
    }

    /**
     * Verifica que una ruta existente en el sistema (siguiendo symlinks) siga estando dentro de SERVER_ROOT.
     */
    private suspend fun assertNotEscapingSymlink(hostPath: String) {
        val quoted = ChrootSafetyGuard.shellQuote(hostPath)
        val res = RootShell.exec(
            "if [ -e $quoted ] || [ -L $quoted ]; then readlink -f $quoted 2>/dev/null || echo $quoted; else echo $quoted; fi",
            timeoutMs = 10_000L
        )
        val resolved = res.stdout.trim().trimEnd('/')
        if (resolved.isNotEmpty() && resolved != SERVER_ROOT && !resolved.startsWith("$SERVER_ROOT/")) {
            throw SecurityException("Enlace simbólico bloqueado: apunta fuera de $SERVER_ROOT")
        }
    }

    suspend fun listDirectory(relativePath: String): Result<List<ServerFileItem>> =
        withContext(Dispatchers.IO) {
            try {
                val (normRel, hostDir) = resolveSandboxedPath(relativePath)
                assertNotEscapingSymlink(hostDir)

                val quotedDir = ChrootSafetyGuard.shellQuote(hostDir)
                val script = """
                    if [ ! -d $quotedDir ]; then
                        echo "__MISSING_DIR__"
                        exit 0
                    fi
                    for entry in $quotedDir/* $quotedDir/.[!.]* $quotedDir/..?*; do
                        [ -e "${'$'}entry" ] || [ -L "${'$'}entry" ] || continue
                        name=${'$'}(basename "${'$'}entry")
                        if [ -d "${'$'}entry" ]; then
                            kind="D"
                        else
                            kind="F"
                        fi
                        size=${'$'}(stat -c %s "${'$'}entry" 2>/dev/null || echo 0)
                        mtime=${'$'}(stat -c %Y "${'$'}entry" 2>/dev/null || echo 0)
                        printf '%s|%s|%s|%s\n' "${'$'}kind" "${'$'}size" "${'$'}mtime" "${'$'}name"
                    done
                """.trimIndent()

                val res = RootShell.exec(script, timeoutMs = 15_000L)
                if (!res.isSuccess) {
                    return@withContext Result.failure(
                        IllegalStateException("No se pudo listar la carpeta: ${res.combinedOutput}")
                    )
                }

                if (res.stdout.trim() == "__MISSING_DIR__") {
                    return@withContext Result.failure(
                        IllegalStateException(
                            "La carpeta /opt/bedrock aún no existe. Completa el Asistente de Configuración."
                        )
                    )
                }

                val items = res.stdout.lineSequence()
                    .mapNotNull { line ->
                        if (line.isBlank()) return@mapNotNull null
                        val parts = line.split('|', limit = 4)
                        if (parts.size != 4) return@mapNotNull null
                        val isDir = parts[0] == "D"
                        val size = parts[1].toLongOrNull() ?: 0L
                        val mtime = parts[2].toLongOrNull() ?: 0L
                        val name = parts[3]
                        if (name.isBlank() || name == "." || name == "..") return@mapNotNull null
                        val childRel = if (normRel.isEmpty()) name else "$normRel/$name"
                        ServerFileItem(
                            name = name,
                            relativePath = childRel,
                            isDirectory = isDir,
                            sizeBytes = size,
                            modifiedEpochSec = mtime
                        )
                    }
                    .sortedWith(
                        compareByDescending<ServerFileItem> { it.isDirectory }
                            .thenBy { it.name.lowercase() }
                    )
                    .toList()

                Result.success(items)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun readTextFile(relativePath: String): Result<String> = withContext(Dispatchers.IO) {
        try {
            val (_, hostPath) = resolveSandboxedPath(relativePath)
            if (hostPath == SERVER_ROOT) {
                return@withContext Result.failure(IllegalArgumentException("No se puede leer la raíz como archivo."))
            }
            assertNotEscapingSymlink(hostPath)

            val quoted = ChrootSafetyGuard.shellQuote(hostPath)
            val statRes = RootShell.exec(
                "test -f $quoted && stat -c %s $quoted",
                timeoutMs = 10_000L
            )
            if (!statRes.isSuccess) {
                return@withContext Result.failure(IllegalStateException("El archivo no existe o es un directorio."))
            }
            val sizeBytes = statRes.stdout.trim().toLongOrNull() ?: 0L
            if (sizeBytes > MAX_EDITABLE_TEXT_BYTES) {
                return@withContext Result.failure(
                    IllegalStateException(
                        "Archivo demasiado grande para el editor de texto (${sizeBytes / 1024} KB; máximo 512 KB)."
                    )
                )
            }

            val content = RootShell.readHostFile(hostPath)
                ?: return@withContext Result.failure(IllegalStateException("No se pudo leer el contenido del archivo."))
            Result.success(content)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun writeTextFile(relativePath: String, content: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                val (_, hostPath) = resolveSandboxedPath(relativePath)
                if (hostPath == SERVER_ROOT) {
                    return@withContext Result.failure(SecurityException("No se puede sobrescribir la raíz del servidor."))
                }
                assertNotEscapingSymlink(hostPath)
                val ok = RootShell.writeHostFile(hostPath, content)
                if (ok) Result.success(Unit)
                else Result.failure(IllegalStateException("No se pudo guardar el archivo."))
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun uploadFileFromUri(
        context: Context,
        uri: Uri,
        targetDirRelativePath: String
    ): Result<String> = withContext(Dispatchers.IO) {
        val tempFile = File(context.cacheDir, "upload_${System.currentTimeMillis()}.tmp")
        try {
            val (normDir, hostDir) = resolveSandboxedPath(targetDirRelativePath)
            assertNotEscapingSymlink(hostDir)

            val rawName = resolveDisplayName(context, uri)
            val safeName = validateSingleEntryName(rawName)
            val targetRel = if (normDir.isEmpty()) safeName else "$normDir/$safeName"
            val (_, hostDest) = resolveSandboxedPath(targetRel)

            val input = context.contentResolver.openInputStream(uri)
                ?: return@withContext Result.failure(IllegalStateException("No se pudo abrir el archivo seleccionado."))

            input.use { stream ->
                FileOutputStream(tempFile).use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var read: Int
                    while (stream.read(buffer).also { read = it } != -1) {
                        out.write(buffer, 0, read)
                    }
                }
            }

            val quotedSrc = ChrootSafetyGuard.shellQuote(tempFile.absolutePath)
            val quotedDir = ChrootSafetyGuard.shellQuote(hostDir)
            val quotedDest = ChrootSafetyGuard.shellQuote(hostDest)

            val res = RootShell.exec(
                "set -e; mkdir -p $quotedDir; cp -f $quotedSrc $quotedDest; chmod 644 $quotedDest",
                timeoutMs = 60_000L
            )
            if (!res.isSuccess) {
                return@withContext Result.failure(
                    IllegalStateException("Error subiendo archivo: ${res.combinedOutput}")
                )
            }
            Result.success(safeName)
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            tempFile.delete()
        }
    }

    suspend fun renameEntry(relativePath: String, newName: String): Result<String> =
        withContext(Dispatchers.IO) {
            try {
                val (normSrc, hostSrc) = resolveSandboxedPath(relativePath)
                if (normSrc.isEmpty()) {
                    return@withContext Result.failure(SecurityException("No se puede renombrar la carpeta raíz /opt/bedrock."))
                }
                assertNotEscapingSymlink(hostSrc)

                val safeNewName = validateSingleEntryName(newName)
                val parentRel = getParentRelativePath(normSrc)
                val targetRel = if (parentRel.isEmpty()) safeNewName else "$parentRel/$safeNewName"
                val (_, hostDest) = resolveSandboxedPath(targetRel)

                val quotedSrc = ChrootSafetyGuard.shellQuote(hostSrc)
                val quotedDest = ChrootSafetyGuard.shellQuote(hostDest)

                val script = """
                    set -e
                    if [ -e $quotedDest ]; then
                        echo "Ya existe un archivo o carpeta con ese nombre." >&2
                        exit 1
                    fi
                    mv $quotedSrc $quotedDest
                """.trimIndent()

                val res = RootShell.exec(script, timeoutMs = 15_000L)
                if (res.isSuccess) Result.success(safeNewName)
                else Result.failure(IllegalStateException(res.combinedOutput.ifBlank { "No se pudo renombrar." }))
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun deleteEntry(relativePath: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val (normTarget, hostTarget) = resolveSandboxedPath(relativePath)
            if (normTarget.isEmpty() || hostTarget == SERVER_ROOT || !hostTarget.startsWith("$SERVER_ROOT/")) {
                return@withContext Result.failure(SecurityException("No se permite eliminar la carpeta raíz /opt/bedrock."))
            }

            // Si es symlink, eliminar solo el symlink; si es archivo/carpeta real, validar sandbox
            val quotedTarget = ChrootSafetyGuard.shellQuote(hostTarget)
            val script = """
                set -e
                if [ -L $quotedTarget ] || [ -f $quotedTarget ]; then
                    rm -f $quotedTarget
                elif [ -d $quotedTarget ]; then
                    if ! rm --one-file-system -rf $quotedTarget 2>/dev/null; then
                        find $quotedTarget -xdev -depth -delete
                        rmdir $quotedTarget 2>/dev/null || true
                    fi
                else
                    exit 1
                fi
            """.trimIndent()

            val res = RootShell.exec(script, timeoutMs = 60_000L)
            if (res.isSuccess) Result.success(Unit)
            else Result.failure(IllegalStateException("Error al eliminar: ${res.combinedOutput}"))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String {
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
        return uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { "archivo_subido" }
            ?: "archivo_subido"
    }
}
