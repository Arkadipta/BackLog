package com.backlog.baselineprofile

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Records what the app runs in the journeys that should feel quick (dogfood
 * item 31). `./gradlew :androidApp:generateBaselineProfile` runs it and merges
 * what each test records. Each starts with the process stopped.
 */
@RunWith(AndroidJUnit4::class)
class ProfileGenerator {
    @get:Rule
    val rule = BaselineProfileRule()

    private val app = Journeys(Journeys.device())

    @Before
    fun seed() = app.seed()

    /** The startup profile too: R8 puts these classes first. */
    @Test
    fun startup() = record(startup = true) { startHome() }

    @Test
    fun today() = record {
        startHome()
        app.openToday()
        app.scroll()
        app.back()
    }

    @Test
    fun planned() = record {
        startHome()
        app.openPlanned()
        app.scroll()
        app.back()
    }

    @Test
    fun list() = record {
        startHome()
        app.openList("Work")
        app.scroll()
        app.back()
    }

    @Test
    fun quickAdd() = record {
        startHome()
        app.openQuickAdd()
        app.typeAndSave("Post the form +Errands tomorrow !med")
        app.openList("Garden")
        app.openQuickAdd()
        app.typeAndSave("Order seeds fri @town")
        app.back()
        app.openToday()
        app.openQuickAdd()
        app.typeAndSave("Call the bank 11pm")
        app.back()
    }

    @Test
    fun quickAddWindow() = record {
        startActivityAndWait(Journeys.windowIntent())
        app.awaitWindow()
        app.typeAndSave("Buy milk +Errands today")
    }

    private fun MacrobenchmarkScope.startHome() {
        pressHome()
        startActivityAndWait()
        app.awaitHome()
    }

    private fun record(startup: Boolean = false, journey: MacrobenchmarkScope.() -> Unit) =
        rule.collect(packageName = APP, includeInStartupProfile = startup, maxIterations = 5) {
            killProcess()
            journey()
        }
}
