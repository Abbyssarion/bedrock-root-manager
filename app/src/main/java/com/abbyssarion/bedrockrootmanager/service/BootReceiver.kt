package com.abbyssarion.bedrockrootmanager.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.abbyssarion.bedrockrootmanager.data.PreferencesManager

/**
 * Arranca automáticamente el servicio 24/7 y el servidor Bedrock al encender el teléfono
 * cuando el usuario tiene activado el interruptor de arranque automático.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == "android.intent.action.QUICKBOOT_POWERON" ||
            action == "com.htc.intent.action.QUICKBOOT_POWERON"
        ) {
            val prefs = PreferencesManager(context)
            if (prefs.autoStartOnBoot && prefs.isSetupCompleted) {
                BedrockForegroundService.sendAction(
                    context,
                    BedrockForegroundService.ACTION_AUTO_START_ON_BOOT
                )
            }
        }
    }
}
