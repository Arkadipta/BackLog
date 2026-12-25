package com.backlog.baselineprofile

import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/**
 * The same journeys, timed with none of the app compiled ahead and with what
 * its baseline profile compiles. Run on an emulator, so compare the two and
 * don't read either as a phone's times.
 */
@RunWith(Parameterized::class)
class Benchmarks(@Suppress("unused") private val name: String, private val compilation: CompilationMode) {
    @get:Rule
    val rule = MacrobenchmarkRule()

    private val app = Journeys(Journeys.device())

    @Before
    fun seed() = app.seed()

    @Test
    fun coldStart() = start(StartupMode.COLD)

    @Test
    fun warmStart() = start(StartupMode.WARM)

    /** The widget's way in. Fully drawn is when its field is there to type in. */
    @Test
    fun coldQuickAddWindow() = rule.measureRepeated(
        packageName = APP,
        metrics = listOf(StartupTimingMetric()),
        compilationMode = compilation,
        startupMode = StartupMode.COLD,
        iterations = STARTS,
        setupBlock = { pressHome() },
    ) {
        startActivityAndWait(Journeys.windowIntent())
        app.awaitWindow()
    }

    @Test
    fun openToday() = frames { app.openToday() }

    @Test
    fun openPlanned() = frames { app.openPlanned() }

    @Test
    fun openQuickAdd() = frames { app.openQuickAdd() }

    private fun start(mode: StartupMode) = rule.measureRepeated(
        packageName = APP,
        metrics = listOf(StartupTimingMetric()),
        compilationMode = compilation,
        startupMode = mode,
        iterations = STARTS,
        setupBlock = { pressHome() },
    ) {
        startActivityAndWait()
        app.awaitHome()
    }

    /** The first time a new process does [journey]: later times run code the JIT has already compiled. */
    @OptIn(ExperimentalMetricApi::class)
    private fun frames(journey: () -> Unit) = rule.measureRepeated(
        packageName = APP,
        metrics = listOf(FrameTimingMetric(), FrameWorkMetric()),
        compilationMode = compilation,
        iterations = OPENS,
        setupBlock = {
            killProcess()
            pressHome()
            startActivityAndWait()
            app.awaitHome()
            device.waitForIdle()
        },
    ) { journey() }

    companion object {
        private const val STARTS = 20
        private const val OPENS = 15

        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun compilations(): List<Array<Any>> = listOf(
            arrayOf("none", CompilationMode.None()),
            arrayOf("profile", CompilationMode.Partial(BaselineProfileMode.Require)),
        )
    }
}
