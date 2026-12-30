package com.abbyssarion.bedrockrootmanager

import android.app.Application
import com.abbyssarion.bedrockrootmanager.backup.DailyBackupScheduler
import com.abbyssarion.bedrockrootmanager.data.PreferencesManager

class BedrockManagerApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val prefs = PreferencesManager(this)
        DailyBackupScheduler.syncSchedule(this, prefs.dailyBackupEnabled)
    }
}
