package com.palixander.pillemall

import android.app.NotificationManager
import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.time.*

abstract class ReminderContract {
    abstract fun grant(context: Context)
    private lateinit var context: Context
    private lateinit var db: PillsDatabase
    private lateinit var repo: Repository
    private lateinit var reminders: Reminders
    private lateinit var manager: NotificationManager
    @Before fun setup() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        context = instrumentation.targetContext
        grant(context)
        db = androidx.room.Room.inMemoryDatabaseBuilder(context, PillsDatabase::class.java).build()
        repo = Repository(db); reminders = Reminders(context, repo)
        manager = context.getSystemService(NotificationManager::class.java)
        manager.cancelAll()
        repo.dao.saveProfile(Profile("notification-test", "Секретное имя"))
        repo.dao.savePrescription(Prescription("rx", "notification-test", "Секретное лекарство", "Секретная доза", "09:00", "2026-01-01", null, "UTC", generatedUntil = System.currentTimeMillis()))
    }
    @After fun close() { manager.cancelAll(); db.close() }
    private suspend fun seed(): List<Intake> {
        val due = System.currentTimeMillis() - 60_000
        val rows = listOf("a", "b").map { Intake(it, "rx", "notification-test", "Секретное лекарство", "1 таблетка", "UTC", due) }
        repo.dao.insertIntakes(rows); return rows
    }
    private suspend fun seedAt(vararg times: Long): List<Intake> {
        val rows = times.mapIndexed { index, time ->
            Intake("m$index", "rx", "notification-test", "Секретное лекарство", "1 таблетка", "UTC", time)
        }
        repo.dao.insertIntakes(rows); return rows
    }
    private fun active() = manager.activeNotifications
    @Test fun groupPrivacyPartialConfirmationAndNoRepeat() = runBlocking {
        val rows = seed(); reminders.reconcile(true, false)
        assertEquals(1, active().size)
        assertEquals(context.getString(R.string.reminder_title), active().first().notification.extras.getString("android.title"))
        assertNull(active().first().notification.extras.getString("android.text"))
        assertEquals(context.getString(R.string.snooze_ten_minutes), active().first().notification.actions.single().title)
        assertTrue(repo.dao.allIntakes().all { it.notified })
        repo.mark(setOf(rows.first().id), "TAKEN")
        reminders.reconcile(false, false); assertEquals(1, active().size)
        manager.cancelAll(); reminders.reconcile(true, false); assertEquals(0, active().size)
        repo.mark(setOf(rows.last().id), "MISSED")
        reminders.reconcile(true, false); assertEquals(0, active().size)
    }
    @Test fun rebootSummaryAndDeletionClearNotifications() = runBlocking {
        seed(); reminders.reconcile(true, true)
        assertEquals(Reminders.SUMMARY, active().single().tag)
        repo.dao.deleteProfile("notification-test")
        reminders.reconcile(false, false)
        assertTrue(active().isEmpty())
    }
    @Test fun coincidentProfilesShareOneNotification() = runBlocking {
        val due = System.currentTimeMillis() - 60_000
        repo.dao.saveProfile(Profile("other-profile", "Другой профиль"))
        repo.dao.savePrescription(Prescription("other-rx", "other-profile", "Другое лекарство", "1 таблетка", "09:00", "2026-01-01", null, "UTC", generatedUntil = System.currentTimeMillis()))
        repo.dao.insertIntakes(listOf(
            Intake("first-profile", "rx", "notification-test", "Первое", "1 таблетка", "UTC", due),
            Intake("second-profile", "other-rx", "other-profile", "Второе", "1 таблетка", "UTC", due)
        ))

        reminders.reconcile(true, false)

        assertEquals(1, active().size)
        assertEquals("intake/$due", active().single().tag)
    }
    @Test fun restoredWaitingIntakesNotifyEvenIfDeliveredInSourceApp() = runBlocking {
        val rows = seed()
        repo.dao.updateIntakes(rows.map { it.copy(notified = true) })
        reminders.afterRestore()
        assertEquals(Reminders.SUMMARY, active().single().tag)
        assertTrue(repo.dao.allIntakes().all { it.notified })
        manager.cancelAll()
        reminders.reconcile(true, false)
        assertTrue(active().isEmpty())
    }
    @Test fun groupedMomentsGetSummaryThatOpensIntakeScreen() = runBlocking {
        val now = System.currentTimeMillis()
        val rows = seedAt(now - 120_000, now - 60_000)
        reminders.reconcile(true, false)

        val active = active()
        val tags = active.map { it.tag }.toSet()
        assertEquals(setOf(Reminders.intakeTag(rows[0].scheduled), Reminders.intakeTag(rows[1].scheduled), Reminders.SUMMARY), tags)
        val summary = active.single { it.tag == Reminders.SUMMARY }
        assertTrue(summary.notification.flags and android.app.Notification.FLAG_GROUP_SUMMARY != 0)
        assertTrue(active.filter { it.tag != Reminders.SUMMARY }.all { it.notification.group == Reminders.GROUP })
    }
    @Test fun summaryDisappearsWhenOneMomentRemains() = runBlocking {
        val now = System.currentTimeMillis()
        val rows = seedAt(now - 120_000, now - 60_000)
        reminders.reconcile(true, false)
        assertEquals(Reminders.SUMMARY, active().single { it.tag == Reminders.SUMMARY }.tag)

        repo.mark(setOf(rows.first().id), "TAKEN")
        reminders.reconcile(false, false)

        assertNull(active().singleOrNull { it.tag == Reminders.SUMMARY })
        assertEquals(Reminders.intakeTag(rows.last().scheduled), active().single().tag)
    }
    @Test fun singleMomentHasNoSummary() = runBlocking {
        seedAt(System.currentTimeMillis() - 60_000)
        reminders.reconcile(true, false)

        assertEquals(1, active().size)
        assertNotEquals(Reminders.SUMMARY, active().single().tag)
        assertEquals(Reminders.GROUP, active().single().notification.group)
    }
    @Test fun expiredNeverNotifies() = runBlocking {
        repo.dao.insertIntakes(listOf(Intake("old", "rx", "notification-test", "Имя", "Доза", "UTC", System.currentTimeMillis() - Schedule.DAY)))
        reminders.reconcile(true, true)
        assertTrue(active().isEmpty())
    }
    @Test fun strongestCoincidentReminderLevelWins() = runBlocking {
        val due = System.currentTimeMillis() - 60_000
        repo.dao.savePrescription(Prescription("quiet", "notification-test", "Тихий", "1", "09:00", "2026-01-01", null, "UTC", generatedUntil = due, reminderLevel = Reminders.Level.QUIET.name))
        repo.dao.savePrescription(Prescription("alarm", "notification-test", "Будильник", "1", "09:00", "2026-01-01", null, "UTC", generatedUntil = due, reminderLevel = Reminders.Level.ALARM.name))
        repo.dao.insertIntakes(listOf(
            Intake("quiet:$due", "quiet", "notification-test", "Тихий", "1", "UTC", due),
            Intake("alarm:$due", "alarm", "notification-test", "Будильник", "1", "UTC", due)
        ))

        reminders.reconcile(true, false)

        assertEquals(Reminders.ALARM_CHANNEL, active().single().notification.channelId)
        assertTrue(active().single().notification.flags and android.app.Notification.FLAG_INSISTENT != 0)
    }
}
