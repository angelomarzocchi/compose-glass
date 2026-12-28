package io.github.angelomarzocchi.glass

import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.HardwareRenderer
import android.graphics.PixelFormat
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.hardware.HardwareBuffer
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A still of [source]: the page as it was a moment ago, taken again every [every]. For glass over a part
 * of the page that hardly changes from one frame to the next — a bar over a blurred background, over a
 * page that only moves under other glass — while the page under it keeps changing (a video, a camera).
 *
 * Glass over a live page draws again whenever the page does: the page under it, its frost and its program,
 * every frame. Over a still it draws again only when a new still is taken, or when its own lights move;
 * in between it costs nothing. What it shows is at most [every] old, and the still is taken at [scale] of
 * the page's size: the page under glass is bent and frosted, and a half-size still is not told apart.
 *
 * The stills are drawn by a renderer of their own, made once and kept: the GPU draws one when it can, and
 * nothing waits for it. Until the first still, and below Android 10, the glass sees the live page. Use it
 * as any backdrop, in [GlassSurface] or [GlassPainter.drawBody]; the page is still recorded with
 * [glassBackdrop] on [source].
 *
 * Where glass is [GlassQuality.Frosted] ([rememberGlassQuality], read here), the still is taken already
 * frosted, once for all the glass over it, and smaller: a surface is then a single shape filled with it,
 * whatever its material's own frost. Frosted by each surface for itself, a new still cost as many blurs
 * as there were surfaces, all in one frame. Where glass is [GlassQuality.Tinted] nothing shows through,
 * and no stills are taken.
 */
@Composable
public fun rememberStillGlassBackdrop(source: GlassBackdrop, every: Duration = 250.milliseconds, scale: Float = 0.5f): GlassBackdrop {
    val layer = rememberGraphicsLayer()
    val still = remember(layer) { GlassBackdrop(layer) }
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val quality = rememberGlassQuality()
    LaunchedEffect(source, still) { snapshotFlow { source.origin }.collect { still.origin = it } }
    LaunchedEffect(source, still, every, scale, density, direction, quality) {
        // Frosted once, for all the plain glass over it: soft already, it can be smaller.
        val frosted = quality == GlassQuality.Frosted && Build.VERSION.SDK_INT >= 31
        val scale = if (frosted) scale * FrostedStillScale else scale
        val frost = if (frosted) with(density) { PlainFrost.toPx() } else 0f
        var shown = IntSize.Zero
        var stills: Any? = null
        try {
            while (true) {
                // Only while the page is being drawn: no stills of a screen nobody sees.
                withFrameNanos { }
                val size = source.layer.size
                if (size.width <= 0 || size.height <= 0) continue
                if (shown != size) {
                    // Not a still yet, or the page changed size: the live page meanwhile.
                    layer.record(density, direction, size) { drawLayer(source.layer) }
                    shown = size
                    still.frosted = null
                    still.version++
                }
                if (Build.VERSION.SDK_INT < 29 || quality == GlassQuality.Tinted) return@LaunchedEffect
                val reduced = IntSize((size.width * scale).roundToInt().coerceAtLeast(1), (size.height * scale).roundToInt().coerceAtLeast(1))
                val camera = (stills as? Stills)?.takeIf { it.size == reduced && !it.spent } ?: run {
                    (stills as? Stills)?.close()
                    Stills(reduced, frost = frost * scale).also { stills = it }
                }
                val image = camera.take(density, direction) { scale(scale, scale, pivot = Offset.Zero) { drawLayer(source.layer) } }
                if (image != null && source.layer.size == size) {
                    layer.record(density, direction, size) {
                        drawImage(image, srcOffset = IntOffset.Zero, srcSize = reduced, dstOffset = IntOffset.Zero, dstSize = size, filterQuality = FilterQuality.Low)
                    }
                    still.frosted = if (frosted) FrostedStill(image, scale) else null
                    still.version++
                }
                delay(every)
            }
        } finally {
            (stills as? Stills)?.close()
        }
    }
    return still
}

/** A still of the page already frosted, [scale] of its size: what plain glass is filled with. */
internal class FrostedStill(val image: ImageBitmap, val scale: Float)

/** How much smaller a still already frosted is taken than a sharp one. */
private const val FrostedStillScale = 0.5f

/**
 * Takes stills of a drawing, [size] pixels: a renderer and the surface it draws into, made once, blurred
 * by [frost] pixels (from Android 12). A still
 * is asked for and not waited on — the render thread goes on with the window's frames — and comes back
 * as a bitmap on the GPU's own memory, which stays good until two stills later. A still not in within
 * [wait] is given up on: the glass keeps the one before.
 *
 * Images are taken from the reader and given back on a thread of their own, never on the caller's. Below
 * Android 13 taking one waits for the GPU to finish drawing it, holding the reader's lock meanwhile: on a
 * phone whose GPU was busy that stopped the main thread for tens of milliseconds at every still, and at
 * worst for the five seconds that make the system offer to close the app.
 */
@RequiresApi(29)
internal class Stills(val size: IntSize, var wait: Duration = StillWait, frost: Float = 0f) : AutoCloseable {
    private val reader =
        ImageReader.newInstance(size.width, size.height, PixelFormat.RGBA_8888, MaxImages, HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or HardwareBuffer.USAGE_GPU_COLOR_OUTPUT)
    private val node = RenderNode("glass still").apply { setPosition(0, 0, size.width, size.height) }

    /** What the drawing goes into when it is frosted: a node of its own, for the blur to be the node's. */
    private val blurred =
        if (frost > 0f && Build.VERSION.SDK_INT >= 31) {
            RenderNode("glass still, frosted").apply {
                setPosition(0, 0, size.width, size.height)
                setRenderEffect(RenderEffect.createBlurEffect(frost, frost, Shader.TileMode.CLAMP))
            }
        } else {
            null
        }
    private val renderer = HardwareRenderer().apply {
        setSurface(reader.surface)
        setContentRoot(node)
    }
    private val worker = StillsThread.handler

    /** A still, and the image that holds its memory. */
    private class Still(val image: Image, val bitmap: Bitmap)

    // The still on show and the one before it: a buffer is drawn into again only once neither shows it.
    private var current: Still? = null
    private var previous: Still? = null

    // The still that is in and nobody has taken yet, and who waits for one: both guarded by [lock].
    private val lock = Any()
    private var arrived: Still? = null
    private var awaited: CompletableDeferred<Unit>? = null
    private var closed = false

    /**
     * True once the reader hands out no more images: these stills are done with, and new ones are made.
     * It should not happen, as every image taken is closed or kept; if it ever does, the glass goes on
     * rather than the app closing.
     */
    @Volatile
    var spent: Boolean = false
        private set

    init {
        reader.setOnImageAvailableListener({ receive() }, worker)
    }

    /** A still of [block], or null when one could not be had this time. */
    suspend fun take(density: Density, direction: LayoutDirection, block: DrawScope.() -> Unit): ImageBitmap? {
        if (spent) return null
        // Only word that the still is in crosses the wait, never the still itself. A wait can end at any
        // moment, even as the still comes in (its deadline, or the effect cancelled), and an image handed
        // across it was then lost and never closed: three out, and the reader threw. The still is taken
        // after the wait, with nothing between taking it and keeping it. The word is asked for before the
        // still is drawn: one that comes in before anyone listens is not missed.
        val queued = CompletableDeferred<Unit>()
        val late = synchronized(lock) {
            awaited = queued
            arrived.also { arrived = null }
        }
        // A still that came after its wait was over: given back, or the renderer would run out of buffers
        // and wait for one on the render thread.
        giveBack(late)
        val page = blurred ?: node
        val canvas = page.beginRecording(size.width, size.height)
        try {
            CanvasDrawScope().draw(density, direction, androidx.compose.ui.graphics.Canvas(canvas), Size(size.width.toFloat(), size.height.toFloat()), block)
        } finally {
            page.endRecording()
        }
        if (blurred != null) {
            node.beginRecording(size.width, size.height).drawRenderNode(blurred)
            node.endRecording()
        }
        renderer.createRenderRequest().setWaitForPresent(false).syncAndDraw()
        withTimeoutOrNull(wait) { queued.await() }
        val still = synchronized(lock) { arrived.also { arrived = null } } ?: return null
        giveBack(previous)
        previous = current
        current = still
        return still.bitmap.asImageBitmap()
    }

    /** On the stills' thread: the next image out of the queue, kept until [take] comes for it. */
    private fun receive() {
        // One already in and not taken makes room first: the reader hands out only so many.
        synchronized(lock) { arrived.also { arrived = null } }?.image?.close()
        val image = acquire()
        val bitmap = image?.let {
            runCatching { it.hardwareBuffer?.use { buffer -> Bitmap.wrapHardwareBuffer(buffer, ColorSpace.get(ColorSpace.Named.SRGB)) } }.getOrNull()
        }
        if (image != null && bitmap == null) image.close()
        val waiting = synchronized(lock) {
            if (image != null && bitmap != null) {
                if (closed) image.close() else arrived = Still(image, bitmap)
            }
            awaited
        }
        waiting?.complete(Unit)
    }

    /** The next image in the queue; null when there is none, or when the reader hands out no more. */
    private fun acquire(): Image? =
        try {
            reader.acquireNextImage()
        } catch (e: IllegalStateException) {
            // All the images it may hand out are out: no more stills from this reader.
            spent = true
            null
        }

    /** The buffer of [still] can be drawn into again: said on the stills' thread, as saying it can wait too. */
    private fun giveBack(still: Still?) {
        if (still != null) worker.post { still.image.close() }
    }

    override fun close() {
        renderer.destroy()
        val out = synchronized(lock) {
            closed = true
            listOfNotNull(arrived, current, previous).also { arrived = null }
        }
        current = null
        previous = null
        // After any image on its way in, on the same thread: nothing is taken from a closed reader.
        worker.post {
            out.forEach { it.image.close() }
            reader.close()
        }
    }

    private companion object {
        /** The still on show, the one before it, the one coming in, and one being given back. */
        const val MaxImages = 4
        val StillWait = 500.milliseconds
    }
}

/** The thread stills come in on, one for the whole app: started with the first still, it sleeps between them. */
private object StillsThread {
    val handler: Handler by lazy { Handler(HandlerThread("glass-stills").apply { start() }.looper) }
}
