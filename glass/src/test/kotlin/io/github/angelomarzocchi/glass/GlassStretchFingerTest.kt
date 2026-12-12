package io.github.angelomarzocchi.glass

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Glass held by a finger: it leans towards it while it stays, lets go when it lifts, and takes no touch. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class GlassStretchFingerTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun heldAtItsRightEdgeItLeansRightAndSpringsBackWhenLifted() {
        lateinit var state: GlassStretchState
        rule.setContent {
            state = rememberGlassStretchState()
            Box(Modifier.fillMaxSize()) {
                Box(
                    Modifier
                        .align(Alignment.Center)
                        .size(200.dp, 64.dp)
                        .glassStretchFollowsFinger(state, GlassStretch.Default)
                        .testTag("glass"),
                )
            }
        }
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("glass").performTouchInput { down(centerRight - Offset(1f, 0f)) }
        rule.mainClock.advanceTimeBy(1_000)
        rule.runOnIdle {
            assertTrue("leans right: ${state.horizontal.value}", state.horizontal.value > 0f)
            assertEquals("at the middle of its height: none up or down", 0f, state.vertical.value, 0.5f)
        }
        // Dragged on past the edge it keeps after the finger, further than it leant inside.
        val inside = state.horizontal.value
        rule.onNodeWithTag("glass").performTouchInput { moveBy(Offset(300f, 0f)) }
        rule.mainClock.advanceTimeBy(1_000)
        rule.runOnIdle { assertTrue(state.horizontal.value > inside) }
        rule.onNodeWithTag("glass").performTouchInput { up() }
        rule.mainClock.advanceTimeBy(3_000)
        rule.runOnIdle {
            assertEquals(0f, state.horizontal.value, 0.01f)
            assertTrue(!state.isStretched || state.reach() < 0.01f)
        }
    }

    @Test
    fun aScrollInsideTakesTheDragAndTheGlassLetsGo() {
        lateinit var state: GlassStretchState
        rule.setContent {
            state = rememberGlassStretchState()
            Box(
                Modifier
                    .size(200.dp, 200.dp)
                    .glassStretchFollowsFinger(state, GlassStretch.Default)
                    .testTag("glass"),
            ) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    Box(Modifier.size(200.dp, 2_000.dp).background(Color.Gray))
                }
            }
        }
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("glass").performTouchInput { down(bottomCenter - Offset(0f, 2f)) }
        rule.mainClock.advanceTimeBy(500)
        rule.runOnIdle { assertTrue(state.vertical.value > 0f) }
        // The finger stays down, scrolling the page inside: the glass is back in its shape.
        rule.onNodeWithTag("glass").performTouchInput {
            moveBy(Offset(0f, -60f))
            moveBy(Offset(0f, -60f))
        }
        rule.mainClock.advanceTimeBy(3_000)
        rule.runOnIdle { assertEquals(0f, state.vertical.targetValue, 0f) }
    }

    @Test
    fun stretchedForTheWholeAppAButtonInTheGlassStillGetsItsClick() {
        var clicks = 0
        rule.setContent {
            CompositionLocalProvider(LocalGlassStretch provides GlassStretch.Elastic) {
                val backdrop = rememberGlassBackdrop()
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize().glassBackdrop(backdrop).background(Color.Magenta))
                    GlassSurface(
                        backdrop = backdrop,
                        material = GlassMaterial.liquid(dark = false, finish = 0.3f),
                        modifier = Modifier.align(Alignment.Center).size(240.dp, 64.dp).testTag("glass"),
                        lighting = { size ->
                            selection = Rect(4f, 4f, size.width / 3f, size.height - 4f)
                            selectionOn = 1f
                        },
                    ) {
                        BasicText("Tap me", Modifier.align(Alignment.Center).height(40.dp).clickable { clicks++ })
                    }
                }
            }
        }
        rule.onNodeWithText("Tap me").performClick()
        rule.runOnIdle { assertEquals(1, clicks) }
        // Held off to one side, the glass is drawn stretched: the plain glass's every path, out of its bounds.
        rule.onNodeWithTag("glass").performTouchInput { down(centerRight) }
        rule.mainClock.advanceTimeBy(500)
        rule.onNodeWithText("Tap me").assertExists()
        rule.onNodeWithTag("glass").performTouchInput { up() }
    }
}
