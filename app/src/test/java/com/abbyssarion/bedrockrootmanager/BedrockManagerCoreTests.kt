package com.abbyssarion.bedrockrootmanager

import com.abbyssarion.bedrockrootmanager.backup.BackupEntry
import com.abbyssarion.bedrockrootmanager.backup.BackupManager
import com.abbyssarion.bedrockrootmanager.config.BedrockServerProperties
import com.abbyssarion.bedrockrootmanager.config.ServerPropertiesManager
import com.abbyssarion.bedrockrootmanager.core.ChrootConstants
import com.abbyssarion.bedrockrootmanager.core.ChrootSafetyGuard
import com.abbyssarion.bedrockrootmanager.installer.BedrockDownloader
import com.abbyssarion.bedrockrootmanager.monitor.CpuTickSnapshot
import com.abbyssarion.bedrockrootmanager.monitor.SystemMonitor
import com.abbyssarion.bedrockrootmanager.server.PlayitController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BedrockManagerCoreTests {

    @Test
    fun safetyGuard_allowsOnlyStrictVirtualMounts() {
        ChrootSafetyGuard.validateMountSpec("proc", ChrootConstants.MOUNT_PROC)
        ChrootSafetyGuard.validateMountSpec("sysfs", ChrootConstants.MOUNT_SYS)
        ChrootSafetyGuard.validateMountSpec("/dev", ChrootConstants.MOUNT_DEV)
        ChrootSafetyGuard.validateMountSpec("/dev/pts", ChrootConstants.MOUNT_DEV_PTS)
    }

    @Test(expected = SecurityException::class)
    fun safetyGuard_blocksSdcardMount() {
        ChrootSafetyGuard.validateMountSpec("/sdcard", "${ChrootConstants.CHROOT_DIR}/sdcard")
    }

    @Test(expected = SecurityException::class)
    fun safetyGuard_blocksStorageMount() {
        ChrootSafetyGuard.validateMountSpec("/storage/emulated/0", "${ChrootConstants.CHROOT_DIR}/mnt/storage")
    }

    @Test(expected = SecurityException::class)
    fun safetyGuard_blocksSystemPartitionMount() {
        ChrootSafetyGuard.validateMountSpec("/system", "${ChrootConstants.CHROOT_DIR}/system")
    }

    @Test
    fun safetyGuard_parsesProcMountsDeepestFirst() {
        val sampleProcMounts = """
            /dev/block/dm-0 / ext4 ro 0 0
            proc /data/local/debian_bedrock/proc proc rw,relatime 0 0
            sysfs /data/local/debian_bedrock/sys sysfs rw,relatime 0 0
            tmpfs /data/local/debian_bedrock/dev tmpfs rw,nosuid 0 0
            devpts /data/local/debian_bedrock/dev/pts devpts rw,relatime 0 0
            /data/media /storage/emulated sdcardfs rw 0 0
        """.trimIndent()

        val mounts = ChrootSafetyGuard.parseActiveChrootMounts(sampleProcMounts)
        assertEquals(4, mounts.size)
        // /dev/pts debe desmontarse ANTES que /dev
        assertEquals("/data/local/debian_bedrock/dev/pts", mounts[0])
        assertTrue(mounts.indexOf("/data/local/debian_bedrock/dev/pts") < mounts.indexOf("/data/local/debian_bedrock/dev"))
    }

    @Test(expected = SecurityException::class)
    fun safetyGuard_refusesDeletionWhenMountsActive() {
        val sampleProcMounts = "devpts /data/local/debian_bedrock/dev/pts devpts rw 0 0\n"
        ChrootSafetyGuard.assertSafeToDelete(ChrootConstants.CHROOT_DIR, sampleProcMounts)
    }

    @Test(expected = SecurityException::class)
    fun safetyGuard_refusesDeletionOutsideChrootPath() {
        ChrootSafetyGuard.assertSafeToDelete("/data/local", "")
    }

    @Test
    fun safetyGuard_allowsDeletionWhenNoActiveMounts() {
        val sampleProcMounts = "/dev/block/dm-0 / ext4 ro 0 0\n"
        ChrootSafetyGuard.assertSafeToDelete(ChrootConstants.CHROOT_DIR, sampleProcMounts)
    }

    @Test
    fun bedrockDownloader_parsesMojangApiAndHtmlAndBrowserHeaders() {
        val apiJson = """
            {"result":{"links":[
              {"downloadType":"serverBedrockWindows","downloadUrl":"https://www.minecraft.net/bedrockdedicatedserver/bin-win/bedrock-server-1.21.51.02.zip"},
              {"downloadType":"serverBedrockLinux","downloadUrl":"https://www.minecraft.net/bedrockdedicatedserver/bin-linux/bedrock-server-1.21.51.02.zip"}
            ]}}
        """.trimIndent()

        val parsed = BedrockDownloader.parseBedrockUrlFromApiJson(apiJson)
        assertEquals(
            "https://www.minecraft.net/bedrockdedicatedserver/bin-linux/bedrock-server-1.21.51.02.zip",
            parsed
        )
        assertEquals("1.21.51.02", BedrockDownloader.extractVersionFromUrl(parsed!!))

        val req = BedrockDownloader.buildBrowserRequest(parsed)
        assertTrue(req.header("User-Agent")!!.contains("Chrome/120.0.0.0"))
        assertNotNull(req.header("Accept"))
        assertNotNull(req.header("Accept-Language"))
    }

    @Test
    fun bedrockDownloader_parsesPlayitArm64Release() {
        val releaseJson = """
            {"assets":[
              {"browser_download_url":"https://github.com/playit-cloud/playit-agent/releases/download/v2.1.1/playit-cli-linux-amd64"},
              {"browser_download_url":"https://github.com/playit-cloud/playit-agent/releases/download/v2.1.1/playit-cli-linux-aarch64"}
            ]}
        """.trimIndent()
        val url = BedrockDownloader.parsePlayitArm64UrlFromReleaseJson(releaseJson)
        assertEquals(
            "https://github.com/playit-cloud/playit-agent/releases/download/v2.1.1/playit-cli-linux-aarch64",
            url
        )
    }

    @Test
    fun serverProperties_parsesAndPreservesCommentsAndUnknownKeys() {
        val raw = """
            # Configuración original
            server-name=Mi Mundo
            gamemode=survival
            difficulty=hard
            view-distance=16
            tick-distance=6
            max-players=12
            custom-extra-key=keep-me
        """.trimIndent()

        val parsed = ServerPropertiesManager.parse(raw)
        assertEquals("Mi Mundo", parsed.serverName)
        assertEquals("hard", parsed.difficulty)
        assertEquals(16, parsed.viewDistance)
        assertEquals(6, parsed.tickDistance)
        assertEquals(12, parsed.maxPlayers)

        val updated = parsed.copy(
            serverName = "Bedrock 24/7",
            tickDistance = 8,
            allowCheats = true,
            serverPort = 19134
        )
        val merged = ServerPropertiesManager.mergeIntoRaw(raw, updated)
        assertTrue(merged.contains("# Configuración original"))
        assertTrue(merged.contains("custom-extra-key=keep-me"))
        assertTrue(merged.contains("server-name=Bedrock 24/7"))
        assertTrue(merged.contains("tick-distance=8"))
        assertTrue(merged.contains("allow-cheats=true"))
        assertTrue(merged.contains("server-port=19134"))
    }

    @Test
    fun playitParser_extractsClaimLinkAndPublicAddress() {
        val claimSample = "Visit link to setup https://playit.gg/claim/ab12CD34ef to link this agent."
        val parsedClaim = PlayitController.parsePlayitOutput(claimSample)
        assertEquals("https://playit.gg/claim/ab12CD34ef", parsedClaim.claimUrl)

        val tunnelSample = "TUNNELS\nminecraft-bedrock -> cool-world.gl.at.ply.gg:45123 -> 127.0.0.1:19132"
        val parsedTunnel = PlayitController.parsePlayitOutput(tunnelSample)
        assertEquals("cool-world.gl.at.ply.gg:45123", parsedTunnel.publicAddress)
    }

    @Test
    fun systemMonitor_parsesMemInfoCpuAndThermal() {
        val memInfo = """
            MemTotal:        8192000 kB
            MemFree:         1024000 kB
            MemAvailable:    3072000 kB
        """.trimIndent()
        val ram = SystemMonitor.parseMemInfo(memInfo)
        assertEquals(8000L, ram.totalMb)
        assertEquals(3000L, ram.availableMb)
        assertEquals(5000L, ram.usedMb)

        val prev = CpuTickSnapshot(total = 1000L, idle = 600L)
        val curr = CpuTickSnapshot(total = 1200L, idle = 700L)
        assertEquals(50f, SystemMonitor.computeCpuUsagePercent(prev, curr), 0.1f)

        assertEquals(48.5f, SystemMonitor.normalizeThermalTemp(48500f)!!, 0.01f)
        assertNull(SystemMonitor.normalizeThermalTemp(-10f))
    }

    @Test
    fun backupRetention_prunesOnlyOldestBeyondLimit() {
        val entries = (1..7).map { i ->
            BackupEntry("bedrock_backup_20261230_00000$i.tar.gz", "/sdcard/Download/BedrockBackups/f$i", 1000L, 100L - i)
        }
        val toPrune = BackupManager.selectBackupsToPrune(entries, retentionCount = 5)
        assertEquals(2, toPrune.size)
        assertFalse(toPrune.any { it.fileName.endsWith("01.tar.gz") })
        assertTrue(toPrune.any { it.fileName.endsWith("06.tar.gz") })
        assertTrue(toPrune.any { it.fileName.endsWith("07.tar.gz") })
    }
}
