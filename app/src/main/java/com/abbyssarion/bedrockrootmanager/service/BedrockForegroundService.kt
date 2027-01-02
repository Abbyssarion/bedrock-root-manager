package com.abbyssarion.bedrockrootmanager.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.abbyssarion.bedrockrootmanager.MainActivity
import com.abbyssarion.bedrockrootmanager.R
import com.abbyssarion.bedrockrootmanager.chroot.ChrootManager
import com.abbyssarion.bedrockrootmanager.data.PreferencesManager
import com.abbyssarion.bedrockrootmanager.server.BedrockServerController
import com.abbyssarion.bedrockrootmanager.server.PlayitController
import com.abbyssarion.bedrockrootmanager.server.ServerRunState
import com.abbyssarion.bedrockrootmanager.server.ServerRuntimeState
import com.abbyssarion.bedrockrootmanager.server.ZeroTierController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * ForegroundService persistente 24/7 con WakeLock, WifiLock, Escudo OOM (-1000) y Watchdog
 * que reinicia el servidor Bedrock solo si cae inesperadamente (nunca si el usuario lo detuvo).
 */
class BedrockForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val actionMutex = Mutex()
    private lateinit var prefs: PreferencesManager

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var watchdogJob: Job? = null

    private val recentCrashTimestamps = ArrayDeque<Long>()

    override fun onCreate() {
        super.onCreate()
        prefs = PreferencesManager(this)
        createNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_SYNC_STATE

        startForeground(NOTIFICATION_ID, buildNotification("Iniciando servicio 24/7..."))
        acquireLocks()
        ensureWatchdogRunning()

        serviceScope.launch {
            actionMutex.withLock {
                when (action) {
                    ACTION_START_SERVER -> {
                        BedrockServerController.startServer(prefs)
                    }

                    ACTION_STOP_SERVER_CLEAN -> {
                        BedrockServerController.stopServerCleanly(prefs)
                        maybeStopForegroundService()
                    }

                    ACTION_FORCE_KILL_SERVER -> {
                        BedrockServerController.forceKillServer(prefs)
                        maybeStopForegroundService()
                    }

                    ACTION_RESTART_SERVER -> {
                        ServerRuntimeState.updateServerState(
                            ServerRunState.RESTARTING,
                            "Guardando mundo y reiniciando servidor..."
                        )
                        val stopRes = BedrockServerController.stopServerCleanly(prefs)
                        if (stopRes.isSuccess) {
                            delay(1000L)
                            BedrockServerController.startServer(prefs)
                        }
                    }

                    ACTION_START_PLAYIT -> {
                        prefs.autoStartPlayit = true
                        PlayitController.startPlayit()
                    }

                    ACTION_STOP_PLAYIT -> {
                        prefs.autoStartPlayit = false
                        PlayitController.stopPlayit()
                        maybeStopForegroundService()
                    }

                    ACTION_START_ZEROTIER -> {
                        val nwid = prefs.zeroTierNetworkId
                        val res = ZeroTierController.startZeroTier(nwid)
                        if (res.isSuccess) {
                            prefs.autoStartZeroTier = true
                        } else {
                            ServerRuntimeState.setBanner(
                                res.exceptionOrNull()?.message ?: "Error iniciando ZeroTier"
                            )
                        }
                    }

                    ACTION_STOP_ZEROTIER -> {
                        prefs.autoStartZeroTier = false
                        ZeroTierController.stopZeroTier(prefs.zeroTierNetworkId)
                        maybeStopForegroundService()
                    }

                    ACTION_AUTO_START_ON_BOOT -> {
                        // Esperar a que Magisk y /data/local estén listos tras reinicio con reintentos vía `su`
                        delay(5000L)
                        if (prefs.autoStartOnBoot && prefs.isSetupCompleted) {
                            val chrootReady = ChrootManager.isChrootInstalledViaSu(
                                maxAttempts = 8,
                                retryDelayMs = 2000L,
                                retryIfMissing = true
                            )
                            if (chrootReady) {
                                BedrockServerController.startServer(prefs)
                                if (prefs.autoStartPlayit) {
                                    PlayitController.startPlayit()
                                }
                                if (prefs.autoStartZeroTier && ZeroTierController.isValidNetworkId(prefs.zeroTierNetworkId)) {
                                    ZeroTierController.startZeroTier(prefs.zeroTierNetworkId)
                                }
                            } else {
                                ServerRuntimeState.updateServerState(
                                    ServerRunState.ERROR,
                                    "No se pudo verificar el chroot tras el reinicio (Magisk/su no respondió)."
                                )
                            }
                        } else {
                            maybeStopForegroundService()
                        }
                    }

                    ACTION_SYNC_STATE -> {
                        syncRealProcessState()
                    }
                }
                refreshNotification()
            }
        }

        return START_STICKY
    }

    override fun onDestroy() {
        watchdogJob?.cancel()
        releaseLocks()
        ServerRuntimeState.updateWatchdog {
            it.copy(serviceActive = false, wakeLockHeld = false, wifiLockHeld = false)
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun acquireLocks() {
        try {
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "BedrockRootManager::ServerWakeLock"
                ).apply {
                    setReferenceCounted(false)
                }
            }
            if (wakeLock?.isHeld != true) {
                wakeLock?.acquire()
            }
        } catch (_: Exception) {
        }

        try {
            if (wifiLock == null) {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                val lockMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    @Suppress("DEPRECATION")
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm.createWifiLock(lockMode, "BedrockRootManager::WifiLock").apply {
                    setReferenceCounted(false)
                }
            }
            if (wifiLock?.isHeld != true) {
                wifiLock?.acquire()
            }
        } catch (_: Exception) {
        }

        ServerRuntimeState.updateWatchdog {
            it.copy(
                serviceActive = true,
                wakeLockHeld = wakeLock?.isHeld == true,
                wifiLockHeld = wifiLock?.isHeld == true
            )
        }
    }

    private fun releaseLocks() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {
        }
        try {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        } catch (_: Exception) {
        }
    }

    private fun ensureWatchdogRunning() {
        if (watchdogJob?.isActive == true) return
        watchdogJob = serviceScope.launch {
            while (isActive) {
                delay(WATCHDOG_INTERVAL_MS)
                actionMutex.withLock {
                    runWatchdogTick()
                }
            }
        }
    }

    private suspend fun syncRealProcessState() {
        val bedrockAlive = BedrockServerController.isBedrockSessionAlive()
        val playitStatus = PlayitController.refreshStatus()
        val zeroTierStatus = ZeroTierController.refreshStatus(prefs.zeroTierNetworkId)
        if (bedrockAlive) {
            val pids = BedrockServerController.applyOomShield()
            ServerRuntimeState.updateWatchdog { it.copy(protectedPids = pids) }
            ServerRuntimeState.updateServerState(ServerRunState.RUNNING)
        } else {
            ServerRuntimeState.updateServerState(ServerRunState.STOPPED)
            if (!playitStatus.isRunning && !zeroTierStatus.isRunning && !prefs.serverDesiredRunning) {
                maybeStopForegroundService()
            }
        }
    }

    private suspend fun runWatchdogTick() {
        val bedrockAlive = BedrockServerController.isBedrockSessionAlive()
        val playitStatus = PlayitController.refreshStatus()
        val zeroTierStatus = ZeroTierController.refreshStatus(prefs.zeroTierNetworkId)

        if (bedrockAlive) {
            val pids = BedrockServerController.applyOomShield()
            ServerRuntimeState.updateWatchdog {
                it.copy(
                    serviceActive = true,
                    wakeLockHeld = wakeLock?.isHeld == true,
                    wifiLockHeld = wifiLock?.isHeld == true,
                    protectedPids = pids
                )
            }
            if (ServerRuntimeState.serverState.value != ServerRunState.STOPPING &&
                ServerRuntimeState.serverState.value != ServerRunState.RESTARTING
            ) {
                ServerRuntimeState.updateServerState(ServerRunState.RUNNING)
            }
        } else {
            // Verificar si el servidor se cayó inesperadamente (NO detenido por el usuario)
            if (prefs.serverDesiredRunning && !prefs.intentionalStop) {
                val now = System.currentTimeMillis()
                while (recentCrashTimestamps.isNotEmpty() && now - recentCrashTimestamps.first() > CRASH_WINDOW_MS) {
                    recentCrashTimestamps.removeFirst()
                }
                if (recentCrashTimestamps.size >= MAX_CRASH_RESTARTS_IN_WINDOW) {
                    prefs.serverDesiredRunning = false
                    ServerRuntimeState.updateWatchdog {
                        it.copy(
                            lastMessage = "Watchdog pausado: demasiadas caídas seguidas (5 en 5 min)."
                        )
                    }
                    ServerRuntimeState.updateServerState(
                        ServerRunState.ERROR,
                        "Watchdog pausado por caídas repetidas; revisa la consola."
                    )
                } else {
                    recentCrashTimestamps.addLast(now)
                    ServerRuntimeState.updateWatchdog {
                        it.copy(
                            autoRestartCount = it.autoRestartCount + 1,
                            lastMessage = "Caída inesperada detectada: reiniciando automáticamente..."
                        )
                    }
                    ServerRuntimeState.updateServerState(
                        ServerRunState.RESTARTING,
                        "Watchdog reiniciando servidor tras caída inesperada..."
                    )
                    BedrockServerController.startServer(prefs)
                }
            } else {
                ServerRuntimeState.updateServerState(ServerRunState.STOPPED)
                if (!playitStatus.isRunning && !zeroTierStatus.isRunning) {
                    maybeStopForegroundService()
                }
            }
        }

        refreshNotification()
    }

    private suspend fun maybeStopForegroundService() {
        val bedrockAlive = BedrockServerController.isBedrockSessionAlive()
        val playitAlive = PlayitController.isPlayitRunning()
        val zeroTierAlive = ZeroTierController.isZeroTierRunning()
        if (!bedrockAlive && !playitAlive && !zeroTierAlive && !prefs.serverDesiredRunning) {
            releaseLocks()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun refreshNotification() {
        val state = ServerRuntimeState.serverState.value
        val playit = ServerRuntimeState.playitStatus.value
        val zt = ServerRuntimeState.zeroTierStatus.value
        val wd = ServerRuntimeState.watchdogStatus.value

        val text = buildString {
            append("Servidor: ${state.label}")
            if (playit.isRunning) {
                append(" · Playit: Activo")
            }
            if (zt.isRunning) {
                append(" · ZeroTier: ${zt.assignedIp ?: "Activo"}")
            }
            if (wd.protectedPids.isNotEmpty()) {
                append(" · OOM -1000 (${wd.protectedPids.size})")
            }
        }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun buildNotification(contentText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, BedrockForegroundService::class.java).apply {
            action = ACTION_STOP_SERVER_CLEAN
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_server_notification)
            .setContentTitle("Bedrock Root Manager (24/7)")
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openPending)
            .addAction(0, "Apagado limpio", stopPending)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Servidor Minecraft Bedrock 24/7",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Mantiene activos WakeLock, WifiLock y el Watchdog del servidor Bedrock."
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    companion object {
        private const val CHANNEL_ID = "bedrock_server_24_7"
        private const val NOTIFICATION_ID = 19132
        private const val WATCHDOG_INTERVAL_MS = 8_000L
        private const val CRASH_WINDOW_MS = 5 * 60 * 1000L
        private const val MAX_CRASH_RESTARTS_IN_WINDOW = 5

        const val ACTION_START_SERVER = "com.abbyssarion.bedrockrootmanager.START_SERVER"
        const val ACTION_STOP_SERVER_CLEAN = "com.abbyssarion.bedrockrootmanager.STOP_SERVER_CLEAN"
        const val ACTION_FORCE_KILL_SERVER = "com.abbyssarion.bedrockrootmanager.FORCE_KILL_SERVER"
        const val ACTION_RESTART_SERVER = "com.abbyssarion.bedrockrootmanager.RESTART_SERVER"
        const val ACTION_START_PLAYIT = "com.abbyssarion.bedrockrootmanager.START_PLAYIT"
        const val ACTION_STOP_PLAYIT = "com.abbyssarion.bedrockrootmanager.STOP_PLAYIT"
        const val ACTION_START_ZEROTIER = "com.abbyssarion.bedrockrootmanager.START_ZEROTIER"
        const val ACTION_STOP_ZEROTIER = "com.abbyssarion.bedrockrootmanager.STOP_ZEROTIER"
        const val ACTION_AUTO_START_ON_BOOT = "com.abbyssarion.bedrockrootmanager.AUTO_START_ON_BOOT"
        const val ACTION_SYNC_STATE = "com.abbyssarion.bedrockrootmanager.SYNC_STATE"

        fun sendAction(context: Context, action: String) {
            val intent = Intent(context.applicationContext, BedrockForegroundService::class.java).apply {
                this.action = action
            }
            ContextCompat.startForegroundService(context.applicationContext, intent)
        }
    }
}
