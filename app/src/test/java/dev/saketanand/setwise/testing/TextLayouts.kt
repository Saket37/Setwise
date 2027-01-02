package dev.saketanand.setwise.testing

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import org.junit.Assert.assertEquals

/**
 * All of the text shows: nothing is cut off or replaced with "…". Needs
 * `@GraphicsMode(GraphicsMode.Mode.NATIVE)`: without it every letter is a pixel wide, and all texts fit.
 */
fun SemanticsNodeInteraction.assertTextNotCut() {
    val layouts = mutableListOf<TextLayoutResult>()
    performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
    val layout = layouts.single()
    val lines = 0 until layout.lineCount
    val isCut = layout.multiParagraph.didExceedMaxLines ||
        lines.any { layout.isLineEllipsized(it) || layout.multiParagraph.getLineWidth(it) > layout.size.width + 1 }
    assertEquals("\"${layout.layoutInput.text}\" is cut", false, isCut)
}
