package io.github.angelomarzocchi.glass

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/*
 * Glass that gives under a finger: held, it leans towards where the finger is on it — its left side
 * pulled out with the finger left of the middle, its right side right of it, its top above, its bottom
 * below, more the nearer the edge — and stays so for as long as the finger stays. Dragged past an edge
 * it goes on stretching after the finger, less and less. Only when the finger lifts does it spring back,
 * with a wobble. Stretched one way it gets a little thinner the other, as if it kept its volume.
 *
 * The same motion as compose-lumen's LightMenu, on both axes at once and on any glass.
 */

/** Which ways a glass stretches. */
public enum class GlassStretchAxes {
    /** Left and right only: a bar, a row of chips. */
    Horizontal,

    /** Up and down only: a menu, a column. */
    Vertical,

    /** Both at once, each after where the finger is along it: a FAB, a card, an island. */
    Both,
    ;

    internal val horizontal: Boolean get() = this != Vertical
    internal val vertical: Boolean get() = this != Horizontal
}

/**
 * How a glass gives under a finger. Give it to one surface (`GlassSurface(stretch = …)`) or to all of
 * them at once ([LocalGlassStretch]).
 *
 * @param axes which ways it stretches.
 * @param inside how far it leans towards a finger at its very edge: none with the finger at its middle,
 *   in proportion in between.
 * @param most the furthest it stretches, with the finger dragged far past an edge.
 * @param give the share of the finger's way past an edge the glass follows at first, 0 to 1: it follows
 *   less and less after, towards [most].
 * @param narrowing how much thinner it gets across, as a share of how far it is stretched along: it keeps
 *   some of its volume. 0 keeps it as wide as it is.
 * @param contentFollows how much what it holds rides along with the body, 0 to 1: 1 keeps it in the
 *   middle of the stretched glass, 0 leaves it where it is laid out.
 * @param letGo how far off a side that does not stretch the finger may go before the glass lets go.
 * @param follow how the glass follows the finger: quick and without bounce reads as held, not thrown.
 * @param release how it goes back once the finger lifts: a little bounce reads as soft.
 * @param yieldsToContent whether the glass lets go when what it holds takes the drag — a list that
 *   scrolls, a slider — so that the glass does not stretch while its content moves. Taps never count.
 */
@Immutable
public data class GlassStretch(
    val axes: GlassStretchAxes = GlassStretchAxes.Both,
    val inside: Dp = 6.dp,
    val most: Dp = 16.dp,
    val give: Float = 0.5f,
    val narrowing: Float = 0.12f,
    val contentFollows: Float = 1f,
    val letGo: Dp = 48.dp,
    val follow: AnimationSpec<Float> = StretchFollow,
    val release: AnimationSpec<Float> = StretchRelease,
    val yieldsToContent: Boolean = true,
) {
    public companion object {
        /** The LightMenu's own: a lean you feel more than see, and a soft wobble back. */
        public val Default: GlassStretch = GlassStretch()

        /** Barely there: for a large panel or sheet, which should not look like jelly. */
        public val Subtle: GlassStretch = GlassStretch(
            inside = 3.dp,
            most = 8.dp,
            narrowing = 0.08f,
            release = spring(dampingRatio = 0.7f, stiffness = 500f),
        )

        /** Jelly: for something small that is meant to be played with — a FAB, a toggle. */
        public val Elastic: GlassStretch = GlassStretch(
            inside = 10.dp,
            most = 28.dp,
            give = 0.65f,
            narrowing = 0.2f,
            release = spring(dampingRatio = 0.35f, stiffness = 320f),
        )
    }
}

/**
 * How glass gives under a finger below this point, or null — the default — for it to keep still.
 * Every [GlassSurface] reads it unless it is given a `stretch` of its own (null there keeps that one
 * still).
 *
 * ```kotlin
 * CompositionLocalProvider(LocalGlassStretch provides GlassStretch.Default) { App() }
 * ```
 */
public val LocalGlassStretch: ProvidableCompositionLocal<GlassStretch?> = staticCompositionLocalOf { null }

/**
 * How far a glass is stretched this frame, in its own pixels — for a surface that draws its own shape
 * with [GlassPainter], or one that follows the finger its own way (compose-lumen's LightMenu);
 * [GlassSurface] keeps one by itself. A finger moves it with [glassStretchFollowsFinger], or by hand
 * with [pullTo] and [letGo]; its two axes can be animated directly as well.
 */
@Stable
public class GlassStretchState {
    /** Signed: below 0 the left side is pulled out, above 0 the right one. */
    public val horizontal: Animatable<Float, AnimationVector1D> = Animatable(0f)

    /** Signed: below 0 the top is pulled up, above 0 the bottom down. */
    public val vertical: Animatable<Float, AnimationVector1D> = Animatable(0f)

    /** Whether the glass is out of its shape at all this frame. */
    public val isStretched: Boolean get() = horizontal.value != 0f || vertical.value != 0f

    /** The furthest the body reaches past its bounds this frame: the overhang [GlassPainter.drawBody] wants. */
    public fun reach(): Float = max(abs(horizontal.value), abs(vertical.value))

    /**
     * [bounds] stretched: longer on the pulled sides, thinner across by [GlassStretch.narrowing] of the
     * stretch the other way.
     */
    public fun body(bounds: Rect, stretch: GlassStretch): Rect =
        stretchedBody(bounds, horizontal.value, vertical.value, stretch.narrowing)

    /** How far what the glass holds rides along with it this frame ([GlassStretch.contentFollows]). */
    public fun contentOffset(stretch: GlassStretch): Offset {
        val follows = stretch.contentFollows.coerceIn(0f, 1f)
        return Offset(horizontal.value / 2f * follows, vertical.value / 2f * follows)
    }

    /**
     * Leans the glass towards [target] — signed pixels on each axis, as [GlassStretch.lean] gives them —
     * on [spec]: the finger's [GlassStretch.follow], usually.
     */
    public fun pullTo(target: Offset, spec: AnimationSpec<Float>, scope: CoroutineScope) {
        if (target.x != horizontal.targetValue || !horizontal.isRunning) scope.launch { horizontal.animateTo(target.x, spec) }
        if (target.y != vertical.targetValue || !vertical.isRunning) scope.launch { vertical.animateTo(target.y, spec) }
    }

    /** Lets the glass go back to its shape on [spec]: [GlassStretch.release], usually. */
    public fun letGo(spec: AnimationSpec<Float>, scope: CoroutineScope) {
        if (horizontal.value != 0f || horizontal.targetValue != 0f) scope.launch { horizontal.animateTo(0f, spec) }
        if (vertical.value != 0f || vertical.targetValue != 0f) scope.launch { vertical.animateTo(0f, spec) }
    }

    internal suspend fun reset() {
        horizontal.snapTo(0f)
        vertical.snapTo(0f)
    }
}

/** A stretch state for one surface. */
@Composable
public fun rememberGlassStretchState(): GlassStretchState = remember { GlassStretchState() }

/**
 * The finger stretches the glass ([state]) as [stretch] says, without taking the touch from anything
 * under it: a button still gets its click. Put it where the surface's own bounds are measured.
 */
public fun Modifier.glassStretchFollowsFinger(state: GlassStretchState, stretch: GlassStretch): Modifier =
    pointerInput(state, stretch) {
        coroutineScope {
            val scope = this
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                try {
                    state.pullTo(stretch.lean(down.position, size.toSize(), this), stretch.follow, scope)
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        // Something inside took the drag — a scroll, a slider: the finger is moving it, not the glass.
                        if (stretch.yieldsToContent && change.isConsumed) break
                        if (change.positionChanged()) {
                            state.pullTo(stretch.lean(change.position, size.toSize(), this), stretch.follow, scope)
                        }
                    }
                } finally {
                    // Lifted, taken by something inside, or cancelled: back it goes.
                    state.letGo(stretch.release, scope)
                }
            }
        }
    }

/**
 * How far glass of [size] leans towards a finger at [at], both in its own pixels: the signed stretch
 * along each axis (below 0 the left side or the top is pulled out), or none once the finger has gone
 * [GlassStretch.letGo] off a side that does not stretch. Hand it to [GlassStretchState.pullTo].
 */
public fun GlassStretch.lean(at: Offset, size: Size, density: Density): Offset = with(density) {
    val width = size.width
    val height = size.height
    val off = letGo.toPx()
    val offSides = at.x < -off || at.x > width + off
    val offEnds = at.y < -off || at.y > height + off
    if ((offSides && !axes.horizontal) || (offEnds && !axes.vertical)) return Offset.Zero
    val inside = inside.toPx()
    val most = most.toPx()
    Offset(
        if (axes.horizontal) stretchAlong(at.x, width, inside, most, give) else 0f,
        if (axes.vertical) stretchAlong(at.y, height, inside, most, give) else 0f,
    )
}

/**
 * The stretch along one axis, signed (below 0 the start is pulled out), for a finger at [at] on a
 * surface [length] long: [inside] at either edge, growing in proportion from none at the middle, then on
 * from there towards [most] past the edge, following [give] of the finger's way at first and less and
 * less.
 */
internal fun stretchAlong(at: Float, length: Float, inside: Float, most: Float, give: Float): Float {
    if (length <= 0f) return 0f
    val half = length / 2f
    val off = at - half
    if (abs(off) <= half) return inside * off / half
    val room = max(most - inside, 0f)
    val beyond = abs(off) - half
    val follows = give.coerceIn(0f, 1f)
    val pulled = if (room > 0f && follows > 0f) inside + room * (1f - exp(-beyond * follows / room)) else inside
    return if (off < 0f) -pulled else pulled
}

/** [bounds] pulled out by [horizontal] and [vertical], each thinning the other way by [narrowing] of itself. */
internal fun stretchedBody(bounds: Rect, horizontal: Float, vertical: Float, narrowing: Float): Rect {
    if (horizontal == 0f && vertical == 0f) return bounds
    val thin = narrowing.coerceAtLeast(0f)
    // Never thinner than half: a stretch that large is a setting gone wrong, not a shape.
    val acrossX = min(abs(vertical) * thin, bounds.width / 4f)
    val acrossY = min(abs(horizontal) * thin, bounds.height / 4f)
    return Rect(
        left = bounds.left + min(horizontal, 0f) + acrossX,
        top = bounds.top + min(vertical, 0f) + acrossY,
        right = bounds.right + max(horizontal, 0f) - acrossX,
        bottom = bounds.bottom + max(vertical, 0f) - acrossY,
    )
}

/** The outline of a stretched body, in the layer's pixels, for the layer holding what is engraved to clip to. */
internal data class StretchedOutline(val body: Rect, val radius: Float, val bottomRadius: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val most = min(body.width, body.height) / 2f
        val top = CornerRadius(min(radius, most))
        val bottom = CornerRadius(min(bottomRadius, most))
        return Outline.Rounded(RoundRect(body, top, top, bottom, bottom))
    }
}

/** The glass after the finger: quick and without bounce, so it reads as held, not thrown. */
private val StretchFollow = spring<Float>(dampingRatio = 1f, stiffness = 900f)

/** Let go: back with a wobble. */
private val StretchRelease = spring<Float>(dampingRatio = 0.45f, stiffness = 380f)
