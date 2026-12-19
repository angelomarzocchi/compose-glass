package io.github.angelomarzocchi.glass

import android.os.Build
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.concurrent.Executors
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.async
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The stills of [rememberStillGlassBackdrop], on a real renderer: a still that comes in just as its wait
 * ends is neither lost nor left open, and the reader never runs out of images. Needs API 29 or later. Run
 * with `./gradlew :glass:connectedDebugAndroidTest`.
 */
@RunWith(AndroidJUnit4::class)
class StillsTest {
    // The thread the stills are asked for on, standing in for the main thread. A plain executor, not a
    // scheduled one: the wait's deadline then falls on another thread, as it does for the main thread,
    // and can come while this one is busy.
    private val executor = Executors.newSingleThreadExecutor()
    private val thread = executor.asCoroutineDispatcher()
    private val density = Density(1f)
    private val size = IntSize(32, 32)

    @Before
    fun needsStills() = assumeTrue("stills need API 29", Build.VERSION.SDK_INT >= 29)

    @After
    fun stop() = thread.close()

    private suspend fun Stills.takeOne(): ImageBitmap? = withContext(thread) { take(density, LayoutDirection.Ltr) { drawRect(Color.Red) } }

    @Test
    fun aStillThatComesAsItsWaitEndsIsKept() = runBlocking {
        Stills(size, 2.seconds).use { stills ->
            // Two stills held: the one on show and the one before it. A new renderer is slow to give its
            // first, hence the long wait.
            assertNotNull("first still", stills.takeOne())
            assertNotNull("second still", stills.takeOne())

            // The third is drawn, and the thread is then busy for longer than the wait (as the main thread
            // of a slow phone, drawing a frame): the still comes in, its wait ends, and only then does the
            // thread come back to it.
            val wait = 200.milliseconds
            stills.wait = wait
            val third = async { stills.takeOne() }
            executor.execute { busyFor(wait * 4) }

            val late = third.await()
            // Before the fix the late still was lost and never closed, and here the reader, three images
            // out, threw "maxImages (3) has already been acquired".
            val fourth = stills.takeOne()
            assertNotNull("the still that came in as its wait ended", late)
            assertNotNull("the still after it", fourth)
            assertEquals(size.width, fourth!!.width)
        }
    }

    @Test
    fun stillsThatComeAfterTheirWaitAreLetGo() = runBlocking {
        Stills(size, 1.milliseconds).use { stills ->
            // A wait too short for any still: they all come in after it, and each is let go. The reader
            // never runs out of images nor the renderer of buffers, and a still given time to come comes.
            repeat(24) { stills.takeOne() }
            stills.wait = 2.seconds
            assertNotNull("a still after many late ones", stills.takeOne())
        }
    }

    private fun busyFor(duration: Duration) = Thread.sleep(duration.inWholeMilliseconds)
}
