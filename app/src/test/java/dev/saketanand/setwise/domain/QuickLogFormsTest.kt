package dev.saketanand.setwise.domain

import dev.saketanand.setwise.domain.model.QuickLogParser
import dev.saketanand.setwise.domain.model.SetFact
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Every way to write a set, next to every other: a new pattern mustn't take a weight or a count from
 * what's on the other side of a comma. The sets are known, so nothing is compared with the parser itself.
 */
class QuickLogFormsTest {

    /** [text] is for these sets; n sets of r reps, and w kg. */
    private class Form(val text: String, val hasWeight: Boolean, val isOne: Boolean = false) {
        fun write(n: Int, r: Int, w: String) = text.replace("n", "$n").replace("r", "$r").replace("w", w).replace("R", "reps").replace("S", "sets").replace("F", "for")
        fun sets(n: Int, r: Int, w: String) = List(if (isOne) 1 else n) { SetFact(w.toDouble().takeIf { hasWeight }, r, null) }
    }

    private val forms = listOf("nxr", "n x r", "nxr R", "n S of r", "n S of r R", "n by r", "r R x n").map { Form(it, hasWeight = false) } +
        Form("r R", hasWeight = false, isOne = true) +
        listOf(
            "nxr at w", "nxr at wkg", "nxr @w", "nxr wkg", "nxr +wkg", "wkg nxr", "w kg n x r", "at wkg nxr", "n S of r at w", "n S of r R at wkg", "n S of r wkg", "wkg n S of r",
            "w F n S of r", "wkg F n S of r", "w F r F n S", "w F r R x n", "wxrxn", "wkg x r x n", "nxrxwkg", "r R at wkg x n", "wkg r R x n", "wkg r R n S",
        ).map { Form(it, hasWeight = true) } +
        listOf("wxr", "wkg x r", "wxr R", "r R at w", "r R at wkg", "r R wkg", "wkg r R", "w F r", "wkg F r R").map { Form(it, hasWeight = true, isOne = true) }

    private fun check(line: String, sets: List<SetFact>, wrong: MutableList<String>) {
        val parse = QuickLogParser.parse(line)
        if (parse.sets != sets || parse.leftover.isNotEmpty()) wrong += "$line: ${parse.sets.map { "${it.weightKg} x ${it.reps}" }}, left ${parse.leftover}"
    }

    @Test
    fun `each on its own`() {
        val wrong = mutableListOf<String>()
        forms.forEach { check("bench ${it.write(3, 8, "60")}", it.sets(3, 8, "60"), wrong) }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test
    fun `each next to every other`() {
        val wrong = mutableListOf<String>()
        val pairs = forms.flatMap { a -> forms.map { b -> a to b } }
            // "60kg x 8, 5 reps": the 5 may well be at 60 kg too.
            .filterNot { (a, b) -> a.isOne && a.hasWeight && b.text == "r R" }
        pairs.forEach { (a, b) ->
            val sets = a.sets(3, 8, "60") + b.sets(2, 5, "82.5")
            listOf(", ", "; ", " - ").forEach { check("bench ${a.write(3, 8, "60")}$it${b.write(2, 5, "82.5")}", sets, wrong) }
        }
        assertEquals(emptyList<String>(), wrong)
    }
}
