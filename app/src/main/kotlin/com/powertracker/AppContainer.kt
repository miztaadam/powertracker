package com.powertracker

import android.content.Context
import com.powertracker.data.AdviceRepository
import com.powertracker.data.BackupService
import com.powertracker.data.SettingsRepository
import com.powertracker.data.TrainingRepository
import com.powertracker.data.cloud.CloudApi
import com.powertracker.data.cloud.CloudBackupService
import com.powertracker.data.cloud.CloudStore
import com.powertracker.data.db.AppDatabase

/** Hand-wired dependencies, created once by [PowertrackerApp]. */
class AppContainer(context: Context) {
    val db: AppDatabase = AppDatabase.build(context)
    val training = TrainingRepository(db)
    val advice = AdviceRepository(db)
    val settings = SettingsRepository(context)
    val backup = BackupService(db, settings)
    val cloud = CloudBackupService(backup, CloudStore(settings.store), CloudApi(), isNewUser = training::isNewUser, enabled = true)
}
