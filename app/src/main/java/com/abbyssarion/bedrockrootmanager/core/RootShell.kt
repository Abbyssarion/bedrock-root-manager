package com.abbyssarion.bedrockrootmanager.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.TimeUnit

data class ShellResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String
) {
    val isSuccess: Boolean get() = exitCode == 0
    val combinedOutput: String
        get() = buildString {
            if (stdout.isNotBlank()) append(stdout.trimEnd())
            if (stderr.isNotBlank()) {
                if (isNotEmpty()) append('\n')
                append(stderr.trimEnd())
            }
        }
}

/**
 * Capa de ejecución Root (`su`) optimizada para Magisk/KernelSU/APatch.
 * Invoca siempre `"su"` directamente (nunca rutas absolutas obsoletas como `/system/xbin/su`)
 * para evitar `error=13, Permission denied` en versiones recientes de Magisk.
 * Tras validar `su -c id`, intenta usar `su -mm` (espacio de nombres de montaje global).
 */
object RootShell {

    // Invocación directa a "su" resolviendo vía PATH del sistema (sin rutas obsoletas)
    private const val SU_BINARY = "su"

    @Volatile
    private var cachedSuCommand: List<String>? = null

    private val suResolveLock = Any()

    /**
     * Ejecuta `su -c id` directamente para disparar la ventana emergente de Magisk/KernelSU/APatch
     * antes de probar `su -mm`.
     */
    private fun runDirectSuCheck(args: List<String>, timeoutSeconds: Long): Boolean {
        var proc: Process? = null
        return try {
            proc = ProcessBuilder(args)
                .redirectErrorStream(true)
                .start()
            val finished = proc.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                false
            } else {
                val out = proc.inputStream.bufferedReader().readText().trim()
                proc.exitValue() == 0 && out.contains("uid=0")
            }
        } catch (_: Exception) {
            proc?.destroyForcibly()
            false
        }
    }

    /**
     * Resuelve el comando root óptimo de forma segura:
     * 1. Primero ejecuta `su -c id` (con tiempo suficiente para que el usuario acepte el diálogo de Magisk/KernelSU).
     * 2. Solo tras confirmar `uid=0`, prueba `su -mm -c id` para habilitar el espacio de montaje global.
     */
    private fun resolveSuCommand(): List<String> {
        cachedSuCommand?.let { return it }
        synchronized(suResolveLock) {
            cachedSuCommand?.let { return it }

            val hasBasicRoot = runDirectSuCheck(
                args = listOf(SU_BINARY, "-c", "id"),
                timeoutSeconds = 30L
            )
            if (!hasBasicRoot) {
                // No cachear en fallo para permitir reintentar si el usuario otorga Root después
                return listOf(SU_BINARY)
            }

            val supportsMountMaster = runDirectSuCheck(
                args = listOf(SU_BINARY, "-mm", "-c", "id"),
                timeoutSeconds = 10L
            )
            val resolved = if (supportsMountMaster) listOf(SU_BINARY, "-mm") else listOf(SU_BINARY)
            cachedSuCommand = resolved
            return resolved
        }
    }

    fun resetCachedSuCommand() {
        synchronized(suResolveLock) {
            cachedSuCommand = null
        }
    }

    /**
     * Ejecuta un comando puntual directamente mediante `su -c "<command>"` invocando `"su"` sin rutas fijas.
     */
    suspend fun execDirectSuCommand(command: String, timeoutMs: Long = 15_000L): ShellResult =
        withContext(Dispatchers.IO) {
            var process: Process? = null
            try {
                process = ProcessBuilder(SU_BINARY, "-c", command).start()

                val stdoutBuilder = StringBuilder()
                val stderrBuilder = StringBuilder()

                val outThread = Thread {
                    try {
                        BufferedReader(InputStreamReader(process.inputStream, Charsets.UTF_8)).use { reader ->
                            var line: String?
                            while (reader.readLine().also { line = it } != null) {
                                stdoutBuilder.append(line).append('\n')
                            }
                        }
                    } catch (_: Exception) {
                    }
                }
                val errThread = Thread {
                    try {
                        BufferedReader(InputStreamReader(process.errorStream, Charsets.UTF_8)).use { reader ->
                            var line: String?
                            while (reader.readLine().also { line = it } != null) {
                                stderrBuilder.append(line).append('\n')
                            }
                        }
                    } catch (_: Exception) {
                    }
                }

                outThread.start()
                errThread.start()

                val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
                if (!finished) {
                    process.destroyForcibly()
                    outThread.join(500)
                    errThread.join(500)
                    return@withContext ShellResult(
                        exitCode = 124,
                        stdout = stdoutBuilder.toString().trimEnd(),
                        stderr = "Tiempo de espera agotado (${timeoutMs / 1000}s)"
                    )
                }

                outThread.join(1000)
                errThread.join(1000)

                ShellResult(
                    exitCode = process.exitValue(),
                    stdout = stdoutBuilder.toString().trimEnd(),
                    stderr = stderrBuilder.toString().trimEnd()
                )
            } catch (e: Exception) {
                process?.destroyForcibly()
                ShellResult(
                    exitCode = -1,
                    stdout = "",
                    stderr = "Error ejecutando su -c: ${e.message ?: e.javaClass.simpleName}"
                )
            }
        }

    /**
     * Comprobación inicial recomendada al abrir la app para provocar la solicitud de superusuario
     * mediante `su -c id` antes de lanzar operaciones con `su -mm`.
     */
    suspend fun requestInitialRootAccess(): Boolean = withContext(Dispatchers.IO) {
        resolveSuCommand()
        cachedSuCommand != null
    }

    /**
     * Espera con reintentos automáticos a que Magisk/KernelSU responda a `su -c id`
     * (especialmente útil inmediatamente después de reiniciar el teléfono).
     */
    suspend fun waitForRootAccess(
        maxAttempts: Int = 5,
        retryDelayMs: Long = 1500L
    ): Boolean {
        val attempts = maxAttempts.coerceAtLeast(1)
        repeat(attempts) { attempt ->
            if (requestInitialRootAccess()) {
                return true
            }
            if (attempt < attempts - 1) {
                delay(retryDelayMs)
            }
        }
        return false
    }

    suspend fun checkRootAccess(): Boolean {
        val result = execDirectSuCommand("id", timeoutMs = 15_000L)
        return result.isSuccess && result.stdout.contains("uid=0")
    }

    suspend fun exec(command: String, timeoutMs: Long = 60_000L): ShellResult =
        withContext(Dispatchers.IO) {
            var process: Process? = null
            try {
                val suCmd = resolveSuCommand()
                process = ProcessBuilder(suCmd).start()

                OutputStreamWriter(process.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(command)
                    writer.write("\nexit\n")
                    writer.flush()
                }

                val stdoutBuilder = StringBuilder()
                val stderrBuilder = StringBuilder()

                val outThread = Thread {
                    try {
                        BufferedReader(InputStreamReader(process.inputStream, Charsets.UTF_8)).use { reader ->
                            var line: String?
                            while (reader.readLine().also { line = it } != null) {
                                stdoutBuilder.append(line).append('\n')
                            }
                        }
                    } catch (_: Exception) {
                    }
                }

                val errThread = Thread {
                    try {
                        BufferedReader(InputStreamReader(process.errorStream, Charsets.UTF_8)).use { reader ->
                            var line: String?
                            while (reader.readLine().also { line = it } != null) {
                                stderrBuilder.append(line).append('\n')
                            }
                        }
                    } catch (_: Exception) {
                    }
                }

                outThread.start()
                errThread.start()

                val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
                if (!finished) {
                    process.destroyForcibly()
                    outThread.join(500)
                    errThread.join(500)
                    return@withContext ShellResult(
                        exitCode = 124,
                        stdout = stdoutBuilder.toString().trimEnd(),
                        stderr = "Tiempo de espera agotado (${timeoutMs / 1000}s)\n${stderrBuilder}".trim()
                    )
                }

                outThread.join(1000)
                errThread.join(1000)

                ShellResult(
                    exitCode = process.exitValue(),
                    stdout = stdoutBuilder.toString().trimEnd(),
                    stderr = stderrBuilder.toString().trimEnd()
                )
            } catch (e: Exception) {
                process?.destroyForcibly()
                ShellResult(
                    exitCode = -1,
                    stdout = "",
                    stderr = "Error ejecutando su: ${e.message ?: e.javaClass.simpleName}"
                )
            }
        }

    suspend fun execStreaming(
        command: String,
        timeoutMs: Long = 900_000L,
        onLine: (String) -> Unit
    ): ShellResult = withContext(Dispatchers.IO) {
        var process: Process? = null
        try {
            val suCmd = resolveSuCommand()
            process = ProcessBuilder(suCmd)
                .redirectErrorStream(true)
                .start()

            OutputStreamWriter(process.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(command)
                writer.write("\nexit\n")
                writer.flush()
            }

            val output = StringBuilder()
            val readerThread = Thread {
                try {
                    BufferedReader(InputStreamReader(process.inputStream, Charsets.UTF_8)).use { reader ->
                        var line: String?
                        while (reader.readLine().also { line = it } != null) {
                            val text = line ?: continue
                            output.append(text).append('\n')
                            onLine(text)
                        }
                    }
                } catch (_: Exception) {
                }
            }
            readerThread.start()

            val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroyForcibly()
                readerThread.join(500)
                return@withContext ShellResult(
                    exitCode = 124,
                    stdout = output.toString().trimEnd(),
                    stderr = "Tiempo de espera agotado (${timeoutMs / 1000}s)"
                )
            }

            readerThread.join(1000)
            ShellResult(
                exitCode = process.exitValue(),
                stdout = output.toString().trimEnd(),
                stderr = ""
            )
        } catch (e: Exception) {
            process?.destroyForcibly()
            val msg = "Error ejecutando comando root: ${e.message ?: e.javaClass.simpleName}"
            onLine(msg)
            ShellResult(exitCode = -1, stdout = "", stderr = msg)
        }
    }

    /**
     * Construye un comando chroot limpio aislando variables de Android (LD_PRELOAD, BOOTCLASSPATH, etc.)
     * y anteponiendo siempre `/usr/bin/env PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin HOME=/root`
     * para evitar que herede el PATH de Android (`/system/bin`) y falle al buscar `mkdir`, `tmux`, etc.
     */
    fun buildChrootCommand(innerCommand: String): String {
        val chrootDir = ChrootConstants.CHROOT_DIR
        val quotedInner = ChrootSafetyGuard.shellQuote(innerCommand)
        return "unset LD_PRELOAD LD_LIBRARY_PATH BOOTCLASSPATH ANDROID_ROOT ANDROID_DATA ANDROID_STORAGE EXTERNAL_STORAGE; " +
            "chroot $chrootDir /usr/bin/env " +
            "PATH=${ChrootConstants.CHROOT_PATH_ENV} " +
            "HOME=/root " +
            "USER=root " +
            "TERM=xterm-256color " +
            "LANG=C.UTF-8 " +
            "LC_ALL=C.UTF-8 " +
            "DEBIAN_FRONTEND=noninteractive " +
            "TMUX_TMPDIR=/tmp " +
            "/bin/sh -c $quotedInner"
    }

    suspend fun execChroot(innerCommand: String, timeoutMs: Long = 60_000L): ShellResult {
        return exec(buildChrootCommand(innerCommand), timeoutMs)
    }

    suspend fun execChrootStreaming(
        innerCommand: String,
        timeoutMs: Long = 900_000L,
        onLine: (String) -> Unit
    ): ShellResult {
        return execStreaming(buildChrootCommand(innerCommand), timeoutMs, onLine)
    }

    suspend fun readHostFile(path: String): String? {
        val quoted = ChrootSafetyGuard.shellQuote(path)
        val result = exec("cat $quoted", timeoutMs = 15_000L)
        return if (result.isSuccess) result.stdout else null
    }

    suspend fun writeHostFile(path: String, content: String): Boolean =
        withContext(Dispatchers.IO) {
            val tmpPath = "$path.tmp.${System.currentTimeMillis()}"
            val quotedPath = ChrootSafetyGuard.shellQuote(path)
            val quotedTmp = ChrootSafetyGuard.shellQuote(tmpPath)
            val marker = "EOF_BEDROCK_CFG_${System.nanoTime()}"
            val script = buildString {
                append("cat <<'$marker' > $quotedTmp\n")
                append(content)
                if (!content.endsWith("\n")) append('\n')
                append("$marker\n")
                append("mv -f $quotedTmp $quotedPath\n")
            }
            val result = exec(script, timeoutMs = 20_000L)
            result.isSuccess
        }
}
