package com.abbyssarion.bedrockrootmanager.monitor

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.abbyssarion.bedrockrootmanager.core.RootShell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface

data class SystemMetrics(
    val ramUsedMb: Long = 0L,
    val ramTotalMb: Long = 0L,
    val ramFreeMb: Long = 0L,
    val ramPercent: Float = 0f,
    val cpuUsagePercent: Float = 0f,
    val loadAvg1m: String = "0.00",
    val temperatureCelsius: Float? = null,
    val thermalZoneName: String = "",
    val localWifiIp: String = "Sin Wi-Fi"
)

data class CpuTickSnapshot(
    val total: Long,
    val idle: Long
)

data class RamSnapshot(
    val totalMb: Long,
    val availableMb: Long,
    val usedMb: Long,
    val usedPercent: Float
)

/**
 * Monitor en tiempo real leyendo directamente /proc/meminfo, /proc/stat, /proc/loadavg
 * y /sys/class/thermal/, con respaldo vía root (su) si SELinux restringe la lectura directa.
 */
object SystemMonitor {

    @Volatile
    private var previousCpuTicks: CpuTickSnapshot? = null

    suspend fun sampleMetrics(context: Context): SystemMetrics = withContext(Dispatchers.IO) {
        val ram = readRamSnapshot()
        val (cpuPct, load1m) = readCpuAndLoad()
        val (tempC, zoneName) = readTemperature()
        val ip = getLocalWifiIp(context)

        SystemMetrics(
            ramUsedMb = ram.usedMb,
            ramTotalMb = ram.totalMb,
            ramFreeMb = ram.availableMb,
            ramPercent = ram.usedPercent,
            cpuUsagePercent = cpuPct,
            loadAvg1m = load1m,
            temperatureCelsius = tempC,
            thermalZoneName = zoneName,
            localWifiIp = ip
        )
    }

    private suspend fun readRamSnapshot(): RamSnapshot {
        val content = readFileDirectOrRoot("/proc/meminfo") ?: return RamSnapshot(0, 0, 0, 0f)
        return parseMemInfo(content)
    }

    fun parseMemInfo(content: String): RamSnapshot {
        var totalKb = 0L
        var availableKb = -1L
        var freeKb = 0L
        var buffersKb = 0L
        var cachedKb = 0L

        content.lineSequence().forEach { line ->
            val parts = line.trim().split(Regex("\\s+"))
            if (parts.size < 2) return@forEach
            val value = parts[1].toLongOrNull() ?: return@forEach
            when (parts[0]) {
                "MemTotal:" -> totalKb = value
                "MemAvailable:" -> availableKb = value
                "MemFree:" -> freeKb = value
                "Buffers:" -> buffersKb = value
                "Cached:" -> cachedKb = value
            }
        }

        if (totalKb <= 0L) return RamSnapshot(0, 0, 0, 0f)
        val availKb = if (availableKb >= 0L) availableKb else (freeKb + buffersKb + cachedKb)
        val usedKb = (totalKb - availKb).coerceAtLeast(0L)
        val pct = (usedKb.toFloat() / totalKb.toFloat()).coerceIn(0f, 1f)

        return RamSnapshot(
            totalMb = totalKb / 1024L,
            availableMb = availKb / 1024L,
            usedMb = usedKb / 1024L,
            usedPercent = pct
        )
    }

    private suspend fun readCpuAndLoad(): Pair<Float, String> {
        val statText = readFileDirectOrRoot("/proc/stat")
        val loadText = readFileDirectOrRoot("/proc/loadavg")
        val load1m = loadText?.trim()?.split(Regex("\\s+"))?.firstOrNull() ?: "0.00"

        val current = statText?.lineSequence()?.firstOrNull { it.startsWith("cpu ") }
            ?.let { parseCpuStatLine(it) }

        val cpuPercent = if (current != null) {
            val prev = previousCpuTicks
            previousCpuTicks = current
            if (prev != null) {
                computeCpuUsagePercent(prev, current)
            } else {
                0f
            }
        } else {
            0f
        }
        return cpuPercent to load1m
    }

    fun parseCpuStatLine(line: String): CpuTickSnapshot? {
        val parts = line.trim().split(Regex("\\s+"))
        if (parts.size < 5 || parts[0] != "cpu") return null
        val nums = parts.drop(1).mapNotNull { it.toLongOrNull() }
        if (nums.size < 4) return null
        val idle = nums[3] + (nums.getOrNull(4) ?: 0L) // idle + iowait
        val total = nums.sum()
        return CpuTickSnapshot(total = total, idle = idle)
    }

    fun computeCpuUsagePercent(prev: CpuTickSnapshot, curr: CpuTickSnapshot): Float {
        val totalDelta = curr.total - prev.total
        val idleDelta = curr.idle - prev.idle
        if (totalDelta <= 0L) return 0f
        val busy = (totalDelta - idleDelta).coerceAtLeast(0L)
        return ((busy.toFloat() / totalDelta.toFloat()) * 100f).coerceIn(0f, 100f)
    }

    private suspend fun readTemperature(): Pair<Float?, String> {
        val zones = mutableListOf<Pair<String, Float>>()

        // Intentar lectura directa primero
        try {
            val thermalDir = File("/sys/class/thermal")
            val dirs = thermalDir.listFiles { f -> f.isDirectory && f.name.startsWith("thermal_zone") }
            if (dirs != null && dirs.isNotEmpty()) {
                for (zone in dirs) {
                    val type = runCatching { File(zone, "type").readText().trim() }.getOrNull().orEmpty()
                    val raw = runCatching { File(zone, "temp").readText().trim().toFloatOrNull() }.getOrNull()
                    if (raw != null) {
                        val celsius = normalizeThermalTemp(raw)
                        if (celsius != null) {
                            zones.add(type.ifEmpty { zone.name } to celsius)
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }

        // Si SELinux bloqueó la lectura directa, leer vía su
        if (zones.isEmpty()) {
            val script = """
                for z in /sys/class/thermal/thermal_zone*; do
                    [ -r "${'$'}z/temp" ] || continue
                    t=${'$'}(cat "${'$'}z/type" 2>/dev/null || basename "${'$'}z")
                    v=${'$'}(cat "${'$'}z/temp" 2>/dev/null || true)
                    echo "${'$'}t|${'$'}v"
                done
            """.trimIndent()
            val res = RootShell.exec(script, timeoutMs = 5_000L)
            if (res.isSuccess) {
                res.stdout.lineSequence().forEach { line ->
                    val idx = line.indexOf('|')
                    if (idx > 0) {
                        val type = line.substring(0, idx).trim()
                        val raw = line.substring(idx + 1).trim().toFloatOrNull()
                        val celsius = raw?.let { normalizeThermalTemp(it) }
                        if (celsius != null) {
                            zones.add(type to celsius)
                        }
                    }
                }
            }
        }

        if (zones.isEmpty()) return null to ""

        // Priorizar sensores CPU / SoC / AP antes que batería o piel
        val preferred = zones.filter { (name, _) ->
            val lower = name.lowercase()
            lower.contains("cpu") || lower.contains("soc") || lower.contains("tsens") ||
                lower.contains("ap") || lower.contains("big") || lower.contains("cluster") ||
                lower.contains("mtktscpu")
        }
        val chosen = (if (preferred.isNotEmpty()) preferred else zones)
            .maxByOrNull { it.second }
            ?: return null to ""

        return chosen.second to chosen.first
    }

    fun normalizeThermalTemp(raw: Float): Float? {
        val c = when {
            raw > 1000f -> raw / 1000f
            raw > 200f -> raw / 10f
            else -> raw
        }
        return if (c in 5f..120f) c else null
    }

    fun getLocalWifiIp(context: Context): String {
        try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val activeNetwork = cm?.activeNetwork
            val caps = activeNetwork?.let { cm.getNetworkCapabilities(it) }
            val linkProps = activeNetwork?.let { cm.getLinkProperties(it) }
            if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && linkProps != null) {
                val ipv4 = linkProps.linkAddresses
                    .mapNotNull { it.address as? Inet4Address }
                    .firstOrNull { !it.isLoopbackAddress && !it.isLinkLocalAddress }
                if (ipv4 != null) {
                    return ipv4.hostAddress ?: "Sin IP"
                }
            }

            // Respaldo escaneando interfaces wlan* / eth*
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            val prioritized = interfaces.sortedByDescending { iface ->
                val name = iface.name.lowercase()
                when {
                    name.startsWith("wlan") -> 3
                    name.startsWith("eth") -> 2
                    name.startsWith("ap") || name.startsWith("swlan") -> 1
                    else -> 0
                }
            }
            for (iface in prioritized) {
                if (!iface.isUp || iface.isLoopback) continue
                val addr = iface.inetAddresses.toList()
                    .filterIsInstance<Inet4Address>()
                    .firstOrNull { !it.isLoopbackAddress && !it.isLinkLocalAddress }
                if (addr != null) {
                    return addr.hostAddress ?: continue
                }
            }
        } catch (_: Exception) {
        }
        return "Sin red local"
    }

    private suspend fun readFileDirectOrRoot(path: String): String? {
        val direct = runCatching { File(path).readText() }.getOrNull()
        if (!direct.isNullOrBlank()) return direct
        return RootShell.readHostFile(path)
    }
}
