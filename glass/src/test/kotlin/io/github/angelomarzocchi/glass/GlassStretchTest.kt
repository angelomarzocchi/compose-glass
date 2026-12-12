package io.github.angelomarzocchi.glass

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** How far glass leans towards the finger: by where it is, on each axis, never past the most, and without a jump. */
class GlassStretchTest {
    private val length = 260f
    private val inside = 6f
    private val most = 16f

    private fun at(x: Float) = stretchAlong(x, length, inside, most, give = 0.5f)

    @Test
    fun noneAtTheMiddleAndInsideAtTheEdges() {
        assertEquals(0f, at(length / 2f), 1e-4f)
        assertEquals(-inside, at(0f), 1e-4f)
        assertEquals(inside, at(length), 1e-4f)
    }

    @Test
    fun growsWithTheFingerNeverPastTheMostAndWithoutAJump() {
        var before = at(-400f)
        var x = -400f
        while (x <= length + 400f) {
            val now = at(x)
            assertTrue("not growing at $x", now >= before - 1e-4f)
            assertTrue("a jump at $x", abs(now - before) < 0.6f)
            assertTrue("past the most at $x", abs(now) <= most + 1e-4f)
            before = now
            x += 1f
        }
        assertTrue(at(length + 400f) > most * 0.95f)
    }

    @Test
    fun pastTheEdgeItFollowsItsGiveOfTheFingersWayAtFirst() {
        assertEquals(inside + 0.5f, at(length + 1f), 0.02f)
        // A tenth of a pixel past the edge: the curve has not bent yet.
        assertEquals(inside + 0.08f, stretchAlong(length + 0.1f, length, inside, most, give = 0.8f), 0.002f)
        assertEquals(inside, stretchAlong(length + 50f, length, inside, most, give = 0f), 1e-4f)
    }

    @Test
    fun bothAxesLeanAtOnceTowardsTheFinger() {
        val stretch = GlassStretch(inside = 6.dp, most = 16.dp)
        val target = stretch.lean(Offset(0f, 100f), Size(100f, 100f), Density(1f))
        assertEquals(-6f, target.x, 1e-4f)
        assertEquals(6f, target.y, 1e-4f)
    }

    @Test
    fun oneAxisKeepsTheOtherStill() {
        val density = Density(1f)
        val across = GlassStretch(axes = GlassStretchAxes.Horizontal).lean(Offset(100f, 100f), Size(100f, 100f), density)
        assertTrue(across.x > 0f)
        assertEquals(0f, across.y, 0f)
        val down = GlassStretch(axes = GlassStretchAxes.Vertical).lean(Offset(100f, 100f), Size(100f, 100f), density)
        assertEquals(0f, down.x, 0f)
        assertTrue(down.y > 0f)
    }

    @Test
    fun offASideThatDoesNotStretchItLetsGo() {
        val density = Density(1f)
        val vertical = GlassStretch(axes = GlassStretchAxes.Vertical, letGo = 48.dp)
        assertEquals(Offset.Zero, vertical.lean(Offset(200f, 100f), Size(100f, 100f), density))
        // Off an end that does stretch, it keeps after the finger.
        assertTrue(vertical.lean(Offset(50f, 300f), Size(100f, 100f), density).y > 6f)
    }

    @Test
    fun theBodyIsLongerOnThePulledSidesAndThinnerAcross() {
        val bounds = Rect(0f, 0f, 200f, 60f)
        val body = stretchedBody(bounds, horizontal = 10f, vertical = -4f, narrowing = 0.1f)
        // Pulled out 10 to the right, and a little thinner across from being pulled up.
        assertEquals(200f + 10f - 0.4f, body.right, 1e-4f)
        assertEquals(0.4f, body.left, 1e-4f)
        assertEquals(-4f + 1f, body.top, 1e-4f)
        assertEquals(60f - 1f, body.bottom, 1e-4f)
        assertEquals(bounds, stretchedBody(bounds, 0f, 0f, 0.1f))
    }
}
