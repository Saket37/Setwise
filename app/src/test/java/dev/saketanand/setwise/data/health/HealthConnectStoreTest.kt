package dev.saketanand.setwise.data.health

import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.testing.FakeHealthConnectClient
import androidx.health.connect.client.testing.FakePermissionController
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.health.connect.client.units.Mass
import androidx.test.platform.app.InstrumentationRegistry
import dev.saketanand.setwise.domain.health.BodyWeightReading
import dev.saketanand.setwise.domain.health.HealthFeature
import dev.saketanand.setwise.domain.health.WorkoutToSave
import dev.saketanand.setwise.domain.model.CardioValues
import dev.saketanand.setwise.domain.model.Exercise
import dev.saketanand.setwise.domain.model.ExerciseType
import dev.saketanand.setwise.domain.model.SessionExercise
import dev.saketanand.setwise.domain.model.WorkoutSession
import dev.saketanand.setwise.domain.model.WorkoutSet
import dev.saketanand.setwise.util.DateProvider
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import kotlin.reflect.KClass
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Against Google's fake of Health Connect, which checks records as the real one does. */
@RunWith(RobolectricTestRunner::class)
class HealthConnectStoreTest {

    private val permissions = FakePermissionController(grantAll = false)
    private val client = FakeHealthConnectClient(permissionController = permissions)
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val store = HealthConnectStore(context, Delhi) { client }

    private val start = Instant.parse("2026-10-03T12:00:00Z")
    private val locale = Locale.getDefault()

    @Before fun setUp() = Locale.setDefault(Locale.US)

    @After fun tearDown() = Locale.setDefault(locale)

    @Test
    fun `a workout is saved with its times, sets and calories`() = runTest {
        store.save(WorkoutToSave("workout-1", 1, push))

        val record = all(ExerciseSessionRecord::class).single()
        assertEquals(ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING, record.exerciseType)
        assertEquals("Push Day", record.title)
        assertEquals(start to start.plusSeconds(3_600), record.startTime to record.endTime)
        assertEquals(ZoneOffset.ofHoursMinutes(5, 30), record.startZoneOffset)
        assertEquals("Bench Press (Barbell): 62.5 kg × 8, 62.5 kg × 6\nPull-up: 10 reps, +5 kg × 8\nPlank: 1:05", record.notes)
        assertEquals(
            listOf(
                segment(260, 300, ExerciseSegment.EXERCISE_SEGMENT_TYPE_BENCH_PRESS, 8),
                segment(560, 600, ExerciseSegment.EXERCISE_SEGMENT_TYPE_BENCH_PRESS, 6),
                segment(860, 900, ExerciseSegment.EXERCISE_SEGMENT_TYPE_PULL_UP, 10),
                segment(900, 910, ExerciseSegment.EXERCISE_SEGMENT_TYPE_PULL_UP, 8), // ticked off right after: only what's left
                segment(1_135, 1_200, ExerciseSegment.EXERCISE_SEGMENT_TYPE_PLANK, 0), // its own 65 seconds
            ),
            record.segments,
        )
        assertEquals(320.0, all(TotalCaloriesBurnedRecord::class).single().energy.inKilocalories, 0.001)
    }

    @Test
    fun `saving it again replaces it, and removes calories it no longer has`() = runTest {
        store.save(WorkoutToSave("workout-1", 1, push))
        store.save(WorkoutToSave("workout-1", 2, push.copy(name = "Push, shorter", calories = null)))

        assertEquals(listOf("Push, shorter"), all(ExerciseSessionRecord::class).map { it.title })
        assertEquals(0, all(TotalCaloriesBurnedRecord::class).size)
    }

    @Test
    fun `deleting removes only that workout, with its calories`() = runTest {
        store.save(WorkoutToSave("workout-1", 1, push))
        store.save(WorkoutToSave("workout-2", 1, push.copy(name = "Other")))

        store.delete("workout-1")

        assertEquals(listOf("Other"), all(ExerciseSessionRecord::class).map { it.title })
        assertEquals(1, all(TotalCaloriesBurnedRecord::class).size)
    }

    @Test
    fun `sets logged together are one segment, those outside the workout only in the notes`() = runTest {
        val together = start.plusSeconds(600)
        val session = push.copy(
            exercises = listOf(
                lifting("Back Squat (Barbell)", ExerciseType.STRENGTH, List(3) { set(100.0, 5, at = together) }),
                lifting("Leg Press", ExerciseType.STRENGTH, listOf(set(200.0, 10, at = together))), // same moment: no time left for it
                lifting("Leg Extension", ExerciseType.STRENGTH, listOf(set(50.0, 12, at = start.plusSeconds(9_000)))), // added the next day
                lifting("Lying Leg Curl", ExerciseType.STRENGTH, listOf(set(40.0, 12, at = start.minusSeconds(5)))),
                lifting("Crunch", ExerciseType.BODYWEIGHT, listOf(set(null, 20, at = null), set(null, 20, at = together, done = false))),
            ),
        )
        store.save(WorkoutToSave("workout-1", 1, session))

        val record = all(ExerciseSessionRecord::class).single()
        assertEquals(listOf(segment(480, 600, ExerciseSegment.EXERCISE_SEGMENT_TYPE_SQUAT, 15)), record.segments)
        assertEquals(
            "Back Squat (Barbell): 100 kg × 5, 100 kg × 5, 100 kg × 5\nLeg Press: 200 kg × 10\nLeg Extension: 50 kg × 12\n" +
                "Lying Leg Curl: 40 kg × 12\nCrunch: 20 reps",
            record.notes,
        )
    }

    @Test
    fun `cardio is what it was, on its own or after lifting`() = runTest {
        val run = cardio("Treadmill", CardioValues(durationSec = 1_500, speedMinKmh = 9.0, speedMaxKmh = 10.0, distanceKm = 4.2))
        val walk = cardio("Treadmill", CardioValues(durationSec = 1_500, inclinePct = 12.0, speedMinKmh = 5.0))
        suspend fun saved(vararg exercises: SessionExercise): Pair<Int, List<Int>> {
            store.save(WorkoutToSave("workout", clock++, push.copy(exercises = exercises.toList())))
            return all(ExerciseSessionRecord::class).single().let { record -> record.exerciseType to record.segments.map { it.segmentType } }
        }

        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL to listOf(ExerciseSegment.EXERCISE_SEGMENT_TYPE_RUNNING_TREADMILL), saved(run),
        )
        assertEquals("Treadmill: 25:00 · 4.2 km", all(ExerciseSessionRecord::class).single().notes)
        assertEquals(ExerciseSessionRecord.EXERCISE_TYPE_WALKING to listOf(ExerciseSegment.EXERCISE_SEGMENT_TYPE_WALKING), saved(walk))
        assertEquals(ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT, saved(run, cardio("Swimming", CardioValues(durationSec = 600), at = 3_000)).first)
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING to
                listOf(ExerciseSegment.EXERCISE_SEGMENT_TYPE_BENCH_PRESS, ExerciseSegment.EXERCISE_SEGMENT_TYPE_OTHER_WORKOUT),
            saved(lifting("Bench Press (Barbell)", ExerciseType.STRENGTH, listOf(set(60.0, 8, at = start.plusSeconds(60)))), run),
        )
    }

    /** Health Connect refuses a workout whose segments don't fit its type: none of the library may be one. */
    @Test
    fun `every exercise in the library can be saved, alone, after lifting and before cardio`() = runTest {
        val json = context.assets.open("exercises.json").bufferedReader().use { it.readText() }
        val root = Json.parseToJsonElement(json)
        val library = (runCatching { root.jsonArray }.getOrNull() ?: root.jsonObject.getValue("exercises").jsonArray).map { it.jsonObject }
        assertTrue(library.size > 150)
        val bench = lifting("Bench Press (Barbell)", ExerciseType.STRENGTH, listOf(set(60.0, 8, at = start.plusSeconds(60))))
        val bike = cardio("Stationary Bike", CardioValues(durationSec = 60), at = 3_500)

        library.forEach { entry ->
            val name = entry.getValue("name").jsonPrimitive.content
            val type = ExerciseType.valueOf(entry.getValue("type").jsonPrimitive.content)
            val exercise = if (type == ExerciseType.CARDIO) {
                cardio(name, CardioValues(durationSec = 600))
            } else {
                lifting(name, type, listOf(set(20.0, 8, at = start.plusSeconds(1_800))))
            }
            listOf(listOf(exercise), listOf(bench, exercise), listOf(exercise, bike)).forEach { exercises ->
                store.save(WorkoutToSave("workout", clock++, push.copy(exercises = exercises)))
                assertEquals(name, exercises.size, all(ExerciseSessionRecord::class).single().segments.size)
            }
        }
    }

    @Test
    fun `a workout with nothing ticked off, or no name, can be saved`() = runTest {
        store.save(WorkoutToSave("workout-1", 1, push.copy(name = " ", exercises = emptyList(), calories = null)))

        val record = all(ExerciseSessionRecord::class).single()
        assertEquals(listOf(null, null), listOf(record.title, record.notes))
    }

    @Test
    fun `a feature is allowed once all its permissions are`() = runTest {
        assertEquals(emptySet<HealthFeature>(), store.allowed())

        permissions.grantPermission(HealthPermission.getWritePermission(ExerciseSessionRecord::class))
        permissions.grantPermission(HealthPermission.getReadPermission(WeightRecord::class))
        assertEquals(setOf(HealthFeature.BodyWeight), store.allowed())

        permissions.grantPermission(HealthPermission.getWritePermission(TotalCaloriesBurnedRecord::class))
        assertEquals(setOf(HealthFeature.SaveWorkouts, HealthFeature.BodyWeight), store.allowed())
    }

    @Test
    fun `heart rate comes a list for each device, over many pages`() = runTest {
        val watch = Metadata.autoRecorded(Device(Device.TYPE_WATCH, model = "Watch"))
        val strap = Metadata.autoRecorded(Device(Device.TYPE_CHEST_STRAP, model = "Strap"))
        client.insertRecords(
            (0 until 1_500).map { heartRate(it * 2L, 120, watch) } + heartRate(30, 125, strap) + heartRate(9_000, 90, watch),
        )

        val sources = store.heartRate(start, start.plusSeconds(3_600))

        assertEquals(listOf(1, 1_500), sources.map { it.size }.sorted())
        assertEquals(setOf(125), sources.single { it.size == 1 }.map { it.bpm }.toSet())
    }

    @Test
    fun `a recording that began before the workout counts from the workout's start`() = runTest {
        val watch = Metadata.autoRecorded(Device(Device.TYPE_WATCH, model = "Watch"))
        val end = start.plusSeconds(3_600)
        // (One that also ends after the workout is read too, but not by this fake.)
        val samples = (-5L..59L).map { HeartRateRecord.Sample(start.plusSeconds(it * 60), 100 + it) }
        client.insertRecords(
            listOf(
                HeartRateRecord(samples.first().time, null, samples.last().time.plusSeconds(1), null, samples, watch),
                heartRate(-600, 90, Metadata.autoRecorded(Device(Device.TYPE_CHEST_STRAP, model = "Taken off before"))),
            ),
        )

        val readings = store.heartRate(start, end).single()

        assertEquals(start to end.minusSeconds(60), readings.first().at to readings.last().at)
        assertEquals(60, readings.size)
    }

    @Test
    fun `the newest body weight is read`() = runTest {
        assertEquals(null, store.latestBodyWeight(start.minusSeconds(86_400)))
        val scale = Metadata.autoRecorded(Device(Device.TYPE_SCALE))
        client.insertRecords(listOf(10L to 70.0, 30L to 71.5, 20L to 72.0).map { (at, kg) -> WeightRecord(start.plusSeconds(at), null, Mass.kilograms(kg), scale) })

        assertEquals(BodyWeightReading(start.plusSeconds(30), 71.5), store.latestBodyWeight(start))
        assertEquals(null, store.latestBodyWeight(start.plusSeconds(60)))

        // A suitcase on the scale afterwards: not the user, whose own weight still counts.
        client.insertRecords(listOf(WeightRecord(start.plusSeconds(40), null, Mass.kilograms(3.0), scale)))
        assertEquals(BodyWeightReading(start.plusSeconds(30), 71.5), store.latestBodyWeight(start))
    }

    private var clock = 1L

    private val push by lazy {
        WorkoutSession(
            id = 1, name = "Push Day", templateId = null, startedAt = start, endedAt = start.plusSeconds(3_600), calories = 320,
            exercises = listOf(
                lifting(
                    "Bench Press (Barbell)", ExerciseType.STRENGTH,
                    listOf(set(62.5, 8, start.plusSeconds(300)), set(62.5, 6, start.plusSeconds(600)), set(70.0, 5, null, done = false)),
                ),
                lifting("Pull-up", ExerciseType.BODYWEIGHT, listOf(set(null, 10, start.plusSeconds(900)), set(5.0, 8, start.plusSeconds(910)))),
                lifting("Plank", ExerciseType.BODYWEIGHT, listOf(set(null, null, start.plusSeconds(1_200), seconds = 65))),
            ),
        )
    }

    private fun segment(from: Long, to: Long, type: Int, reps: Int) = ExerciseSegment(start.plusSeconds(from), start.plusSeconds(to), type, reps)

    private fun heartRate(at: Long, bpm: Long, metadata: Metadata): HeartRateRecord {
        val time = start.plusSeconds(at)
        return HeartRateRecord(time, null, time.plusSeconds(1), null, listOf(HeartRateRecord.Sample(time, bpm)), metadata)
    }

    private suspend fun <T : Record> all(type: KClass<T>): List<T> =
        client.readRecords(ReadRecordsRequest(type, TimeRangeFilter.after(Instant.EPOCH))).records

    private fun lifting(name: String, type: ExerciseType, sets: List<WorkoutSet>) =
        SessionExercise(1, Exercise(1, name, type, "Chest", "Barbell", 120, false, false, null, null, null), sets, emptyList())

    private fun cardio(name: String, values: CardioValues, at: Long = 1_800) =
        lifting(name, ExerciseType.CARDIO, listOf(set(null, null, start.plusSeconds(at)).copy(cardio = values)))

    private fun set(kg: Double?, reps: Int?, at: Instant?, seconds: Int? = null, done: Boolean = true) =
        WorkoutSet(1, 1, kg, reps, seconds, isCompleted = done, isPr = false, completedAt = at)

    private object Delhi : DateProvider {
        override val zone: ZoneId = ZoneId.of("Asia/Kolkata")
        override fun now(): Instant = Instant.parse("2026-10-03T18:00:00Z")
        override fun today(): Flow<LocalDate> = flowOf(LocalDate.of(2026, 10, 3))
    }
}
