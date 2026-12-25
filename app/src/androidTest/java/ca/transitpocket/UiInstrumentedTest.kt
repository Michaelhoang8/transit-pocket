package ca.transitpocket

import android.app.UiModeManager
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import ca.transitpocket.core.Stop
import java.io.File
import java.time.Instant
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Real Compose interactions and native screenshots, never HTML renderings. */
class UiInstrumentedTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    private fun vm() = ViewModelProvider(compose.activity)[TransitViewModel::class.java]

    private fun ready() {
        compose.waitUntil(40000) { vm().state.value.info != null && !vm().state.value.loading }
    }

    private fun prepare(instant: String = "2026-11-11T14:00:00Z") {
        ready()
        compose.runOnUiThread {
            vm().preview(Instant.parse(instant))
            vm().select(Stop("6822", "6822", "WB City Hall/Bow Valley College (Free Fare Zone)"))
        }
        compose.waitUntil(15000) {
            !vm().state.value.loading &&
                vm().state.value.stop?.id == "6822" &&
                vm().state.value.preview == Instant.parse(instant) &&
                vm().state.value.at == Instant.parse(instant) &&
                vm().state.value.departures.isNotEmpty()
        }
        compose.waitForIdle()
    }

    private fun capture(name: String) {
        if (InstrumentationRegistry.getArguments().getString("capture") != "true") return
        compose.waitForIdle()
        device.waitForIdle()
        Thread.sleep(500)
        compose.waitForIdle()
        val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        val folder =
            File(compose.activity.getExternalFilesDir(null), "screenshots").apply { mkdirs() }
        File(folder, name).outputStream().use {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
        bitmap.recycle()
    }

    @Test
    fun searchSaveTripAndRecreationUseActualSchedule() {
        prepare()
        compose.onNodeWithContentDescription("Find stop").performClick()
        compose.onNodeWithText("Name or stop number").performTextInput("City Hall")
        compose.waitUntil(10000) {
            !vm().state.value.searchLoading && vm().state.value.search.size > 1
        }
        val stops = vm().state.value.search
        assertEquals(stops.size, stops.map { it.id }.distinct().size)
        compose.waitForIdle()
        compose.waitUntil(10000) {
            compose.onNode(hasText("Stop 6822 \u00b7 ID 6822") and hasClickAction()).isDisplayed()
        }
        assertTrue(vm().state.value.search.all { it.name.contains("City Hall", ignoreCase = true) })
        capture("stop-search.png")
        compose.onNode(hasText("Stop 6822 \u00b7 ID 6822") and hasClickAction()).performClick()
        compose.waitUntil(10000) {
            !vm().state.value.loading && vm().state.value.stop?.id == "6822"
        }
        if (vm().state.value.saved.none { it.id == "6822" })
            compose.onNodeWithContentDescription("Save stop").performClick()
        compose.waitUntil(10000) { vm().state.value.saved.any { it.id == "6822" } }
        compose.onNodeWithText("Looking at another day").assertIsDisplayed()
        compose.onNodeWithText("Wed 11 Nov \u00b7 08:00 ABT").assertIsDisplayed()
        capture("departure-board.png")
        val first = vm().state.value.departures.first()
        compose.onAllNodesWithText(first.row.headsign).onFirst().performClick()
        compose.waitUntil(10000) { vm().state.value.trip != null }
        compose.waitUntil(10000) {
            compose.onNodeWithText("Scheduled trip \u00b7 ${first.serviceDate}").isDisplayed()
        }
        compose.waitForIdle()
        capture("trip-stops.png")
        device.pressBack()
        compose.waitForIdle()
        assertEquals(Lifecycle.State.RESUMED, compose.activityRule.scenario.state)
        compose.waitUntil(10000) { vm().state.value.trip == null }
        compose.onNodeWithText("Departures").assertIsDisplayed()
        compose.activityRule.scenario.recreate()
        ready()
        assertEquals("6822", vm().state.value.stop?.id)
        compose.onNodeWithContentDescription("Unsave stop").assertExists()
        compose.onNodeWithText("Looking at another day").assertExists()
        compose.onNodeWithContentDescription("About the timetable").performClick()
        compose.onNodeWithText("927,070").assertExists()
        capture("schedule-data.png")
        device.pressBack()
        compose.onNodeWithText("Departures").assertExists()
    }

    @Test
    fun overnightServiceShowsTheActualNextDate() {
        prepare("2026-11-12T05:55:00Z")
        compose.waitUntil(10000) {
            compose.onAllNodesWithText("12 Nov").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onAllNodesWithText("12 Nov").onFirst().assertIsDisplayed()
        capture("overnight-board.png")
        val first = vm().state.value.departures.first()
        compose.onAllNodesWithText(first.row.headsign).onFirst().performClick()
        compose.waitUntil(10000) { vm().state.value.trip != null }
        compose.waitUntil(10000) {
            compose.onNodeWithText("Scheduled trip \u00b7 ${first.serviceDate}").isDisplayed()
        }
        capture("overnight-trip.png")
    }

    @Test
    fun darkLargeFontAndLandscapeRetainReadableNativeControls() {
        prepare()
        val manager = compose.activity.getSystemService(Context.UI_MODE_SERVICE) as UiModeManager
        val scale = device.executeShellCommand("settings get system font_scale").trim()
        try {
            compose.runOnUiThread { manager.setApplicationNightMode(UiModeManager.MODE_NIGHT_YES) }
            Thread.sleep(900)
            ready()
            capture("dark-board.png")
            compose.runOnUiThread { manager.setApplicationNightMode(UiModeManager.MODE_NIGHT_NO) }
            device.executeShellCommand("settings put system font_scale 2.0")
            Thread.sleep(1000)
            ready()
            compose.onNodeWithContentDescription("Find stop").assertIsDisplayed()
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText("Back to now").assertIsDisplayed().performSemanticsAction(
                SemanticsActions.GetTextLayoutResult
            ) {
                it(layouts)
            }
            assertEquals(1, layouts.single().lineCount)
            capture("large-font-board.png")
            device.executeShellCommand("settings put system font_scale 1.0")
            device.setOrientationLeft()
            Thread.sleep(1000)
            ready()
            compose.onNodeWithContentDescription("About the timetable").assertIsDisplayed()
            capture("landscape-board.png")
        } finally {
            device.executeShellCommand(
                "settings put system font_scale ${scale.toFloatOrNull() ?: 1.0f}"
            )
            device.setOrientationNatural()
            device.unfreezeRotation()
            compose.runOnUiThread { manager.setApplicationNightMode(UiModeManager.MODE_NIGHT_AUTO) }
        }
    }
}
