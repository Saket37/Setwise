package dev.saketanand.setwise.ui.body

import androidx.lifecycle.SavedStateHandle
import dev.saketanand.setwise.domain.ai.BodyReportReader
import dev.saketanand.setwise.domain.ai.TextReader
import dev.saketanand.setwise.domain.model.BmrEstimate
import dev.saketanand.setwise.domain.model.BodyMeasurement
import dev.saketanand.setwise.domain.model.BodySegment
import dev.saketanand.setwise.domain.model.OcrLine
import dev.saketanand.setwise.domain.model.Rating
import dev.saketanand.setwise.domain.model.SegmentValues
import dev.saketanand.setwise.domain.model.Sex
import dev.saketanand.setwise.domain.repository.BodyRepository
import dev.saketanand.setwise.testing.FakeOnDeviceModel
import dev.saketanand.setwise.testing.FakeUserSettingsRepository
import dev.saketanand.setwise.util.DateProvider
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BodyViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private val settings = FakeUserSettingsRepository()
    private val body = FakeBody()
    private val clock = Clock()
    private var ocr: List<OcrLine> = emptyList()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.viewModel(handle: SavedStateHandle = SavedStateHandle()) =
        create(handle).also { vm -> backgroundScope.launch { vm.state.collect {} } }

    private fun create(handle: SavedStateHandle = SavedStateHandle()) = BodyViewModel(
        body, settings, BodyReportReader(object : TextReader { override suspend fun read(uri: String) = ocr }, FakeOnDeviceModel()), clock, handle,
    )

    @Test
    fun `a scanned report is checked, saved, and fills the empty profile`() = runTest(dispatcher) {
        ocr = listOf(
            line("InBody170 12/08/26 18:40", 0), line("Gender: Male  Age :31", 1), line("Height : 174.0 cm", 2),
            line("Weight 81.2 kg (56.0~75.8)", 3), line("PBF 24.3 %", 4), line("BMR 1702 kcal", 5),
            line("Segmental Lean", 6), line("Right Arm 3.72 Normal", 7), line("Fitness Score 71 Points", 8),
        )
        val vm = viewModel()

        vm.onAction(BodyAction.OnReportPhoto("content://report"))
        val editor = vm.state.value.editor!!
        assertEquals(LocalDate.of(2026, 8, 12), editor.day)
        assertEquals(81.2, editor.weightKg)
        assertTrue(editor.fromReport)
        assertTrue(body.saved.isEmpty()) // nothing until checked

        vm.onAction(BodyAction.OnSave("81.2", "24.3", "", "1702", ""))

        val saved = body.saved.single()
        assertEquals(BodyMeasurement.Source.Report, saved.source)
        assertEquals(1702, saved.bmrKcal)
        // The rest of the report is kept with it, though the sheet doesn't edit it.
        assertEquals(71, saved.details.fitnessScore)
        assertEquals(SegmentValues(BodySegment.RightArm, 3.72, Rating.Normal), saved.details.segments.single())
        assertEquals(BmrEstimate(1702, BmrEstimate.Source.Report), vm.state.value.bmr)
        assertEquals(174.0, settings.settings.value.heightCm)
        assertEquals(Sex.Male, settings.settings.value.sex)
        assertNull(vm.state.value.editor)
    }

    @Test
    fun `an unbelievable value keeps the sheet open, and a photo with no report says so`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onAction(BodyAction.OnAddManually)
        vm.onAction(BodyAction.OnSave("81.2", "92", "", "", ""))
        assertTrue(vm.state.value.editor!!.isInvalid)
        assertEquals(setOf(BodyField.BodyFat), vm.state.value.editor!!.invalidFields) // marked under its field (#142)
        vm.onAction(BodyAction.OnSave("", "", "", "", ""))
        assertEquals(true, vm.state.value.editor!!.isEmpty)
        assertEquals(emptySet<BodyField>(), vm.state.value.editor!!.invalidFields)
        assertTrue(body.saved.isEmpty())

        vm.onAction(BodyAction.OnDismissEditor)
        ocr = listOf(line("Grocery list: eggs, milk", 0))
        vm.onAction(BodyAction.OnReportPhoto("content://not-a-report"))
        assertTrue(vm.state.value.readFailed)
    }

    @Test
    fun `a reading can't be for a day that hasn't happened`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onAction(BodyAction.OnAddManually)
        assertEquals(LocalDate.of(2026, 10, 5), vm.state.value.editor!!.latestDay)

        vm.onAction(BodyAction.OnDayChange(LocalDate.of(2026, 10, 6))) // tomorrow: ignored (#128)
        assertEquals(LocalDate.of(2026, 10, 5), vm.state.value.editor!!.day)
        vm.onAction(BodyAction.OnDayChange(LocalDate.of(2026, 10, 1)))
        vm.onAction(BodyAction.OnSave("81.2", "", "", "", ""))

        assertEquals(LocalDate.of(2026, 10, 1), body.saved.single().measuredOn)
    }

    @Test
    fun `an open sheet is there again after Android closed the app, with all of the report`() = runTest(dispatcher) {
        ocr = listOf(
            line("InBody170 12/08/26 18:40", 0), line("Gender: Male  Age :31", 1), line("Height : 174.0 cm", 2),
            line("Weight 81.2 kg (56.0~75.8)", 3), line("PBF 24.3 %", 4), line("BMR 1702 kcal", 5),
            line("Segmental Lean", 6), line("Right Arm 3.72 Normal", 7), line("Fitness Score 71 Points", 8),
        )
        val handle = SavedStateHandle()
        val before = viewModel(handle)
        before.onAction(BodyAction.OnReportPhoto("content://report"))
        before.onAction(BodyAction.OnSave("81.2", "92", "", "", "")) // a value that's marked
        val open = before.state.value.editor!!

        val after = viewModel(reopened(handle))
        assertEquals(open, after.state.value.editor) // the same key too, so the text fields find their text
        after.onAction(BodyAction.OnSave("81.2", "24.3", "", "1702", ""))
        assertEquals(LocalDate.of(2026, 8, 12), body.saved.single().measuredOn)
        assertEquals(open.details, body.saved.single().details)
        assertEquals(174.0, settings.settings.value.heightCm)
    }

    @Test
    fun `a saved or closed sheet stays closed, and one that can't be read is dropped`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        val vm = viewModel(handle)
        vm.onAction(BodyAction.OnAddManually)
        vm.onAction(BodyAction.OnDismissEditor)
        assertNull(viewModel(reopened(handle)).state.value.editor)
        vm.onAction(BodyAction.OnAddManually)
        vm.onAction(BodyAction.OnSave("81.2", "", "", "", ""))
        assertNull(viewModel(reopened(handle)).state.value.editor)

        val older = viewModel(SavedStateHandle(mapOf("editor" to "{\"from\":\"another version\"}")))
        assertNull(older.state.value.editor)
        older.onAction(BodyAction.OnAddManually)
        assertEquals(LocalDate.of(2026, 10, 5), older.state.value.editor!!.day)
    }

    @Test
    fun `a sheet opened yesterday can be set to today`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        val yesterday = viewModel(handle)
        yesterday.onAction(BodyAction.OnAddManually)
        assertEquals(LocalDate.of(2026, 10, 5), yesterday.state.value.editor!!.latestDay)

        clock.day = LocalDate.of(2026, 10, 6)
        val vm = viewModel(reopened(handle))
        val editor = vm.state.value.editor!!
        assertEquals(LocalDate.of(2026, 10, 5) to LocalDate.of(2026, 10, 6), editor.day to editor.latestDay)
        vm.onAction(BodyAction.OnDayChange(LocalDate.of(2026, 10, 6)))
        vm.onAction(BodyAction.OnSave("81.2", "", "", "", ""))
        assertEquals(LocalDate.of(2026, 10, 6), body.saved.single().measuredOn)
    }

    @Test
    fun `a sheet left open overnight can be set to today too`() = runTest(dispatcher) {
        val vm = create()
        val evening = backgroundScope.launch { vm.state.collect {} }
        vm.onAction(BodyAction.OnAddManually)
        evening.cancel()
        advanceTimeBy(6_000) // in the background: the state is no longer kept up to date
        clock.day = LocalDate.of(2026, 10, 6)
        backgroundScope.launch { vm.state.collect {} }
        assertEquals(LocalDate.of(2026, 10, 6), vm.state.value.editor!!.latestDay)
    }

    /** What Android hands the app when it's opened again. */
    private fun reopened(handle: SavedStateHandle) = SavedStateHandle(handle.keys().associateWith { handle.get<Any?>(it) })

    private fun line(text: String, row: Int) = OcrLine(text, 20, row * 40, 20 + text.length * 12, row * 40 + 30)

    private class FakeBody : BodyRepository {
        val saved = mutableListOf<BodyMeasurement>()
        private val all = MutableStateFlow<List<BodyMeasurement>>(emptyList())
        override fun observeMeasurements(): Flow<List<BodyMeasurement>> = all
        override suspend fun add(measurement: BodyMeasurement) {
            saved += measurement
            all.update { listOf(measurement) + it }
        }
        override suspend fun delete(id: Long) = all.update { list -> list.filter { it.id != id } }
    }

    private class Clock(var day: LocalDate = LocalDate.of(2026, 10, 5)) : DateProvider {
        override val zone: ZoneId = ZoneId.of("Asia/Kolkata")
        override fun now(): Instant = day.atTime(9, 0).atZone(zone).toInstant()
        override fun today(): Flow<LocalDate> = flowOf(day)
    }
}
