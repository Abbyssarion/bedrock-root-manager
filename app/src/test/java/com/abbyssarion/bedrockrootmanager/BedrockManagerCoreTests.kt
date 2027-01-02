package com.abbyssarion.bedrockrootmanager

import com.abbyssarion.bedrockrootmanager.backup.BackupEntry
import com.abbyssarion.bedrockrootmanager.backup.BackupManager
import com.abbyssarion.bedrockrootmanager.backup.WorldImporter
import com.abbyssarion.bedrockrootmanager.config.BedrockServerProperties
import com.abbyssarion.bedrockrootmanager.config.ServerPropertiesManager
import com.abbyssarion.bedrockrootmanager.core.ChrootConstants
import com.abbyssarion.bedrockrootmanager.core.ChrootSafetyGuard
import com.abbyssarion.bedrockrootmanager.core.RootShell
import com.abbyssarion.bedrockrootmanager.files.ServerFileManager
import com.abbyssarion.bedrockrootmanager.installer.BedrockDownloader
import com.abbyssarion.bedrockrootmanager.monitor.CpuTickSnapshot
import com.abbyssarion.bedrockrootmanager.monitor.SystemMonitor
import com.abbyssarion.bedrockrootmanager.server.PlayitController
import com.abbyssarion.bedrockrootmanager.server.ZeroTierController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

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

    @Test
    fun fileManager_sandboxAllowsOnlyInsideOptBedrock() {
        val (relRoot, fullRoot) = ServerFileManager.resolveSandboxedPath("")
        assertEquals("", relRoot)
        assertEquals("/data/local/debian_bedrock/opt/bedrock", fullRoot)

        val (relSub, fullSub) = ServerFileManager.resolveSandboxedPath("worlds/MiMundo/levelname.txt")
        assertEquals("worlds/MiMundo/levelname.txt", relSub)
        assertEquals("/data/local/debian_bedrock/opt/bedrock/worlds/MiMundo/levelname.txt", fullSub)

        assertEquals("worlds", ServerFileManager.getParentRelativePath("worlds/MiMundo"))
        assertEquals("", ServerFileManager.getParentRelativePath("worlds"))
        assertEquals("", ServerFileManager.getParentRelativePath(""))

        assertTrue(ServerFileManager.isLikelyEditableTextFile("allowlist.json"))
        assertTrue(ServerFileManager.isLikelyEditableTextFile("permissions.json"))
        assertTrue(ServerFileManager.isLikelyEditableTextFile("server.properties"))
        assertTrue(ServerFileManager.isLikelyEditableTextFile("levelname.txt"))
        assertFalse(ServerFileManager.isLikelyEditableTextFile("bedrock_server"))
        assertFalse(ServerFileManager.isLikelyEditableTextFile("000005.ldb"))
    }

    @Test(expected = SecurityException::class)
    fun fileManager_sandboxBlocksParentTraversal() {
        ServerFileManager.resolveSandboxedPath("worlds/../../etc/passwd")
    }

    @Test(expected = SecurityException::class)
    fun fileManager_sandboxBlocksAbsoluteSdcardPath() {
        ServerFileManager.resolveSandboxedPath("/sdcard/Download")
    }

    @Test(expected = SecurityException::class)
    fun fileManager_sandboxBlocksAbsoluteRootPath() {
        ServerFileManager.resolveSandboxedPath("/")
    }

    @Test(expected = SecurityException::class)
    fun fileManager_blocksInvalidEntryNameWithSlash() {
        ServerFileManager.validateSingleEntryName("../evil.txt")
    }

    @Test
    fun worldImporter_sanitizesNamesAndValidatesMcworldAndSubfolderZip() {
        assertEquals("Mi_Mundo", WorldImporter.sanitizeWorldName("Mi/Mundo.mcworld"))
        assertEquals("Supervivencia 2026", WorldImporter.sanitizeWorldName("Supervivencia 2026.zip"))
        assertEquals("Mundo_Importado", WorldImporter.sanitizeWorldName(".../.mcworld"))

        val tempDir = Files.createTempDirectory("bedrock_world_test").toFile()
        try {
            // Caso 1: .mcworld estándar con level.dat y db/ en la raíz
            val zip1 = File(tempDir, "root_world.mcworld")
            ZipOutputStream(FileOutputStream(zip1)).use { zos ->
                zos.putNextEntry(ZipEntry("level.dat"))
                zos.write("bedrock-level-data".toByteArray())
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("db/CURRENT"))
                zos.write("MANIFEST-000001".toByteArray())
                zos.closeEntry()
            }
            val extract1 = File(tempDir, "extract1")
            WorldImporter.extractZipSafely(zip1, extract1)
            val found1 = WorldImporter.findValidBedrockWorldRoot(extract1)
            assertNotNull(found1)
            assertEquals(extract1.canonicalPath, found1!!.canonicalPath)

            // Caso 2: .zip envuelto en una subcarpeta
            val zip2 = File(tempDir, "wrapped_world.zip")
            ZipOutputStream(FileOutputStream(zip2)).use { zos ->
                zos.putNextEntry(ZipEntry("MyBackupWorld/level.dat"))
                zos.write("bedrock-level-data".toByteArray())
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("MyBackupWorld/db/000001.ldb"))
                zos.write("chunk-data".toByteArray())
                zos.closeEntry()
            }
            val extract2 = File(tempDir, "extract2")
            WorldImporter.extractZipSafely(zip2, extract2)
            val found2 = WorldImporter.findValidBedrockWorldRoot(extract2)
            assertNotNull(found2)
            assertEquals("MyBackupWorld", found2!!.name)

            // Caso 3: .zip inválido (sin carpeta db/)
            val zip3 = File(tempDir, "invalid.zip")
            ZipOutputStream(FileOutputStream(zip3)).use { zos ->
                zos.putNextEntry(ZipEntry("level.dat"))
                zos.write("only-level-dat".toByteArray())
                zos.closeEntry()
            }
            val extract3 = File(tempDir, "extract3")
            WorldImporter.extractZipSafely(zip3, extract3)
            assertNull(WorldImporter.findValidBedrockWorldRoot(extract3))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test(expected = SecurityException::class)
    fun worldImporter_blocksZipSlipAttack() {
        val tempDir = Files.createTempDirectory("bedrock_zipslip_test").toFile()
        try {
            val maliciousZip = File(tempDir, "evil.zip")
            ZipOutputStream(FileOutputStream(maliciousZip)).use { zos ->
                zos.putNextEntry(ZipEntry("../../escaped.txt"))
                zos.write("pwned".toByteArray())
                zos.closeEntry()
            }
            WorldImporter.extractZipSafely(maliciousZip, File(tempDir, "out"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun playit_usesStandaloneV01526AndFixedSecretPathCommand() {
        assertEquals(
            "https://github.com/playit-cloud/playit-agent/releases/download/v0.15.26/playit-linux-aarch64",
            ChrootConstants.PLAYIT_STANDALONE_URL
        )
        assertEquals(
            "/usr/local/bin/playit --secret_path /root/.config/playit_gg/playit.toml -s",
            PlayitController.buildPlayitRunCommand()
        )
    }

    @Test
    fun rootShell_buildChrootCommandAlwaysPrependsExplicitPathAndHome() {
        val cmd = RootShell.buildChrootCommand("tmux -V")
        assertTrue(
            cmd.contains(
                "chroot /data/local/debian_bedrock /usr/bin/env " +
                    "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin HOME=/root"
            )
        )
        assertFalse(cmd.contains("/system/xbin/su"))
    }

    @Test
    fun zeroTier_validatesNetworkIdAndParsesListNetworksOutput() {
        assertTrue(ZeroTierController.isValidNetworkId("8056c2e21c000001"))
        assertTrue(ZeroTierController.isValidNetworkId("ABCDEF0123456789"))
        assertFalse(ZeroTierController.isValidNetworkId("8056c2e21c00000")) // 15 chars
        assertFalse(ZeroTierController.isValidNetworkId("8056c2e21c00000g")) // non-hex
        assertEquals("8056c2e21c000001", ZeroTierController.sanitizeNetworkId(" 8056-C2E2-1C00-0001 "))

        val listOk = """
            200 listnetworks <nwid> <name> <mac> <status> <type> <dev> <ZT assigned ips>
            200 listnetworks 8056c2e21c000001 Mi Red Privada 6a:12:34:56:78:9a OK PRIVATE zt0 10.147.20.42/24,fd80::1/40
        """.trimIndent()
        val parsedOk = ZeroTierController.parseListNetworksOutput(listOk, "8056c2e21c000001")
        assertEquals("8056c2e21c000001", parsedOk.networkId)
        assertEquals("10.147.20.42", parsedOk.assignedIp)
        assertEquals("Conectado (OK)", parsedOk.status)

        val listDenied = """
            200 listnetworks <nwid> <name> <mac> <status> <type> <dev> <ZT assigned ips>
            200 listnetworks 8056c2e21c000001  6a:12:34:56:78:9a ACCESS_DENIED PRIVATE zt0 -
        """.trimIndent()
        val parsedDenied = ZeroTierController.parseListNetworksOutput(listDenied, "8056c2e21c000001")
        assertNull(parsedDenied.assignedIp)
        assertTrue(parsedDenied.status.contains("ACCESS_DENIED"))

        assertEquals("a1b2c3d4e5", ZeroTierController.parseNodeIdFromInfo("200 info a1b2c3d4e5 1.14.2 ONLINE"))
    }
}
