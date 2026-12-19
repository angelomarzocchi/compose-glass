package io.github.angelomarzocchi.glass

import android.graphics.RuntimeShader
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The AGSL programs compile on a real renderer. Only a device or an emulator with API 33 or later can
 * say: the JVM tests cannot compile AGSL. Run with `./gradlew :glass:connectedDebugAndroidTest`.
 */
@RunWith(AndroidJUnit4::class)
class GlassShaderTest {

    @Test
    fun bothProgramsCompile() {
        assumeTrue("AGSL needs API 33", Build.VERSION.SDK_INT >= 33)
        assertNull(glassShaderError())
    }

    /** What bites the selection is set on both programs: a uniform either one dropped would throw at draw time. */
    @Test
    fun bothProgramsTakeTheSelectionCuts() {
        assumeTrue("AGSL needs API 33", Build.VERSION.SDK_INT >= 33)
        for (source in listOf(GlassBodyShader, GlassInkShader)) {
            val shader = RuntimeShader(source)
            shader.setFloatUniform("cutA", 10f, 4f, 62f, 48f)
            shader.setFloatUniform("cutB", 70f, 4f, 122f, 48f)
            shader.setFloatUniform("cutOn", 1f, 0.5f, 9f)
        }
    }
}
