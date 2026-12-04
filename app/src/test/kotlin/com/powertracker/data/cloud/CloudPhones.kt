package com.powertracker.data.cloud

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import com.powertracker.data.BackupService
import com.powertracker.data.SettingsRepository
import com.powertracker.data.db.AppDatabase
import com.powertracker.data.db.SessionEntity
import com.powertracker.data.isNewUser
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.datetime.LocalDate
import org.junit.rules.ExternalResource

/**
 * Phones for the cloud tests, all on one [server]: each its own in-memory log and its own cloud state (a DataStore on a
 * file of its own; the app's settings store is one per process). They share the settings, which the backup carries.
 */
class CloudPhones : ExternalResource() {
    lateinit var server: FakeBackupServer
        private set

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val opened = mutableListOf<Phone>()
    private lateinit var dir: File
    private var made = 0

    inner class Phone(val enabled: Boolean = true) {
        val db: AppDatabase = AppDatabase.inMemory(context)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val file = File(dir, "cloud-${++made}.preferences_pb")
        /** This phone's own store, which in the app is the settings store. */
        val prefs = PreferenceDataStoreFactory.create(scope = scope) { file }
        val store = CloudStore(prefs)
        val backup = BackupService(db, SettingsRepository(context))
        val cloud = CloudBackupService(backup, store, server.api(), isNewUser = { isNewUser(db.sessions(), db.plan()) }, enabled = enabled, scope = scope)

        suspend fun addSession(date: String) {
            db.sessions().insert(SessionEntity(date = LocalDate.parse(date), bodyweightKg = null, readiness = null))
        }

        suspend fun state(): CloudState = store.current()

        /** The content hash the uploader keeps for this log. */
        suspend fun hash(nowMs: Long): String = CloudCrypto.contentHash(com.powertracker.data.Backup.encode(backup.export(nowMs).copy(exportedAt = 0)))
    }

    fun phone(enabled: Boolean = true): Phone = Phone(enabled).also { opened += it }

    override fun before() {
        dir = Files.createTempDirectory("cloud-phones").toFile()
        server = FakeBackupServer().also { it.now = T0 }
    }

    override fun after() {
        server.hold?.countDown()
        for (p in opened) {
            kotlinx.coroutines.runBlocking { while (true) (p.cloud.uploadInFlight() ?: break).join() }
            p.scope.cancel()
            p.db.close()
        }
        server.close()
        dir.deleteRecursively()
    }

    companion object {
        const val T0 = 1_793_000_000_000L
        const val MINUTE = 60_000L
        const val DAY = 86_400_000L
    }
}
