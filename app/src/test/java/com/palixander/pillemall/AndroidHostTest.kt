package com.palixander.pillemall

import android.Manifest
import android.app.Application
import android.content.Context
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class ReminderHostTest : ReminderContract() {
    override fun grant(context: Context) { shadowOf(context.applicationContext as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS) }
}
@RunWith(RobolectricTestRunner::class)
class ActivityHostTest {
    @Test fun mainScreenLaunches() {
        Robolectric.buildActivity(MainActivity::class.java).use { controller ->
            val activity = controller.setup().visible().get()
            shadowOf(android.os.Looper.getMainLooper()).idle()
            assertFalse(activity.isFinishing)
            assertTrue(activity.findViewById<android.view.ViewGroup>(android.R.id.content).childCount > 0)
        }
    }
}

@RunWith(RobolectricTestRunner::class)
class RestoredNotificationHostTest {    @Test fun permissionGrantedAfterImportStillDeliversWaitingIntake() = kotlinx.coroutines.runBlocking {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val application = context.applicationContext as Application
        val db = androidx.room.Room.inMemoryDatabaseBuilder(context, PillsDatabase::class.java).build()
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        try {
            val repo = Repository(db)
            val now = System.currentTimeMillis()
            val time = now - 60_000
            repo.dao.saveProfile(Profile("p", "Профиль"))
            repo.dao.savePrescription(Prescription("r", "p", "Препарат", "1", "09:00", "2026-01-01", null, "UTC", generatedUntil = now))
            repo.dao.insertIntakes(listOf(Intake("r:$time", "r", "p", "Препарат", "1", "UTC", time, notified = true)))
            shadowOf(application).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
            val reminders = Reminders(context, repo)
            reminders.afterRestore()
            assertTrue(manager.activeNotifications.isEmpty())
            assertFalse(repo.dao.allIntakes().single().notified)
            shadowOf(application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
            reminders.reconcile(true, false)
            assertEquals(1, manager.activeNotifications.size)
        } finally {
            manager.cancelAll()
            shadowOf(application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
            db.close()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
class NotificationDeepLinkHostTest {
    private class Host private constructor(
        val manager: android.app.NotificationManager,
        val db: PillsDatabase,
        val reminders: Reminders,
    ) : AutoCloseable {
        override fun close() { manager.cancelAll(); db.close() }
        companion object {
            fun open(time: Long): Host {
                val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
                shadowOf(context.applicationContext as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
                val db = androidx.room.Room.inMemoryDatabaseBuilder(context, PillsDatabase::class.java).build()
                val repo = Repository(db)
                kotlinx.coroutines.runBlocking {
                    repo.dao.saveProfile(Profile("p", "Профиль"))
                    repo.dao.savePrescription(Prescription("r", "p", "Препарат", "1", "09:00", "2026-01-01", null, "UTC", generatedUntil = time))
                    repo.dao.insertIntakes(listOf(
                        Intake("a", "r", "p", "Препарат", "1", "UTC", time - 120_000),
                        Intake("b", "r", "p", "Препарат", "1", "UTC", time - 60_000)
                    ))
                }
                return Host(context.getSystemService(android.app.NotificationManager::class.java), db, Reminders(context, repo))
            }
        }
    }

    @Test fun summaryOpensIntakeScreen() = kotlinx.coroutines.runBlocking {
        Host.open(System.currentTimeMillis()).use { host ->
            host.reminders.reconcile(true, false)
            val summary = host.manager.activeNotifications.single { it.tag == Reminders.SUMMARY }
            val intent = shadowOf(summary.notification.contentIntent).savedIntent
            assertEquals("pills://intake/all", intent.data.toString())
            assertEquals(MainActivity::class.java.name, intent.component?.className)
        }
    }

    @Test fun childOpensItsMoment() = kotlinx.coroutines.runBlocking {
        Host.open(System.currentTimeMillis()).use { host ->
            host.reminders.reconcile(true, false)
            val child = host.manager.activeNotifications.first { it.tag?.startsWith("intake/") == true }
            val intent = shadowOf(child.notification.contentIntent).savedIntent
            assertEquals("pills://intake/${child.tag}", intent.data.toString())
            assertEquals(MainActivity::class.java.name, intent.component?.className)
        }
    }
}
