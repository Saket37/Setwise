package dev.saketanand.setwise.domain

import dev.saketanand.setwise.data.seed.ExerciseSeedFile
import dev.saketanand.setwise.domain.model.ExerciseSearch
import java.io.File
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Against the real library (assets/exercises.json), by name as the app lists it. */
class ExerciseSearchTest {

    private val library = Json { ignoreUnknownKeys = true }
        .decodeFromString<ExerciseSeedFile>(File("src/main/assets/exercises.json").readText()).exercises.map { it.name }.sortedBy { it.lowercase() }

    private fun found(query: String) = ExerciseSearch(query).find(library) { it }

    @Test
    fun `hyphens, brackets, capitals and spaces don't matter`() {
        listOf("pull up", "pullup", "Pull-Up", "pullups", "pull ups", " PULL  up ").forEach { typed ->
            assertEquals(typed, setOf("Pull-up", "Assisted Pull-up (Machine)", "Wide-grip Pull-up"), found(typed).toSet())
        }
        assertEquals(setOf("Bent-over Row (Barbell)", "Bent-over Row (Dumbbell)", "Bent-over Row (Smith Machine)"), found("bent over row").toSet())
        assertTrue("T-Bar Row" in found("tbar"))
        assertTrue("Lat Pulldown (Wide Grip)" in found("lat pull down"))
        assertTrue("Skull Crusher (EZ Bar)" in found("skullcrusher"))
    }

    @Test
    fun `the words can come in any order`() {
        assertTrue("Bench Press (Barbell)" in found("barbell bench"))
        assertTrue("Bicep Curl (Dumbbell)" in found("dumbbell curl"))
        assertEquals(listOf("Face Pull (Rope)"), found("rope face"))
    }

    @Test
    fun `the words together go first, the rest stays in order`() {
        assertEquals("T-Bar Row", found("t-bar").first())
        assertEquals("T-Bar Row", found("T-Bar Row").first())
        assertEquals("Chin-up", found("chin-up").first()) // not the "chin" in Machine
        assertTrue("V-Bar" in found("v-bar").first())
        assertEquals("Hip Thrust (Barbell)", found("hip thrust").first())
        // A plural is the same search, and its "s" isn't the one of Smith Machine.
        for (one in listOf("squat", "deadlift", "shrug", "hip thrust", "leg extension", "calf raise", "row")) assertEquals(found(one), found(one + "s"))
        // A letter or two aren't looked for inside words: no squat for the "t".
        assertTrue(found("t-bar").none { "Squat" in it })
        // All of them together, or none: as they were.
        assertEquals(library.filter { "Curl" in it }, found("curl"))
        assertEquals(found("dumbbell curl"), library.filter { it in found("dumbbell curl") })
    }

    @Test
    fun `gym shorthand and other words for the same thing`() {
        assertEquals(found("overhead press"), found("ohp"))
        assertEquals(found("romanian deadlift"), found("rdl"))
        assertEquals(found("dumbbell curl"), found("db curl"))
        assertTrue("Overhead Press (Barbell)" in found("military press"))
        assertTrue("Chest Fly (Cable)" in found("cable flyes"))
        assertEquals(found("dip"), found("dips"))
        assertTrue("Bicep Curl (Barbell)" in found("biceps"))
    }

    @Test
    fun `an exercise of one's own can be named in shorthand`() {
        fun finds(query: String, name: String) = assertTrue("$query → $name", ExerciseSearch(query).matches(name))
        finds("dumbbell fly", "DB Fly")
        finds("db fly", "DB Fly")
        finds("romanian", "RDL")
        finds("rdl", "RDL")
        finds("pull up", "Weighted Pullup")
        finds("extension", "Hyperextension") // inside a longer word
        finds("臥推", "槓鈴臥推") // names without spaces
    }

    @Test
    fun `it doesn't find more than was asked for`() {
        assertEquals(emptyList<String>(), found("zottman"))
        assertEquals(emptyList<String>(), found("bench squat"))
        // Shorthand isn't looked for inside words ("handle"), nor a word across others ("straight bar").
        assertEquals(found("deadlift"), found("dl"))
        assertTrue(found("tbar").none { "Straight Bar" in it })
    }

    @Test
    fun `while a name is typed out, it's never lost from the list`() {
        val lost = (library + listOf("Svend Press", "RDL", "Flatbed Drag", "Übung für Rücken", "दंड बैठक", "21s", "90/90")).flatMap { name ->
            (1..name.length).map { name.take(it) }.filterNot { typed -> ExerciseSearch(typed).matches(name) }.map { "$it → $name" }
        }
        assertEquals(emptyList<String>(), lost)
    }

    @Test
    fun `no search finds everything, and punctuation only what has it`() {
        assertEquals(library, found(""))
        assertEquals(library, found("  "))
        assertEquals(library.filter { "(" in it }, found("("))
        assertEquals(emptyList<String>(), found("%"))
    }
}
