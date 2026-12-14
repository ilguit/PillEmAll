package com.palixander.pillemall

import org.junit.Assert.*
import org.junit.Test

class PresentationTest {
    private val now = 1_000_000_000L
    private fun rx(id: String, name: String, times: String) = Prescription(id, "p", name, "1", times, "2026-09-13", null, "UTC", generatedUntil = 0)
    private fun intake(id: String, profile: String, time: Long, name: String = id, decision: String? = null, takenAt: Long? = null) = Intake(id, "rx", profile, name, "1", "UTC", time, decision, takenAt)
    @Test fun profileRowsSortEveryTimeBeforeName() {
        val rows = Presentation.prescriptionTimes(listOf(rx("b", "Б", "18:00,09:00"), rx("a", "А", "09:00,12:00")))
        assertEquals(listOf("09:00/А", "09:00/Б", "12:00/А", "18:00/Б"), rows.map { "${it.time}/${it.prescription.name}" })
    }
    @Test fun timelineOrdersAcrossProfilesAndKeepsCoincidentProfilesSeparate() {
        val profiles = listOf(Profile("a", "А"), Profile("b", "Б"))
        val rows = listOf(intake("a-late", "a", now + 100), intake("b-early", "b", now - 100), intake("a-early", "a", now - 100))
        val groups = Presentation.timeline(rows, profiles, now)
        assertEquals(listOf(now - 100, now - 100, now + 100), groups.map { it.scheduled })
        assertEquals(listOf("a", "b", "a"), groups.map { it.profileId })
    }
    @Test fun mixedStatusesShareOneGroupAndNamesAreSorted() {
        val rows = listOf(intake("b", "p", now - 100, "Б"), intake("a", "p", now - 100, "А", "TAKEN", now - 50))
        val groups = Presentation.timeline(rows, listOf(Profile("p", "Профиль")), now)
        assertEquals(1, groups.size)
        assertEquals(listOf("А", "Б"), groups.single().rows.map { it.name })
        assertEquals(listOf(Status.TAKEN, Status.WAITING), groups.single().rows.map { Schedule.status(it, now) })
    }
    @Test fun keepsLastAndNextWithoutExpandingIntoEntireHistory() {
        val rows = listOf(intake("old", "p", now - 1000, decision = "TAKEN", takenAt = now - 1000), intake("last", "p", now - 500, decision = "TAKEN", takenAt = now - 500), intake("next", "p", now + 100), intake("later", "p", now + 200))
        assertEquals(listOf("last", "next"), Presentation.timeline(rows, listOf(Profile("p", "П")), now).flatMap { it.rows }.map { it.id })
    }
    @Test fun emptyUncheckedMarksAllRowsChecked() {
        val rows = listOf(intake("a", "p", now), intake("b", "p", now))
        assertEquals(setOf("a", "b"), Presentation.checkedIds(rows, emptySet()))
    }
    @Test fun uncheckingIdRemovesItFromChecked() {
        val rows = listOf(intake("a", "p", now), intake("b", "p", now))
        assertEquals(setOf("a"), Presentation.checkedIds(rows, setOf("b")))
    }
    @Test fun recheckingIdRestoresIt() {
        val rows = listOf(intake("a", "p", now), intake("b", "p", now))
        val unchecked = setOf("b")
        assertEquals(setOf("a"), Presentation.checkedIds(rows, unchecked))
        assertEquals(setOf("a", "b"), Presentation.checkedIds(rows, unchecked - "b"))
    }
    @Test fun lateAppearingRowsAreCheckedByDefault() {
        // Race: link is processed while intakes are still PLANNED → no rows yet, checked = ∅.
        val unchecked = emptySet<String>()
        assertEquals(emptySet<String>(), Presentation.checkedIds(emptyList<Intake>(), unchecked))
        // now catches up and the same rows appear with the unchanged unchecked set:
        val lateRows = listOf(intake("A2", "p", now), intake("B2", "p", now))
        assertEquals(setOf("A2", "B2"), Presentation.checkedIds(lateRows, unchecked))
    }
    @Test fun uncheckedIdStaysUncheckedWhenNewRowsAppear() {
        val unchecked = setOf("A2")
        val lateRows = listOf(intake("A2", "p", now), intake("B2", "p", now))
        assertEquals(setOf("B2"), Presentation.checkedIds(lateRows, unchecked))
    }
    @Test fun removingRowDoesNotAffectOtherMarks() {
        val rows = listOf(intake("a", "p", now), intake("b", "p", now), intake("c", "p", now))
        val unchecked = setOf("b")
        assertEquals(setOf("a", "c"), Presentation.checkedIds(rows, unchecked))
        // Row disappears upstream — the remaining rows keep their marks (no pruning needed):
        assertEquals(setOf("c"), Presentation.checkedIds(rows.filterNot { it.id == "a" }, unchecked))
    }
    @Test fun zombieWithNoUpcomingMatchesResets() {
        // Matching intake has expired (>24h / MISSED) — nothing left in WAITING or PLANNED.
        val expired = listOf(intake("x", "p", now - 10_000, decision = "MISSED"))
        assertTrue(Presentation.shouldResetNotification(now - 10_000, expired, now, rowsEmpty = true, loaded = true, actionPerformed = false))
    }
    @Test fun latePlannedMatchDoesNotReset() {
        // Race: the matching intake is still PLANNED (now < scheduled). Rows are empty right now,
        // but they will appear checked by default once `now` catches up — must NOT reset.
        val planned = listOf(intake("x", "p", now + 10_000))
        assertEquals(Status.PLANNED, Schedule.status(planned.single(), now))
        assertFalse(Presentation.shouldResetNotification(now + 10_000, planned, now, rowsEmpty = true, loaded = true, actionPerformed = false))
    }
    @Test fun waitingMatchDoesNotReset() {
        // A matching intake is already WAITING — its row is shown, so rowsEmpty is false anyway.
        val waiting = listOf(intake("x", "p", now - 10_000))
        assertEquals(Status.WAITING, Schedule.status(waiting.single(), now))
        assertFalse(Presentation.shouldResetNotification(now - 10_000, waiting, now, rowsEmpty = false, loaded = true, actionPerformed = false))
    }
    @Test fun actionAlreadyPerformedDoesNotReset() {
        val expired = listOf(intake("x", "p", now - 10_000, decision = "MISSED"))
        assertFalse(Presentation.shouldResetNotification(now - 10_000, expired, now, rowsEmpty = true, loaded = true, actionPerformed = true))
    }
    @Test fun notLoadedDoesNotReset() {
        val expired = listOf(intake("x", "p", now - 10_000, decision = "MISSED"))
        assertFalse(Presentation.shouldResetNotification(now - 10_000, expired, now, rowsEmpty = true, loaded = false, actionPerformed = false))
    }
    @Test fun nonNullTargetIgnoresOtherUpcomingSlots() {
        // The target slot expired, but a different slot is still PLANNED — the slot filter keeps that
        // unrelated intake from blocking the reset.
        val rows = listOf(intake("x", "p", now - 10_000, decision = "MISSED"), intake("y", "p", now + 10_000))
        assertTrue(Presentation.shouldResetNotification(now - 10_000, rows, now, rowsEmpty = true, loaded = true, actionPerformed = false))
    }
    @Test fun zombieOlderThanADayWithoutDecisionResets() {
        // Rows expired silently (>24h, still no decision) — nothing is WAITING or PLANNED for the slot.
        val old = now - Schedule.DAY - 1
        val rows = listOf(intake("x", "p", old))
        assertEquals(Status.MISSED, Schedule.status(rows.single(), now))
        assertTrue(Presentation.shouldResetNotification(old, rows, now, rowsEmpty = true, loaded = true, actionPerformed = false))
    }
    @Test fun nullTargetResetsEvenWithUpcomingIntakes() {
        // A summary notification (null target) has no slot and no `now < scheduled` race, so an
        // unrelated upcoming intake must not keep it alive.
        val otherPlanned = listOf(intake("y", "p", now + 10_000))
        assertTrue(Presentation.shouldResetNotification(null, otherPlanned, now, rowsEmpty = true, loaded = true, actionPerformed = false))
        assertTrue(Presentation.shouldResetNotification(null, emptyList(), now, rowsEmpty = true, loaded = true, actionPerformed = false))
    }
    @Test fun longWaitingBoundaryIsStrict() {
        assertEquals(10_800_000L, LONG_WAITING)
        // Exactly 3 hours old is not long-waiting; one millisecond more is.
        assertFalse(isLongWaiting(intake("edge", "p", now - LONG_WAITING), now))
        assertTrue(isLongWaiting(intake("over", "p", now - LONG_WAITING - 1), now))
    }
    @Test fun nonWaitingStatusesAreNeverLongWaiting() {
        assertFalse(isLongWaiting(intake("future", "p", now + 1000), now))
        assertFalse(isLongWaiting(intake("taken", "p", now - LONG_WAITING * 2, decision = "TAKEN", takenAt = now - 1000), now))
        assertFalse(isLongWaiting(intake("missed", "p", now - LONG_WAITING * 2, decision = "MISSED"), now))
    }
    @Test fun defaultUncheckedOnlyLongWaitingAndSnoozedRows() {
        val rows = listOf(
            intake("normal", "p", now - 100),
            intake("long", "p", now - LONG_WAITING - 1),
            intake("snoozed", "p", now - 200),
        )
        val snoozedUntil = { scheduled: Long -> if (scheduled == now - 200) now + 10_000 else 0L }
        assertEquals(setOf("long", "snoozed"), defaultUnchecked(rows, now, snoozedUntil))
    }
    @Test fun expiredSnoozeLeavesRowChecked() {
        val rows = listOf(intake("normal", "p", now - 100))
        val expired = { _: Long -> now }
        assertEquals(emptySet<String>(), defaultUnchecked(rows, now, expired))
    }
}
