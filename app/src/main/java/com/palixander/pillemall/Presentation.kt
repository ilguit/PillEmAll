package com.palixander.pillemall

import java.time.LocalTime
import java.util.Locale

/** A daily row can refer to the same course as another time in the list. */
data class PrescriptionTime(val prescription: Prescription, val time: LocalTime)
data class TimelineGroup(val profileId: String, val scheduled: Long, val rows: List<Intake>)

object Presentation {
    fun prescriptionTimes(items: List<Prescription>): List<PrescriptionTime> = items
        .flatMap { p -> p.times.split(",").map(LocalTime::parse).distinct().map { PrescriptionTime(p, it) } }
        .sortedWith(compareBy<PrescriptionTime> { it.time }
            .thenBy { it.prescription.name.lowercase(Locale.ROOT) }.thenBy { it.prescription.id })

    /** Checked notification rows are derived: everything shown minus what the user explicitly unchecked. */
    fun checkedIds(rows: List<Intake>, unchecked: Set<String>): Set<String> = rows.map { it.id }.toSet() - unchecked

    /**
     * Zombie popup: an old notification screen is still active, no action was taken and data is
     * loaded, but its rows have all expired (no matching intake left in WAITING or PLANNED) — the
     * popup would sit on an empty [EmptyState]. Returns true to reset it back to the main screen.
     *
     * Only `targetScheduled` matters (a target's `alarm` flag is irrelevant to this decision).
     *
     * A null target (summary notification) has no specific slot and therefore no `now < scheduled`
     * race: an empty, fully loaded screen with no action taken is a zombie, so it always resets. A
     * non-null target is never reset while a matching PLANNED or WAITING intake exists: those rows
     * appear later, once `now` catches up, and are checked by default — resetting would kill a
     * legitimate popup.
     */
    fun shouldResetNotification(targetScheduled: Long?, intakes: List<Intake>, now: Long, rowsEmpty: Boolean, loaded: Boolean, actionPerformed: Boolean): Boolean {
        if (!loaded || actionPerformed) return false
        if (!rowsEmpty) return false
        if (targetScheduled == null) return true
        return intakes.none { i ->
            i.scheduled == targetScheduled &&
                Schedule.status(i, now) in listOf(Status.WAITING, Status.PLANNED)
        }
    }

    fun timeline(items: List<Intake>, profiles: List<Profile>, now: Long): List<TimelineGroup> {
        val selected = items.groupBy { it.profileId }.values.flatMap { own ->
            val last = own.filter { Schedule.status(it, now) == Status.TAKEN }.maxByOrNull { it.takenAt ?: Long.MIN_VALUE }
            val next = own.filter { Schedule.status(it, now) == Status.PLANNED }.minOfOrNull { it.scheduled }
            own.filter {
                Schedule.status(it, now) == Status.WAITING ||
                    (Schedule.status(it, now) == Status.TAKEN && it.scheduled == last?.scheduled) ||
                    (Schedule.status(it, now) == Status.PLANNED && it.scheduled == next)
            }
        }
        val names = profiles.associate { it.id to it.name.lowercase(Locale.ROOT) }
        return selected.groupBy { it.profileId to it.scheduled }.map { (key, rows) ->
            TimelineGroup(key.first, key.second, rows.sortedWith(compareBy<Intake> { it.name.lowercase(Locale.ROOT) }.thenBy { it.id }))
        }.sortedWith(compareBy<TimelineGroup> { it.scheduled }.thenBy { names[it.profileId] ?: "" }.thenBy { it.profileId })
    }
}

const val LONG_WAITING = 3 * 60 * 60_000L

fun isLongWaiting(i: Intake, now: Long): Boolean =
    Schedule.status(i, now) == Status.WAITING && now - i.scheduled > LONG_WAITING

/** Rows the user should tick themselves: long-waiting and snoozed ones. */
fun defaultUnchecked(rows: List<Intake>, now: Long, snoozedUntil: (Long) -> Long): Set<String> =
    rows.filter { isLongWaiting(it, now) || snoozedUntil(it.scheduled) > now }.map { it.id }.toSet()
