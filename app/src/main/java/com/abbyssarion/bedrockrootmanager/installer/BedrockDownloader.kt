package com.abbyssarion.bedrockrootmanager.installer

import com.abbyssarion.bedrockrootmanager.core.ChrootConstants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

/**
 * Descargador HTTP con cabeceras completas de navegador real para evitar bloqueos 403
 * de Microsoft/Mojang al consultar el endpoint oficial de Bedrock y descargar el .zip.
 */
object BedrockDownloader {

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(180, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    fun buildBrowserRequest(url: String): Request {
        return Request.Builder()
            .url(url)
            .header("User-Agent", ChrootConstants.BROWSER_USER_AGENT)
            .header("Accept", ChrootConstants.BROWSER_ACCEPT)
            .header("Accept-Language", ChrootConstants.BROWSER_ACCEPT_LANGUAGE)
            .header("Referer", ChrootConstants.MINECRAFT_DOWNLOAD_PAGE_URL)
            .header("Sec-Fetch-Dest", "document")
            .header("Sec-Fetch-Mode", "navigate")
            .header("Sec-Fetch-Site", "none")
            .header("Upgrade-Insecure-Requests", "1")
            .build()
    }

    /**
     * Extrae el enlace de descarga Linux del JSON oficial de
     * https://net-secondary.web.minecraft-services.net/api/v1.0/download/links
     */
    fun parseBedrockUrlFromApiJson(json: String): String? {
        // Busca el objeto que contiene "downloadType":"serverBedrockLinux" en cualquier orden de campos
        val patterns = listOf(
            Regex(""""downloadType"\s*:\s*"serverBedrockLinux"[^}]*?"downloadUrl"\s*:\s*"(https:[^"]+\.zip)""""),
            Regex(""""downloadUrl"\s*:\s*"(https:[^"]+\.zip)"[^}]*?"downloadType"\s*:\s*"serverBedrockLinux"""")
        )
        for (regex in patterns) {
            val match = regex.find(json)
            if (match != null) {
                return match.groupValues[1].replace("\\/", "/")
            }
        }
        // Fallback genérico dentro del JSON hacia bin-linux
        val genericLinux = Regex("""(https:[^"\\]+/bin-linux/bedrock-server-[0-9.]+\.zip)""")
        return genericLinux.find(json)?.groupValues?.get(1)?.replace("\\/", "/")
    }

    /**
     * Extrae el enlace .zip Linux directamente desde el HTML oficial de descargas de Minecraft.
     */
    fun parseBedrockUrlFromHtml(html: String): String? {
        val regex = Regex("""https://[^\s"'<>]+/bin-linux/bedrock-server-[0-9.]+\.zip""")
        return regex.find(html)?.value
    }

    /**
     * Extrae el número de versión desde el nombre del archivo zip (ej. 1.21.51.02).
     */
    fun extractVersionFromUrl(url: String): String? {
        val regex = Regex("""bedrock-server-([0-9]+(?:\.[0-9]+)+)\.zip""")
        return regex.find(url)?.groupValues?.get(1)
    }

    /**
     * Analiza el JSON de GitHub Releases de playit-cloud/playit-agent y devuelve el binario ARM64.
     */
    fun parsePlayitArm64UrlFromReleaseJson(json: String): String? {
        val preferred = Regex(
            """"browser_download_url"\s*:\s*"(https://[^"]*playit-cli-linux-aarch64)""""
        ).find(json)?.groupValues?.get(1)
        if (preferred != null) return preferred.replace("\\/", "/")

        val secondary = Regex(
            """"browser_download_url"\s*:\s*"(https://[^"]*playit-linux-aarch64)""""
        ).find(json)?.groupValues?.get(1)
        return secondary?.replace("\\/", "/")
    }

    /**
     * Consulta el endpoint oficial de Mojang (y página de respaldo) usando cabeceras de navegador
     * para obtener el último .zip de Minecraft Bedrock Dedicated Server para Linux.
     */
    suspend fun resolveLatestBedrockLinuxUrl(onLog: (String) -> Unit): Result<String> =
        withContext(Dispatchers.IO) {
            onLog("Consultando API oficial de descargas de Minecraft Bedrock...")
            try {
                val apiReq = buildBrowserRequest(ChrootConstants.MINECRAFT_DOWNLOAD_LINKS_API)
                client.newCall(apiReq).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val body = resp.body?.string().orEmpty()
                        val url = parseBedrockUrlFromApiJson(body)
                        if (!url.isNullOrBlank()) {
                            val version = extractVersionFromUrl(url) ?: "última"
                            onLog("Enlace oficial detectado (versión $version): $url")
                            return@withContext Result.success(url)
                        }
                        onLog("La API respondió ${resp.code}, pero no contenía enlace Linux. Probando página oficial...")
                    } else {
                        onLog("API oficial devolvió HTTP ${resp.code}. Probando página web oficial...")
                    }
                }
            } catch (e: Exception) {
                onLog("Aviso al consultar API oficial: ${e.message}. Probando página web oficial...")
            }

            try {
                val pageReq = buildBrowserRequest(ChrootConstants.MINECRAFT_DOWNLOAD_PAGE_URL)
                client.newCall(pageReq).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val html = resp.body?.string().orEmpty()
                        val url = parseBedrockUrlFromHtml(html)
                        if (!url.isNullOrBlank()) {
                            val version = extractVersionFromUrl(url) ?: "última"
                            onLog("Enlace detectado en página oficial (versión $version): $url")
                            return@withContext Result.success(url)
                        }
                    } else {
                        onLog("Página oficial devolvió HTTP ${resp.code}.")
                    }
                }
            } catch (e: Exception) {
                onLog("Error consultando página oficial: ${e.message}")
            }

            Result.failure(
                IllegalStateException(
                    "No se pudo detectar automáticamente el enlace oficial de Bedrock. " +
                        "Usa el Plan B ('Usar enlace manual .zip') pegando el enlace directo."
                )
            )
        }

    suspend fun resolveLatestPlayitArm64Url(onLog: (String) -> Unit): String =
        withContext(Dispatchers.IO) {
            onLog("Consultando última versión ARM64 de Playit.gg en GitHub...")
            try {
                val req = Request.Builder()
                    .url(ChrootConstants.PLAYIT_LATEST_RELEASE_API)
                    .header("User-Agent", ChrootConstants.BROWSER_USER_AGENT)
                    .header("Accept", "application/vnd.github+json")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val body = resp.body?.string().orEmpty()
                        val parsed = parsePlayitArm64UrlFromReleaseJson(body)
                        if (!parsed.isNullOrBlank()) {
                            onLog("Binario detectado: $parsed")
                            return@withContext parsed
                        }
                    }
                }
            } catch (e: Exception) {
                onLog("Aviso al consultar GitHub API (${e.message}), usando URL directa de respaldo...")
            }
            ChrootConstants.PLAYIT_DIRECT_FALLBACK_URL
        }

    /**
     * Descarga un archivo con streaming y reporte de progreso.
     * Si [verifyZipMagic] es true, verifica que el archivo descargado comience con 'PK\x03\x04'.
     */
    suspend fun downloadFile(
        url: String,
        destination: File,
        useBrowserHeaders: Boolean = true,
        verifyZipMagic: Boolean = false,
        onLog: (String) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        try {
            destination.parentFile?.mkdirs()
            if (destination.exists()) destination.delete()

            val request = if (useBrowserHeaders) {
                buildBrowserRequest(url)
            } else {
                Request.Builder()
                    .url(url)
                    .header("User-Agent", ChrootConstants.BROWSER_USER_AGENT)
                    .build()
            }

            onLog("Descargando: $url")
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException(
                            "Descarga rechazada (HTTP ${response.code} ${response.message}) para $url"
                        )
                    )
                }

                val body = response.body
                    ?: return@withContext Result.failure(IllegalStateException("Respuesta vacía del servidor"))

                val contentLength = body.contentLength()
                var totalBytes = 0L
                var lastLoggedPercent = -10
                var lastLoggedMb = 0L

                body.byteStream().use { input ->
                    FileOutputStream(destination).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            totalBytes += read

                            if (contentLength > 0) {
                                val percent = ((totalBytes * 100) / contentLength).toInt()
                                if (percent >= lastLoggedPercent + 10) {
                                    lastLoggedPercent = percent
                                    val mb = totalBytes / (1024.0 * 1024.0)
                                    val totalMb = contentLength / (1024.0 * 1024.0)
                                    onLog(String.format("Progreso: %d%% (%.1f / %.1f MB)", percent, mb, totalMb))
                                }
                            } else {
                                val currentMb = totalBytes / (1024L * 1024L)
                                if (currentMb >= lastLoggedMb + 5) {
                                    lastLoggedMb = currentMb
                                    onLog("Descargados ${currentMb} MB...")
                                }
                            }
                        }
                        output.flush()
                    }
                }

                if (totalBytes < 1024L) {
                    destination.delete()
                    return@withContext Result.failure(
                        IllegalStateException("El archivo descargado es demasiado pequeño ($totalBytes bytes).")
                    )
                }

                if (verifyZipMagic) {
                    val header = ByteArray(4)
                    val read = destination.inputStream().use { it.read(header) }
                    val isZip = read == 4 &&
                        header[0] == 0x50.toByte() &&
                        header[1] == 0x4B.toByte() &&
                        header[2] == 0x03.toByte() &&
                        header[3] == 0x04.toByte()
                    if (!isZip) {
                        destination.delete()
                        return@withContext Result.failure(
                            IllegalStateException(
                                "El archivo recibido no es un ZIP válido (posible bloqueo 403/HTML). " +
                                    "Intenta usar el enlace manual .zip."
                            )
                        )
                    }
                }

                val sizeMb = totalBytes / (1024.0 * 1024.0)
                onLog(String.format("Descarga completada: %.1f MB", sizeMb))
                Result.success(destination)
            }
        } catch (e: Exception) {
            destination.delete()
            Result.failure(e)
        }
    }
}
