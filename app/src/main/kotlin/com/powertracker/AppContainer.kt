package com.powertracker

import android.content.Context
import com.powertracker.data.AdviceRepository
import com.powertracker.data.BackupService
import com.powertracker.data.SettingsRepository
import com.powertracker.data.TrainingRepository
import com.powertracker.data.cloud.CloudApi
import com.powertracker.data.cloud.CloudBackupService
import com.powertracker.data.cloud.CloudStore
import com.powertracker.ui.cloud.CloudControls
import com.powertracker.data.db.AppDatabase

/** Hand-wired dependencies, created once by [PowertrackerApp]. */
class AppContainer(context: Context) {
    val db: AppDatabase = AppDatabase.build(context)
    val training = TrainingRepository(db)
    val advice = AdviceRepository(db)
    val settings = SettingsRepository(context)
    val backup = BackupService(db, settings)
    /** The app's one client of the backup server: the uploads' and Settings' "Delete them". */
    val cloudApi = CloudApi()
    val cloud = CloudBackupService(backup, CloudStore(settings.store), cloudApi, isNewUser = training::isNewUser, enabled = true)
    /** The screens' hold on the cloud backup: one per process, so a switch-off or a restore outlives the screen that began it. */
    val cloudControls = CloudControls(cloud, cloudApi)
}
