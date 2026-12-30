package com.abbyssarion.bedrockrootmanager.core

/**
 * Guardrails de seguridad estrictos para prevenir montajes prohibidos
 * o borrados accidentales fuera de /data/local/debian_bedrock.
 */
object ChrootSafetyGuard {

    /**
     * Valida que la ruta destino coincida exactamente con la constante fija del chroot.
     */
    fun validateExactChrootDir(path: String) {
        val normalized = path.trimEnd('/')
        if (normalized != ChrootConstants.CHROOT_DIR) {
            throw SecurityException(
                "Operación bloqueada: ruta '$path' no coincide con ${ChrootConstants.CHROOT_DIR}"
            )
        }
    }

    /**
     * Valida que solo se monten /proc, /sys, /dev y /dev/pts dentro del chroot,
     * bloqueando explícitamente /sdcard, /storage y particiones del sistema Android.
     */
    fun validateMountSpec(source: String, target: String) {
        val normSource = source.trim()
        val normTarget = target.trimEnd('/')

        for (forbidden in ChrootConstants.FORBIDDEN_MOUNT_PREFIXES) {
            if (normSource == forbidden || normSource.startsWith("$forbidden/") ||
                normTarget == forbidden || normTarget.startsWith("$forbidden/")
            ) {
                throw SecurityException(
                    "Montaje prohibido por seguridad: origen='$source', destino='$target'"
                )
            }
        }

        if (normTarget !in ChrootConstants.ALLOWED_MOUNT_TARGETS) {
            throw SecurityException(
                "Punto de montaje no autorizado: '$target'. Solo se permiten /proc, /sys, /dev y /dev/pts."
            )
        }
    }

    /**
     * Analiza el contenido de /proc/mounts y devuelve todos los puntos de montaje activos
     * ubicados en o dentro de /data/local/debian_bedrock, ordenados de mayor a menor profundidad
     * para desmontar de forma segura (ej. /dev/pts antes que /dev).
     */
    fun parseActiveChrootMounts(procMountsContent: String): List<String> {
        val prefix = ChrootConstants.CHROOT_DIR
        val mounts = linkedSetOf<String>()

        procMountsContent.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty()) return@forEach
            val parts = line.split(Regex("\\s+"))
            if (parts.size < 2) return@forEach
            val mountPoint = unescapeProcMountPath(parts[1]).trimEnd('/')
            if (mountPoint == prefix || mountPoint.startsWith("$prefix/")) {
                mounts.add(mountPoint)
            }
        }

        return mounts.sortedWith(
            compareByDescending<String> { it.count { ch -> ch == '/' } }
                .thenByDescending { it.length }
        )
    }

    /**
     * Verifica antes de cualquier borrado destructivo que la ruta sea exactamente el chroot
     * y que NO exista ningún punto de montaje activo en /proc/mounts dentro del contenedor.
     */
    fun assertSafeToDelete(targetPath: String, procMountsContent: String) {
        validateExactChrootDir(targetPath)
        val activeMounts = parseActiveChrootMounts(procMountsContent)
        if (activeMounts.isNotEmpty()) {
            throw SecurityException(
                "Borrado abortado: aún existen puntos montados dentro del chroot: ${activeMounts.joinToString(", ")}"
            )
        }
    }

    /**
     * Escapa un argumento para shell POSIX usando comillas simples seguras.
     */
    fun shellQuote(value: String): String {
        return "'" + value.replace("'", "'\"'\"'") + "'"
    }

    private fun unescapeProcMountPath(path: String): String {
        return path
            .replace("\\040", " ")
            .replace("\\011", "\t")
            .replace("\\012", "\n")
            .replace("\\134", "\\")
    }
}
