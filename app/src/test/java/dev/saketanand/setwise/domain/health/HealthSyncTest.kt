package dev.saketanand.setwise.domain.health

import dev.saketanand.setwise.domain.model.Exercise
import dev.saketanand.setwise.domain.model.ExerciseType
import dev.saketanand.setwise.domain.model.FinishedWorkoutStamp
import dev.saketanand.setwise.domain.model.SessionExercise
import dev.saketanand.setwise.domain.model.WorkoutSession
import dev.saketanand.setwise.domain.model.WorkoutSet
import dev.saketanand.setwise.testing.FakeHealthPreferences
import dev.saketanand.setwise.testing.FakeHealthStore
import dev.saketanand.setwise.testing.StubWorkoutRepository
import dev.saketanand.setwise.util.DateProvider
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HealthSyncTest {

    private val today = Instant.parse("2026-10-03T00:00:00Z")
    private val noon = Instant.parse("2026-10-03T12:00:00Z")
    private val clock = Clock(Instant.parse("2026-10-03T18:00:00Z"))
    private val store = FakeHealthStore()
    private val preferences = FakeHealthPreferences(HealthSettings(on = HealthFeature.entries.toSet(), savingSince = today))
    private val workouts = Workouts()
    private val sync = HealthSync(store, preferences, workouts, clock)

    private fun TestScope.start() = backgroundScope.launch { sync.run() }
    private fun test(block: suspend TestScope.() -> Unit) = runTest(UnconfinedTestDispatcher(), testBody = block)
    private val savedNames get() = store.workouts.values.map { it.session.name }

    @Test
    fun `a finished workout is saved, and once`() = test {
        start()
        workouts.put(session(1, "Push"))
        sync.refresh()
        sync.refresh()

        assertEquals(listOf("Push"), savedNames)
        assertEquals(1, store.saves)
    }

    @Test
    fun `workouts from before the switch was turned on are left out`() = test {
        workouts.put(session(1, "Yesterday", startedAt = today.minusSeconds(60)), session(2, "Today", startedAt = today))
        start()

        assertEquals(listOf("Today"), savedNames)
    }

    @Test
    fun `each change replaces the same record, with a higher version`() = test {
        workouts.put(session(1, "Push"))
        start()
        val first = store.workouts.values.single()

        workouts.put(session(1, "Push, renamed", startedAt = noon.minusSeconds(600)).copy(calories = 300, caloriesSource = "formula"))

        val second = store.workouts.values.single()
        assertEquals("Push, renamed", second.session.name)
        assertEquals(first.recordId, second.recordId) // though its start moved
        assertTrue(second.version > first.version)
    }

    @Test
    fun `a change still counts after the phone's clock is set back`() = test {
        workouts.put(session(1, "Push"))
        start()

        clock.now = clock.now.minusSeconds(86_400)
        workouts.put(session(1, "Renamed"))

        assertEquals(listOf("Renamed"), savedNames)
    }

    @Test
    fun `a start moved to before the switch was turned on keeps the workout there`() = test {
        workouts.put(session(1, "Push", startedAt = today.plusSeconds(60)))
        start()

        workouts.put(session(1, "Push", startedAt = today.minusSeconds(600)))

        assertEquals(today.minusSeconds(600), store.workouts.values.single().session.startedAt)
    }

    @Test
    fun `a deleted workout is deleted there too, also one deleted while the switch was off`() = test {
        workouts.put(session(1, "One"), session(2, "Two"))
        start()

        workouts.delete(1)
        assertEquals(listOf("Two"), savedNames)

        preferences.setOn(HealthFeature.SaveWorkouts, false)
        workouts.delete(2)
        assertEquals(listOf("Two"), savedNames) // off: nothing changes there

        preferences.setOn(HealthFeature.SaveWorkouts, true)
        assertEquals(emptyList<String>(), savedNames)
        assertTrue(preferences.saved.isEmpty())
    }

    @Test
    fun `after a reinstall, a workout with the same id doesn't overwrite the older one`() = test {
        workouts.put(session(1, "Before the reinstall"))
        start()
        preferences.saved.clear() // gone with the app; Health Connect keeps its records
        workouts.sessions.value = emptyList()
        clock.now = clock.now.plusSeconds(86_400)

        workouts.put(session(1, "After it", startedAt = noon.plusSeconds(86_400)))

        assertEquals(setOf("Before the reinstall", "After it"), savedNames.toSet())
    }

    @Test
    fun `restoring a backup brings Health Connect in step, without mixing up workouts that share an id`() = test {
        start()
        val kept = session(3, "In both", startedAt = noon.minusSeconds(7200))
        workouts.put(session(1, "Logged before restoring"), session(2, "Not in the backup"), kept)
        val lastYear = session(1, "Last year's", startedAt = noon.minusSeconds(365L * 86_400))

        sync.whileHistoryIsReplaced { workouts.sessions.value = listOf(lastYear, kept) }
        sync.refresh()

        // Last year's is from before the switch: it must not take over the record of the one it replaced.
        assertEquals(listOf("In both"), savedNames)
        assertEquals(setOf(3L), preferences.saved.keys)
    }

    @Test
    fun `after restoring, a workout changed since the backup is saved as the backup has it, once`() = test {
        start()
        workouts.put(session(1, "Push", startedAt = noon.minusSeconds(600)))

        sync.whileHistoryIsReplaced { workouts.sessions.value = listOf(session(1, "Push")) } // the start was corrected since
        sync.refresh()

        assertEquals(noon, store.workouts.values.single().session.startedAt)
    }

    @Test
    fun `after restoring, a deletion that fails at first doesn't take the restored workout with it later`() = test {
        start()
        workouts.put(session(1, "Push"))
        workouts.put(session(1, "Push", startedAt = noon.minusSeconds(600))) // corrected: still the same record

        store.refusesDeletions = true
        sync.whileHistoryIsReplaced { workouts.sessions.value = listOf(session(1, "Push")) } // from before that
        sync.refresh()
        store.refusesDeletions = false
        repeat(2) { sync.refresh() }

        assertEquals(noon, store.workouts.values.single().session.startedAt)
        assertEquals(setOf(1L), preferences.saved.keys)
    }

    @Test
    fun `a restore while Health Connect can't be reached is caught up with later`() = test {
        start()
        workouts.put(session(1, "Logged before restoring"))
        val lastYear = session(1, "Last year's", startedAt = noon.minusSeconds(365L * 86_400))

        store.allowed = emptySet()
        sync.whileHistoryIsReplaced { workouts.sessions.value = listOf(lastYear) }
        sync.refresh()
        assertEquals(listOf("Logged before restoring"), savedNames)

        store.allowed = HealthFeature.entries.toSet()
        sync.refresh()
        assertEquals(emptyList<String>(), savedNames)
        assertTrue(preferences.saved.isEmpty())
    }

    @Test
    fun `a pass that was waiting for the restore doesn't save by the history from before it`() = test {
        start()
        val moved = session(3, "Moved", startedAt = noon.minusSeconds(400L * 86_400))
        workouts.put(session(3, "Moved"), session(1, "Push"))
        workouts.put(moved)
        val lastYear = session(1, "Last year's", startedAt = noon.minusSeconds(365L * 86_400))

        sync.whileHistoryIsReplaced {
            workouts.put(session(2, "Just finished"))
            workouts.sessions.value = listOf(lastYear, moved)
        }

        assertEquals(listOf("Moved"), savedNames)
    }

    @Test
    fun `a restore that fails leaves Health Connect alone`() = test {
        start()
        workouts.put(session(1, "Push"))

        runCatching { sync.whileHistoryIsReplaced { error("disk full") } }
        sync.refresh()

        assertEquals(listOf("Push"), savedNames)
        assertEquals(1, store.saves)
        workouts.put(session(2, "Pull")) // saving goes on
        assertEquals(listOf("Push", "Pull"), savedNames)
    }

    @Test
    fun `nothing is sent without permission, and everything once it's back`() = test {
        store.allowed = emptySet()
        start()
        workouts.put(session(1, "Push"))
        assertEquals(0, store.saves)

        store.allowed = setOf(HealthFeature.SaveWorkouts)
        sync.refresh()

        assertEquals(listOf("Push"), savedNames)
    }

    @Test
    fun `a failure is tried again later, and a deletion that failed too`() = test {
        workouts.put(session(1, "One"), session(2, "Two"))
        start()
        store.failure = IllegalStateException("Health Connect is updating")
        workouts.delete(1)
        workouts.put(session(3, "Three"))
        assertEquals(setOf("One", "Two"), savedNames.toSet())

        store.failure = null
        sync.refresh()

        assertEquals(setOf("Two", "Three"), savedNames.toSet())
    }

    @Test
    fun `one workout that's refused doesn't hold up the others`() = test {
        store.refusedId = 2
        workouts.put(session(1, "One"), session(2, "Refused"), session(3, "Three"))
        start()

        assertEquals(setOf("One", "Three"), savedNames.toSet())
    }

    @Test
    fun `a workout that ends before it starts isn't sent`() = test {
        workouts.put(session(1, "Clock changed").copy(endedAt = noon.minusSeconds(1)), session(2, "Fine"))
        start()

        assertEquals(listOf("Fine"), savedNames)
    }

    @Test
    fun `nothing happens where Health Connect isn't there`() = test {
        store.availability = HealthAvailability.NotSupported
        workouts.put(session(1, "Push"))
        start()

        assertEquals(0, store.saves)
    }

    private fun session(id: Long, name: String, startedAt: Instant = noon) = WorkoutSession(
        id = id, name = name, templateId = null, startedAt = startedAt, endedAt = startedAt.plusSeconds(3_600),
        exercises = listOf(
            SessionExercise(
                id = id,
                exercise = Exercise(1, "Bench", ExerciseType.STRENGTH, "Chest", "Barbell", 120, false, false, null, null, null),
                sets = List(18) { WorkoutSet(it.toLong(), it + 1, 60.0, 8, null, isCompleted = true, isPr = false) },
                previousSets = emptyList(),
            ),
        ),
    )

    private class Clock(var now: Instant) : DateProvider {
        override val zone: ZoneId = ZoneOffset.UTC
        override fun now(): Instant = now
        override fun today(): Flow<LocalDate> = flowOf(LocalDate.of(2026, 10, 3))
    }

    private class Workouts : StubWorkoutRepository() {
        val sessions = MutableStateFlow(emptyList<WorkoutSession>())

        fun put(vararg workouts: WorkoutSession) =
            sessions.update { all -> all.filter { old -> workouts.none { it.id == old.id } } + workouts }
        fun delete(id: Long) = sessions.update { all -> all.filter { it.id != id } }

        override fun observeSession(workoutId: Long): Flow<WorkoutSession?> = sessions.map { all -> all.firstOrNull { it.id == workoutId } }
        override fun observeFinishedStamps(): Flow<List<FinishedWorkoutStamp>> = sessions.map { all ->
            all.map { FinishedWorkoutStamp(it.id, it.startedAt, it.endedAt!!, it.calories, it.caloriesSource) }
        }
        override suspend fun getFinishedContents(from: Instant): Map<Long, String> =
            sessions.value.filter { it.startedAt >= from }.associate { it.id to it.toString() }
    }
}
