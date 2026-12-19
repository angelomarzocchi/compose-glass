package io.github.angelomarzocchi.glass

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.boundingRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a cut takes out of the selection, as the plain glass draws it: the programs' `bite`, kept in step. */
class SelectionCutTest {
    private val tab = Rect(100f, 10f, 152f, 54f)

    @Test
    fun aWholeCutIsItsCapsuleGrownByTheGap() {
        val bite = bitingCut(tab, share = 1f, gap = 6f)!!
        assertEquals(Rect(94f, 4f, 158f, 60f), bite.boundingRect)
        assertEquals(28f, bite.topLeftCornerRadius.x, 1e-4f)
    }

    @Test
    fun aFadingCutShrinksIntoItsCapsuleAndIsGoneBeforeNothing() {
        val sizes = listOf(1f, 0.9f, 0.6f, 0.3f).map { bitingCut(tab, it, gap = 6f)?.boundingRect?.height ?: 0f }
        for (i in 1 until sizes.size) assertTrue("$sizes", sizes[i] < sizes[i - 1])
        assertNull(bitingCut(tab, share = 0.05f, gap = 6f))
        assertNull(bitingCut(tab, share = 0f, gap = 6f))
    }

    @Test
    fun aCutWithNoAreaTakesNothing() {
        assertEquals(0f, cutShare(Rect.Zero, 1f), 0f)
        assertEquals(1f, cutShare(tab, 3f), 0f)
    }
}
