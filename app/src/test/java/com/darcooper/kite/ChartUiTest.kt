package com.darcooper.kite

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.core.app.ApplicationProvider
import com.darcooper.kite.data.Forecast
import com.darcooper.kite.data.ForecastSnapshot
import com.darcooper.kite.data.KeptForecasts
import com.darcooper.kite.data.ModelSeries
import com.darcooper.kite.data.Observation
import com.darcooper.kite.data.SeedSpots
import com.darcooper.kite.data.SpotConditions
import com.darcooper.kite.data.WindModel
import com.darcooper.kite.domain.WindSample
import com.darcooper.kite.ui.ActualVsForecastCard
import com.darcooper.kite.ui.KiteTheme
import com.darcooper.kite.ui.MainViewModel
import com.darcooper.kite.ui.WIND_CHART_PAD_LEFT
import com.darcooper.kite.ui.WIND_CHART_TAG
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** The forecast-and-actual chart as it is used: tapped, dragged and read. All numbers are made up. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h900dp-420dpi")
class ChartUiTest {
    @get:Rule val rule = createComposeRule()

    private val offset = 39600 // Melbourne summer time, UTC+11
    private val day = Instant.parse("2026-12-18T13:00:00Z").epochSecond // local midnight, Saturday 19 December
    private fun hour(h: Int) = day + h * 3600L
    private val now = hour(15) + 2400 // 15:40
    private val spot = SeedSpots.all.first()

    /** Six days from midnight: the newest forecast says a steady 12 kn from 200 degrees, gusting 16. */
    private fun conditions(): SpotConditions {
        val zone = ZoneOffset.ofTotalSeconds(offset)
        val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")
        val n = 6 * 24
        val times = (0 until n).map { LocalDateTime.ofEpochSecond(hour(it), 0, zone).format(fmt) }
        return SpotConditions(
            Forecast(times, offset, List(n) { 20.0 }, listOf(ModelSeries(WindModel.BEST, List(n) { 12.0 }, List(n) { 16.0 }, List(n) { 200.0 })),
                isDay = (0 until n).map { if (it % 24 in 6..20) 1 else 0 }),
            null, now * 1000, overWater = true,
        )
    }

    /** The forecast as it stood at 07:05: 20 kn from the south-west for every hour from 08:00. */
    private val morning = KeptForecasts(first = ForecastSnapshot(hour(7) + 300, hour(8),
        listOf(ModelSeries(WindModel.BEST, List(48) { 20.0 }, List(48) { 26.0 }, List(48) { 225.0 }))))

    private fun show(kept: KeptForecasts? = morning, unit: String = "kn") {
        val app = ApplicationProvider.getApplicationContext<Application>()
        app.filesDir.listFiles()?.forEach { it.delete() }
        val vm = MainViewModel(app)
        vm.updateSettings(vm.settings.copy(speedUnit = unit))
        val station = Observation("YMEN", "Essendon Arpt", -37.728, 144.902, now - 600, 17.4, 22.0, 210.0, 21.0, 15.9)
        vm.setObservationsForTest(spot.id, listOf(station))
        // A report every half hour up to 15:30: 17.4 kn from 210 degrees, gusting 22.
        vm.setStationHistoryForTest(spot.id, MainViewModel.StationHistory(station, (0..31).map { WindSample(hour(0) + it * 1800L, 17.4, 22.0, 210.0) }))
        if (kept != null) vm.setKeptForTest(spot.id, kept)
        val data = conditions()
        rule.setContent {
            KiteTheme { Surface { Column(Modifier.verticalScroll(rememberScrollState())) { ActualVsForecastCard(vm, spot, data, nowMs = now * 1000) } } }
        }
    }

    private fun xOf(hourOfDay: Double, width: Int, padLeft: Float) = padLeft + (hourOfDay / 24.0 * (width - padLeft)).toFloat()

    private fun tapAt(hourOfDay: Double) = rule.onNodeWithTag(WIND_CHART_TAG).performTouchInput {
        click(Offset(xOf(hourOfDay, width, WIND_CHART_PAD_LEFT.toPx()), height / 2f))
    }

    @Test fun untilTheChartIsTouchedItSaysHowToReadIt() {
        show()
        rule.onNodeWithText("Tap or drag on the chart to read a time.").assertIsDisplayed()
    }

    @Test fun tappingAPassedHourReadsTheMeasuredWindAndTheForecastAsItStood() {
        show()
        tapAt(14.1)
        rule.onNodeWithText("Sat 14:00").assertIsDisplayed()
        rule.onNodeWithText("Measured 17 kn SSW, gusts 22 · Forecast was 20 kn SW, as of 07:05").assertIsDisplayed()
    }

    /** Not a check: leaves pictures of the chart in use under app/build/shots. */
    @Test fun picturesOfTheChartInUse() {
        show(unit = "km/h")
        tapAt(14.0)
        java.io.File("build/shots").mkdirs()
        rule.onRoot().captureRoboImage("build/shots/wind_chart_read.png")
        rule.onNodeWithText("3-Day").performClick()
        rule.onRoot().captureRoboImage("build/shots/wind_chart_3day.png")
        rule.onNodeWithText("5-Day").performClick()
        rule.onRoot().captureRoboImage("build/shots/wind_chart_5day.png")
    }

    @Test fun changingTheSpanClearsTheReading() {
        show()
        tapAt(14.0)
        rule.onNodeWithText("3-Day").performClick()
        rule.onNodeWithText("Tap or drag on the chart to read a time.").assertIsDisplayed()
    }

    @Test fun onALongerSpanATapReadsTheDayUnderIt() {
        show()
        rule.onNodeWithText("3-Day").performClick()
        // Two thirds of the way across three days is midnight at the start of Monday.
        rule.onNodeWithTag(WIND_CHART_TAG).performTouchInput {
            val pad = WIND_CHART_PAD_LEFT.toPx()
            click(Offset(pad + (width - pad) * (2f / 3f + 10f / 72f), height / 2f))
        }
        rule.onNodeWithText("Mon 10:00").assertIsDisplayed()
        rule.onNodeWithText("Forecast 12 kn SSW, gusts 16").assertIsDisplayed()
    }

    @Test fun tappingAnHourToComeReadsTheForecastAlone() {
        show()
        tapAt(20.0)
        rule.onNodeWithText("Sat 20:00").assertIsDisplayed()
        rule.onNodeWithText("Forecast 12 kn SSW, gusts 16").assertIsDisplayed()
    }

    @Test fun anHourWithNoKeptForecastIsReadAsTheModelsCurrentValue() {
        show()
        tapAt(3.0)
        rule.onNodeWithText("Measured 17 kn SSW, gusts 22 · Model now says 12 kn SSW (no earlier forecast was kept)").assertIsDisplayed()
    }

    @Test fun draggingAcrossTheChartMovesTheReading() {
        show()
        rule.onNodeWithTag(WIND_CHART_TAG).performTouchInput {
            val pad = WIND_CHART_PAD_LEFT.toPx()
            swipe(Offset(xOf(9.0, width, pad), height / 2f), Offset(xOf(11.0, width, pad), height / 2f), durationMillis = 400)
        }
        rule.onNodeWithText("Sat 11:00").assertIsDisplayed()
    }

    @Test fun theReadingCanBeCleared() {
        show()
        tapAt(14.0)
        rule.onNodeWithContentDescription("Clear the reading").performClick()
        rule.onNodeWithText("Tap or drag on the chart to read a time.").assertIsDisplayed()
        rule.onNodeWithText("Sat 14:00").assertDoesNotExist()
    }

    @Test fun theReadingIsInTheChosenUnit() {
        show(unit = "km/h")
        tapAt(14.0)
        rule.onNodeWithText("Measured 32 km/h SSW, gusts 41 · Forecast was 37 km/h SW, as of 07:05").assertIsDisplayed()
    }

    @Test fun theLegendAndTheSummaryNameTheKeptForecast() {
        show()
        rule.onNodeWithText("Forecast as it stood").assertIsDisplayed()
        rule.onNodeWithText("Model now, with hindsight").assertIsDisplayed() // midnight to 07:00 has nothing kept
        rule.onNodeWithText("made beforehand (as of 07:05)", substring = true).assertIsDisplayed()
    }

    @Test fun withNothingKeptTheChartSaysTheComparisonIsNotATest() {
        show(kept = null)
        rule.onNodeWithText("Forecast as it stood").assertDoesNotExist()
        rule.onNodeWithText("Model now, with hindsight").assertIsDisplayed()
        rule.onNodeWithText("That is not a test of the forecast", substring = true).assertIsDisplayed()
    }
}
