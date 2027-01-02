package com.abbyssarion.bedrockrootmanager.data

import android.content.Context
import android.content.SharedPreferences

/**
 * Almacenamiento persistente ligero para estado del asistente, preferencias 24/7,
 * retención de respaldos y botones rápidos personalizables de consola.
 */
class PreferencesManager(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var isSetupCompleted: Boolean
        get() = prefs.getBoolean(KEY_SETUP_COMPLETED, false)
        set(value) = prefs.edit().putBoolean(KEY_SETUP_COMPLETED, value).apply()

    var autoStartOnBoot: Boolean
        get() = prefs.getBoolean(KEY_AUTO_START_BOOT, false)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_START_BOOT, value).apply()

    var autoStartPlayit: Boolean
        get() = prefs.getBoolean(KEY_AUTO_START_PLAYIT, false)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_START_PLAYIT, value).apply()

    var autoStartZeroTier: Boolean
        get() = prefs.getBoolean(KEY_AUTO_START_ZEROTIER, false)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_START_ZEROTIER, value).apply()

    var zeroTierNetworkId: String
        get() = prefs.getString(KEY_ZEROTIER_NETWORK_ID, "") ?: ""
        set(value) = prefs.edit().putString(KEY_ZEROTIER_NETWORK_ID, value.trim().lowercase()).apply()

    var dailyBackupEnabled: Boolean
        get() = prefs.getBoolean(KEY_DAILY_BACKUP, false)
        set(value) = prefs.edit().putBoolean(KEY_DAILY_BACKUP, value).apply()

    var backupRetentionCount: Int
        get() = prefs.getInt(KEY_BACKUP_RETENTION, DEFAULT_BACKUP_RETENTION).coerceIn(1, 30)
        set(value) = prefs.edit().putInt(KEY_BACKUP_RETENTION, value.coerceIn(1, 30)).apply()

    var manualBedrockUrl: String
        get() = prefs.getString(KEY_MANUAL_BEDROCK_URL, "") ?: ""
        set(value) = prefs.edit().putString(KEY_MANUAL_BEDROCK_URL, value.trim()).apply()

    /**
     * Marca si el usuario detuvo el servidor intencionalmente para que el Watchdog NO lo reinicie.
     */
    var intentionalStop: Boolean
        get() = prefs.getBoolean(KEY_INTENTIONAL_STOP, true)
        set(value) = prefs.edit().putBoolean(KEY_INTENTIONAL_STOP, value).apply()

    /**
     * Marca si el servidor debería estar corriendo actualmente (para Watchdog).
     */
    var serverDesiredRunning: Boolean
        get() = prefs.getBoolean(KEY_SERVER_DESIRED_RUNNING, false)
        set(value) = prefs.edit().putBoolean(KEY_SERVER_DESIRED_RUNNING, value).apply()

    fun isStepCompleted(stepIndex: Int): Boolean {
        return prefs.getBoolean("wizard_step_$stepIndex", false)
    }

    fun setStepCompleted(stepIndex: Int, completed: Boolean) {
        prefs.edit().putBoolean("wizard_step_$stepIndex", completed).apply()
    }

    fun resetWizardSteps() {
        val editor = prefs.edit()
        for (i in 1..5) {
            editor.putBoolean("wizard_step_$i", false)
        }
        editor.putBoolean(KEY_SETUP_COMPLETED, false)
        editor.apply()
    }

    fun getQuickCommands(): List<String> {
        val raw = prefs.getString(KEY_QUICK_COMMANDS, null)
        if (raw.isNullOrBlank()) return DEFAULT_QUICK_COMMANDS
        return raw.split(CMD_SEPARATOR).map { it.trim() }.filter { it.isNotEmpty() }
            .ifEmpty { DEFAULT_QUICK_COMMANDS }
    }

    fun saveQuickCommands(commands: List<String>) {
        val cleaned = commands.map { it.trim().removePrefix("/") }.filter { it.isNotEmpty() }
        prefs.edit().putString(KEY_QUICK_COMMANDS, cleaned.joinToString(CMD_SEPARATOR)).apply()
    }

    companion object {
        private const val PREFS_NAME = "bedrock_root_manager_prefs"
        private const val KEY_SETUP_COMPLETED = "setup_completed"
        private const val KEY_AUTO_START_BOOT = "auto_start_boot"
        private const val KEY_AUTO_START_PLAYIT = "auto_start_playit"
        private const val KEY_AUTO_START_ZEROTIER = "auto_start_zerotier"
        private const val KEY_ZEROTIER_NETWORK_ID = "zerotier_network_id"
        private const val KEY_DAILY_BACKUP = "daily_backup"
        private const val KEY_BACKUP_RETENTION = "backup_retention"
        private const val KEY_MANUAL_BEDROCK_URL = "manual_bedrock_url"
        private const val KEY_INTENTIONAL_STOP = "intentional_stop"
        private const val KEY_SERVER_DESIRED_RUNNING = "server_desired_running"
        private const val KEY_QUICK_COMMANDS = "quick_commands"
        private const val CMD_SEPARATOR = "\u001F"

        const val DEFAULT_BACKUP_RETENTION = 5

        val DEFAULT_QUICK_COMMANDS = listOf(
            "list",
            "say Reinicio pronto",
            "save hold",
            "save resume",
            "stop"
        )
    }
}
