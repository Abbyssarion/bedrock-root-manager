package com.abbyssarion.bedrockrootmanager.server

import android.content.Context
import com.abbyssarion.bedrockrootmanager.chroot.ChrootManager
import com.abbyssarion.bedrockrootmanager.core.ChrootConstants
import com.abbyssarion.bedrockrootmanager.core.ChrootSafetyGuard
import com.abbyssarion.bedrockrootmanager.core.RootShell
import com.abbyssarion.bedrockrootmanager.data.PreferencesManager
import com.abbyssarion.bedrockrootmanager.installer.BedrockDownloader
import kotlinx.coroutines.delay
import java.io.File

/**
 * Actualizador seguro de Minecraft Bedrock Dedicated Server:
 * Descarga la última versión oficial (con cabeceras anti-403 o enlace manual .zip)
 * y actualiza binarios/definiciones manteniendo INTACTOS worlds/, server.properties,
 * allowlist.json y permissions.json.
 */
object BedrockUpdater {

    suspend fun updateBedrockServer(
        context: Context,
        prefs: PreferencesManager,
        manualZipUrl: String?,
        onLog: (String) -> Unit
    ): Result<String> {
        val mountRes = ChrootManager.ensureMounted(onLog)
        if (mountRes.isFailure) {
            return Result.failure(
                mountRes.exceptionOrNull() ?: IllegalStateException("Error montando chroot")
            )
        }

        val targetUrl = if (!manualZipUrl.isNullOrBlank()) {
            onLog("Usando enlace manual para actualizar: ${manualZipUrl.trim()}")
            manualZipUrl.trim()
        } else {
            val resolved = BedrockDownloader.resolveLatestBedrockLinuxUrl(onLog)
            if (resolved.isFailure) {
                return Result.failure(
                    resolved.exceptionOrNull() ?: IllegalStateException("No se pudo obtener la URL oficial")
                )
            }
            resolved.getOrThrow()
        }

        val cacheZip = File(context.cacheDir, "bedrock-server-update.zip")
        val downloadRes = BedrockDownloader.downloadFile(
            url = targetUrl,
            destination = cacheZip,
            useBrowserHeaders = true,
            verifyZipMagic = true,
            onLog = onLog
        )
        if (downloadRes.isFailure) {
            return Result.failure(
                downloadRes.exceptionOrNull() ?: IllegalStateException("Error descargando actualización")
            )
        }

        val wasRunning = BedrockServerController.isBedrockSessionAlive()
        val chrootTmpZip = "${ChrootConstants.CHROOT_DIR}/tmp/bedrock-update.zip"

        try {
            if (wasRunning) {
                onLog("Servidor activo: ejecutando apagado limpio ('stop') antes de actualizar...")
                val stopRes = BedrockServerController.stopServerCleanly(prefs, onStatus = onLog)
                if (stopRes.isFailure) {
                    return Result.failure(
                        IllegalStateException(
                            "No se pudo detener limpiamente el servidor antes de actualizar: " +
                                "${stopRes.exceptionOrNull()?.message}"
                        )
                    )
                }
                delay(1000L)
            }

            val quotedCache = ChrootSafetyGuard.shellQuote(cacheZip.absolutePath)
            val copyZipRes = RootShell.exec("cp -f $quotedCache $chrootTmpZip", timeoutMs = 60_000L)
            if (!copyZipRes.isSuccess) {
                return Result.failure(
                    IllegalStateException("Error copiando ZIP de actualización: ${copyZipRes.combinedOutput}")
                )
            }

            onLog("Extrayendo en carpeta temporal y protegiendo worlds/, server.properties, allowlist.json y permissions.json...")
            val updateScript = """
                set -e
                STAGE=/tmp/bedrock_update_stage
                DEST=${ChrootConstants.CHROOT_SERVER_DIR}
                rm -rf "${'$'}STAGE"
                mkdir -p "${'$'}STAGE" "${'$'}DEST"
                unzip -qo /tmp/bedrock-update.zip -d "${'$'}STAGE"

                # Conservar intactos los archivos del usuario si ya existen en destino
                [ -d "${'$'}DEST/worlds" ] && rm -rf "${'$'}STAGE/worlds"
                [ -f "${'$'}DEST/server.properties" ] && rm -f "${'$'}STAGE/server.properties"
                [ -f "${'$'}DEST/allowlist.json" ] && rm -f "${'$'}STAGE/allowlist.json"
                [ -f "${'$'}DEST/permissions.json" ] && rm -f "${'$'}STAGE/permissions.json"

                cp -af "${'$'}STAGE"/. "${'$'}DEST"/
                chmod +x "${'$'}DEST/bedrock_server"
                rm -rf "${'$'}STAGE" /tmp/bedrock-update.zip
            """.trimIndent()

            val updateRes = RootShell.execChrootStreaming(updateScript, timeoutMs = 180_000L, onLine = onLog)
            if (!updateRes.isSuccess) {
                return Result.failure(
                    IllegalStateException("Error aplicando actualización (código ${updateRes.exitCode})")
                )
            }

            val verify = RootShell.exec("test -x ${ChrootConstants.HOST_SERVER_BINARY}", timeoutMs = 10_000L)
            if (!verify.isSuccess) {
                return Result.failure(IllegalStateException("bedrock_server no quedó ejecutable tras actualizar"))
            }

            if (wasRunning) {
                onLog("Reiniciando el servidor Bedrock tras la actualización...")
                BedrockServerController.startServer(prefs, onStatus = onLog)
            }

            val version = BedrockDownloader.extractVersionFromUrl(targetUrl) ?: "nueva versión"
            val summary = "Actualizado a Bedrock $version conservando mundos y configuración."
            onLog("OK: $summary")
            return Result.success(summary)
        } finally {
            cacheZip.delete()
            RootShell.exec("rm -f $chrootTmpZip", timeoutMs = 10_000L)
        }
    }
}
