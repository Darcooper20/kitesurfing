package com.darcooper.kite

import com.darcooper.kite.data.Forecast
import com.darcooper.kite.data.ForecastSnapshot
import com.darcooper.kite.data.KeptForecasts
import com.darcooper.kite.data.ModelSeries
import com.darcooper.kite.data.WindModel
import com.darcooper.kite.domain.ForecastKind
import com.darcooper.kite.domain.WindSample
import com.darcooper.kite.domain.axisStep
import com.darcooper.kite.domain.axisTop
import com.darcooper.kite.domain.directionMarks
import com.darcooper.kite.domain.forecastLine
import com.darcooper.kite.domain.keepForecasts
import com.darcooper.kite.domain.keepOutlook
import com.darcooper.kite.domain.LineSummary
import com.darcooper.kite.domain.hourEpochs
import com.darcooper.kite.domain.lineSummary
import com.darcooper.kite.domain.summaryWords
import com.darcooper.kite.domain.nightSpans
import com.darcooper.kite.domain.readoutAt
import com.darcooper.kite.domain.readoutWords
import com.darcooper.kite.domain.ForecastPoint
import com.darcooper.kite.domain.Readout
import com.darcooper.kite.data.SpotConditions
import com.darcooper.kite.data.Store
import com.darcooper.kite.domain.sample
import com.darcooper.kite.domain.snapshotOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

class ChartTest {
    private val offset = 39600 // Melbourne summer time, UTC+11
    private val day = Instant.parse("2026-12-18T13:00:00Z").epochSecond // local midnight, 19 December
    private fun hour(h: Int) = day + h * 3600L

    private fun forecast(fromHour: Int, hours: Int, models: Map<WindModel, (Int) -> Double>): Forecast {
        val zone = ZoneOffset.ofTotalSeconds(offset)
        val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")
        val times = (0 until hours).map { LocalDateTime.ofEpochSecond(hour(fromHour + it), 0, zone).format(fmt) }
        return Forecast(
            times, offset, List(hours) { 20.0 },
            models.map { (m, kn) -> ModelSeries(m, List(hours) { kn(fromHour + it) }, List(hours) { kn(fromHour + it) * 1.3 }, List(hours) { 200.0 }) },
        )
    }

    private fun snap(takenSec: Long, kn: Double = 10.0): ForecastSnapshot {
        val start = Math.floorDiv(takenSec + 3599, 3600L) * 3600L
        return ForecastSnapshot(takenSec, start, listOf(ModelSeries(WindModel.BEST, List(48) { kn }, List(48) { kn + 5 }, List(48) { 200.0 })))
    }

    private fun latest(kn: Double = 12.0, hours: Int = 48) = (0 until hours).map { WindSample(hour(it), kn, kn + 4, 180.0) }

    // ---- Keeping a forecast as it stood -------------------------------------------------------

    @Test fun aSnapshotKeepsTheHoursStillToComeWhenItWasTaken() {
        val f = forecast(-24, 120, mapOf(WindModel.BEST to { h -> 10.0 + h }))
        val s = snapshotOf(f, hour(7) + 300)!!
        assertEquals(hour(7) + 300, s.takenSec)
        assertEquals(hour(8), s.startSec)
        assertEquals(48, s.models.single().speedKn.size)
        assertEquals(18.0, s.sample(WindModel.BEST, hour(8))!!.kn, 1e-9)
        assertEquals(20.0 * 1.3, s.sample(WindModel.BEST, hour(10))!!.gustKn!!, 1e-9)
        assertEquals(200.0, s.sample(WindModel.BEST, hour(10))!!.dirDeg!!, 1e-9)
        assertNull("an hour that had already begun is not a forecast", s.sample(WindModel.BEST, hour(7)))
        assertNull(s.sample(WindModel.BEST, hour(8 + 48)))
        assertNull(s.sample(WindModel.GFS, hour(10)))
    }

    @Test fun aSnapshotTakenOnTheHourStartsAtThatHour() {
        val f = forecast(-24, 120, mapOf(WindModel.BEST to { h -> 10.0 + h }))
        assertEquals(hour(7), snapshotOf(f, hour(7))!!.startSec)
    }

    @Test fun thereIsNoSnapshotOfAForecastThatHasRunOut() {
        val f = forecast(-24, 48, mapOf(WindModel.BEST to { _ -> 10.0 }))
        assertNull(snapshotOf(f, hour(30)))
    }

    @Test fun theFirstDownloadOfADayIsKept() {
        val fresh = snap(hour(7) + 300)
        val k = keepForecasts(null, null, fresh, offset)
        assertSame(fresh, k.first)
        assertNull(k.prev)
    }

    @Test fun laterDownloadsTheSameDayDoNotReplaceIt() {
        val morning = snap(hour(7) + 300)
        val kept = KeptForecasts(first = morning)
        assertSame(kept, keepForecasts(kept, morning, snap(hour(13)), offset))
    }

    @Test fun onANewDayTheLastDownloadOfTheDayBeforeBecomesThePreviousOne() {
        val yesterdayMorning = snap(hour(7 - 24))
        val yesterdayEvening = snap(hour(21 - 24) + 2400)
        val fresh = snap(hour(6) + 600)
        val k = keepForecasts(KeptForecasts(first = yesterdayMorning), yesterdayEvening, fresh, offset)
        assertSame(fresh, k.first)
        assertSame(yesterdayEvening, k.prev)
    }

    @Test fun aDownloadFromDaysAgoIsNotKeptAsThePreviousOne() {
        val old = snap(hour(9 - 72))
        assertNull(keepForecasts(KeptForecasts(first = old), old, snap(hour(6)), offset).prev)
    }

    // ---- The forecast line ----------------------------------------------------------------------

    @Test fun withNothingKeptPassedHoursAreTheModelsCurrentValues() {
        val now = hour(15) + 1800
        val line = forecastLine(latest(), null, WindModel.BEST, hour(0), hour(24), now)
        assertEquals(25, line.size)
        assertTrue(line.filter { it.sample.epochSec <= now }.all { it.kind == ForecastKind.MODEL_NOW })
        assertTrue(line.filter { it.sample.epochSec > now }.all { it.kind == ForecastKind.LATEST })
        assertEquals(16, line.count { it.kind == ForecastKind.MODEL_NOW })
    }

    @Test fun passedHoursUseTheForecastAsItStoodBeforeThem() {
        val now = hour(15) + 1800
        val prev = snap(hour(21 - 24) + 2400, kn = 8.0)   // 21:40 last night said 8
        val first = snap(hour(7) + 300, kn = 20.0)        // 07:05 this morning said 20
        val line = forecastLine(latest(12.0), KeptForecasts(first, prev), WindModel.BEST, hour(0), hour(24), now)
        fun at(h: Int) = line.first { it.sample.epochSec == hour(h) }
        assertEquals(ForecastKind.EARLIER, at(3).kind)
        assertEquals(8.0, at(3).sample.kn, 1e-9)
        assertEquals(prev.takenSec, at(3).takenSec)
        assertEquals("07:00 had begun when the morning download was made", 8.0, at(7).sample.kn, 1e-9)
        assertEquals(20.0, at(8).sample.kn, 1e-9)
        assertEquals(first.takenSec, at(8).takenSec)
        assertEquals(20.0, at(15).sample.kn, 1e-9)
        assertEquals(ForecastKind.LATEST, at(16).kind)
        assertEquals(12.0, at(16).sample.kn, 1e-9)
        assertNull(at(16).takenSec)
    }

    @Test fun aModelThatWasNotKeptFallsBackToItsCurrentValues() {
        val line = forecastLine(latest(), KeptForecasts(first = snap(hour(7))), WindModel.GFS, hour(0), hour(24), hour(15))
        assertEquals(ForecastKind.MODEL_NOW, line.first { it.sample.epochSec == hour(10) }.kind)
    }

    @Test fun aForecastMadeTheDayBeforeFillsHoursWithNothingKept() {
        val dayBefore = mapOf(hour(3) to WindSample(hour(3), 5.0, null, 90.0))
        val line = forecastLine(latest(), KeptForecasts(first = snap(hour(7))), WindModel.BEST, hour(0), hour(24), hour(15), dayBefore)
        val p = line.first { it.sample.epochSec == hour(3) }
        assertEquals(ForecastKind.EARLIER, p.kind)
        assertEquals(5.0, p.sample.kn, 1e-9)
        assertNull(p.takenSec)
        assertEquals(ForecastKind.MODEL_NOW, line.first { it.sample.epochSec == hour(4) }.kind)
    }

    // ---- Reading a value off the chart ----------------------------------------------------------

    private val reports = listOf(WindSample(hour(14) - 600, 17.0, 22.0, 210.0), WindSample(hour(14) + 1200, 18.0, 23.0, 215.0))

    @Test fun readoutPairsTheForecastHourWithTheNearestReport() {
        val line = forecastLine(latest(12.0), null, WindModel.BEST, hour(0), hour(24), hour(15))
        val r = readoutAt(line, reports, hour(14) + 500)!!
        assertEquals(hour(14), r.timeSec)
        assertEquals(17.0, r.actual!!.kn, 1e-9)
        assertEquals(12.0, r.forecast!!.sample.kn, 1e-9)
    }

    @Test fun readoutHasNoMeasurementWhereTheStationDidNotReport() {
        val line = forecastLine(latest(12.0), null, WindModel.BEST, hour(0), hour(24), hour(15))
        val r = readoutAt(line, reports, hour(18))!!
        assertNull(r.actual)
        assertNotNull(r.forecast)
    }

    @Test fun readoutOfAnEmptyChartIsNull() {
        assertNull(readoutAt(emptyList(), emptyList(), hour(3)))
    }

    private val morningPoint = ForecastPoint(WindSample(hour(14), 15.6, 21.0, 225.0), ForecastKind.EARLIER, hour(7) + 300)
    private val report = WindSample(hour(14) - 600, 17.4, 22.0, 210.0)

    @Test fun readoutInWordsSaysWhenTheForecastWasMade() {
        val (time, text) = readoutWords(Readout(hour(14), report, morningPoint), "kn", offset)
        assertEquals("Sat 14:00", time)
        assertEquals("Measured 17 kn SSW, gusts 22 · Forecast was 16 kn SW, as of 07:05", text)
    }

    @Test fun readoutNamesTheDayWhenTheForecastWasMadeOnAnotherDay() {
        val p = ForecastPoint(WindSample(hour(3), 8.0, 12.0, 90.0), ForecastKind.EARLIER, hour(21 - 24) + 2400)
        assertEquals("Forecast was 8 kn E, as of Fri 21:40", readoutWords(Readout(hour(3), null, p), "kn", offset).second)
    }

    @Test fun readoutOfAnHourToComeIsThePlainForecastWithGusts() {
        val p = ForecastPoint(WindSample(hour(17), 19.5, 26.2, 200.0), ForecastKind.LATEST)
        assertEquals("Forecast 20 kn SSW, gusts 26", readoutWords(Readout(hour(17), null, p), "kn", offset).second)
    }

    @Test fun readoutSaysWhenOnlyTheModelsCurrentValuesAreHeld() {
        val p = ForecastPoint(WindSample(hour(9), 11.0, 15.0, 180.0), ForecastKind.MODEL_NOW)
        assertEquals("Measured 17 kn SSW, gusts 22 · Model now says 11 kn S (no earlier forecast was kept)", readoutWords(Readout(hour(9), report, p), "kn", offset).second)
    }

    @Test fun readoutOfADayBeforeForecastSaysSo() {
        val p = ForecastPoint(WindSample(hour(3), 5.0, null, 90.0), ForecastKind.EARLIER)
        assertEquals("Forecast a day earlier was 5 kn E", readoutWords(Readout(hour(3), null, p), "kn", offset).second)
    }

    @Test fun readoutUsesTheDisplayUnitAndLeavesOutAMissingDirection() {
        val calm = WindSample(hour(14), 0.0, null, null)
        assertEquals("Measured 0 km/h · Forecast was 29 km/h SW, as of 07:05", readoutWords(Readout(hour(14), calm, morningPoint), "km/h", offset).second)
    }

    @Test fun theStoreKeepsTheDaysFirstForecastThroughLaterDownloadsAndRestarts() {
        val dir = java.nio.file.Files.createTempDirectory("kite").toFile()
        val store = Store(dir)
        fun download(atSec: Long, kn: Double, fromHour: Int = -24) =
            SpotConditions(forecast(fromHour, 120, mapOf(WindModel.BEST to { _ -> kn })), null, atSec * 1000, overWater = true)
        val morning = download(hour(7) + 300, 20.0)
        val noon = download(hour(12), 12.0)
        store.keepDownload("s1", null, morning)
        val kept = store.keepDownload("s1", morning, noon)!!
        assertEquals(hour(7) + 300, kept.first!!.takenSec)
        assertEquals(20.0, Store(dir).loadKept("s1")!!.first!!.sample(WindModel.BEST, hour(14))!!.kn, 1e-9)
        // The next morning, yesterday's last download becomes the previous one.
        val next = store.keepDownload("s1", noon, download(hour(30) + 60, 9.0, fromHour = 0))!!
        assertEquals(hour(30) + 60, next.first!!.takenSec)
        assertEquals(hour(12), next.prev!!.takenSec)
        assertEquals(12.0, next.prev!!.sample(WindModel.BEST, hour(26))!!.kn, 1e-9)
        store.dropKept("s1")
        assertNull(store.loadKept("s1"))
    }

    private fun brief(atSec: Long, fromHour: Int = 0): com.darcooper.kite.data.Brief {
        val f = forecast(fromHour, 72, mapOf(WindModel.BEST to { h -> h.toDouble() }))
        val m = f.models.single()
        return com.darcooper.kite.data.Brief(f.times, offset, m.speedKn, m.gustKn, m.dirDeg, List(72) { 1 }, List(72) { 0 }, fetchedAtMs = atSec * 1000)
    }

    @Test fun aBackgroundOutlookIsKeptBesideTheDownloads() {
        val store = Store(java.nio.file.Files.createTempDirectory("kite").toFile())
        val kept = store.keepBrief("s2", brief(hour(1) + 120))!!
        assertNull(kept.first)
        assertEquals(10.0, kept.early!!.sample(WindModel.BEST, hour(10))!!.kn, 1e-9)
        assertNull(kept.early!!.sample(WindModel.BEST, hour(1)))
        assertEquals(hour(1) + 120, store.loadKept("s2")!!.early!!.takenSec)
    }

    @Test fun onlyTheFirstOutlookOfADayIsKept() {
        val store = Store(java.nio.file.Files.createTempDirectory("kite").toFile())
        store.keepBrief("s2", brief(hour(1) + 120))
        assertEquals(hour(1) + 120, store.keepBrief("s2", brief(hour(4)))!!.early!!.takenSec)
    }

    @Test fun anOutlookAfterTheDaysFirstDownloadAddsNothing() {
        val first = snap(hour(7) + 300)
        val kept = KeptForecasts(first = first)
        assertSame(kept, keepOutlook(kept, snap(hour(9)), offset))
    }

    @Test fun aNewDaysOutlookReplacesYesterdaysAndLeavesTheDownloadsAlone() {
        val yesterdayFirst = snap(hour(7 - 24))
        val kept = KeptForecasts(first = yesterdayFirst, early = snap(hour(1 - 24)))
        val outlook = snap(hour(1) + 120)
        val k = keepOutlook(kept, outlook, offset)
        assertSame(outlook, k.early)
        assertSame(yesterdayFirst, k.first)
    }

    @Test fun theDaysFirstDownloadKeepsTodaysOutlookAndDropsAnOlderOne() {
        val outlook = snap(hour(1) + 120)
        val fresh = snap(hour(16))
        assertSame(outlook, keepForecasts(KeptForecasts(first = snap(hour(7 - 24)), early = outlook), null, fresh, offset).early)
        assertNull(keepForecasts(KeptForecasts(first = snap(hour(7 - 24)), early = snap(hour(1 - 24))), null, fresh, offset).early)
    }

    @Test fun theLineUsesTheEarlyOutlookForTheHoursBeforeTheFirstDownload() {
        val now = hour(18) + 600
        val early = snap(hour(1) + 120, kn = 14.0)   // background outlook at 01:02
        val first = snap(hour(16), kn = 20.0)        // first full download at 16:00
        val prev = snap(hour(20 - 24), kn = 8.0)     // last night at 20:00
        val line = forecastLine(latest(12.0), KeptForecasts(first, prev, early), WindModel.BEST, hour(0), hour(24), now)
        fun at(h: Int) = line.first { it.sample.epochSec == hour(h) }
        assertEquals("01:00 had begun when the outlook was taken", 8.0, at(1).sample.kn, 1e-9)
        assertEquals(14.0, at(2).sample.kn, 1e-9)
        assertEquals(early.takenSec, at(10).takenSec)
        assertEquals("the day's earliest forecast is the one shown", 14.0, at(17).sample.kn, 1e-9)
    }

    @Test fun aModelTheOutlookLacksUsesTheDownloads() {
        val full = ForecastSnapshot(hour(16), hour(16), listOf(
            ModelSeries(WindModel.BEST, List(48) { 20.0 }, List(48) { 25.0 }, List(48) { 200.0 }),
            ModelSeries(WindModel.GFS, List(48) { 22.0 }, List(48) { 27.0 }, List(48) { 200.0 }),
        ))
        val line = forecastLine(latest(12.0), KeptForecasts(first = full, early = snap(hour(1) + 120, kn = 14.0)), WindModel.GFS, hour(0), hour(24), hour(18) + 600)
        fun at(h: Int) = line.first { it.sample.epochSec == hour(h) }
        assertEquals(ForecastKind.MODEL_NOW, at(10).kind)
        assertEquals(22.0, at(17).sample.kn, 1e-9)
    }

    // ---- The sentence under the chart ----------------------------------------------------------

    private val stationAll16 = (0..15).map { WindSample(hour(it), 16.0, null, 200.0) }

    @Test fun theSummaryComparesOnlyWithForecastsMadeBeforeTheHour() {
        val now = hour(15) + 1800
        val first = snap(hour(7) + 300, kn = 20.0)
        val line = forecastLine(latest(12.0), KeptForecasts(first = first), WindModel.BEST, hour(0), hour(24), now)
        val s = lineSummary(line, stationAll16, hour(0), now)!!
        assertTrue(s.honest)
        assertEquals("08:00 to 15:00 are the hours the morning forecast covers", 8, s.hours)
        assertEquals(16.0, s.actualKn, 1e-9)
        assertEquals(20.0, s.forecastKn, 1e-9)
        assertEquals(listOf(first.takenSec), s.takenSecs)
        assertFalse(s.dayBefore)
    }

    @Test fun withNoEarlierForecastTheSummaryIsMarkedAsNotATest() {
        val now = hour(15) + 1800
        val line = forecastLine(latest(12.0), null, WindModel.BEST, hour(0), hour(24), now)
        val s = lineSummary(line, stationAll16, hour(0), now)!!
        assertFalse(s.honest)
        assertEquals(16, s.hours)
        assertEquals(12.0, s.forecastKn, 1e-9)
        assertTrue(s.takenSecs.isEmpty())
    }

    @Test fun theSummaryListsEveryForecastItDrewOn() {
        val now = hour(15) + 1800
        val prev = snap(hour(21 - 24) + 2400, kn = 8.0)
        val first = snap(hour(7) + 300, kn = 20.0)
        val line = forecastLine(latest(12.0), KeptForecasts(first, prev), WindModel.BEST, hour(0), hour(24), now)
        val s = lineSummary(line, stationAll16, hour(0), now)!!
        assertEquals(16, s.hours)
        assertEquals(listOf(prev.takenSec, first.takenSec), s.takenSecs)
        assertEquals((8 * 8.0 + 8 * 20.0) / 16, s.forecastKn, 1e-9)
    }

    @Test fun aForecastFromADayEarlierCountsAsMadeBeforehand() {
        val now = hour(4) + 1800
        val dayBefore = (0..4).associate { hour(it) to WindSample(hour(it), 5.0, null, 90.0) }
        val line = forecastLine(latest(12.0), null, WindModel.BEST, hour(0), hour(24), now, dayBefore)
        val s = lineSummary(line, stationAll16, hour(0), now)!!
        assertTrue(s.honest)
        assertTrue(s.dayBefore)
        assertTrue(s.takenSecs.isEmpty())
        assertEquals(5.0, s.forecastKn, 1e-9)
    }

    @Test fun thereIsNoSummaryUntilTwoHoursHaveBothAForecastAndAReport() {
        val line = forecastLine(latest(12.0), null, WindModel.BEST, hour(0), hour(24), hour(15))
        assertNull(lineSummary(line, listOf(WindSample(hour(3), 9.0, null, null)), hour(0), hour(15)))
        assertNull(lineSummary(line, emptyList(), hour(0), hour(15)))
    }

    @Test fun summaryInWordsSaysWhenTheForecastWasMade() {
        val s = LineSummary(8, 16.0, 20.0, honest = true, takenSecs = listOf(hour(7) + 300), dayBefore = false)
        assertEquals(
            "So far today (8 h) the station averaged 16.0 kn against a forecast of 20.0 made beforehand (as of 07:05), 4.0 below it.",
            summaryWords(s, "kn", offset, hour(0)),
        )
    }

    @Test fun summaryInWordsNamesTheDayOfLastNightsForecast() {
        val s = LineSummary(15, 16.0, 15.6, honest = true, takenSecs = listOf(hour(21 - 24) + 2400, hour(7) + 300), dayBefore = false)
        assertEquals(
            "So far today (15 h) the station averaged 16.0 kn against a forecast of 15.6 made beforehand (as of Fri 21:40 and 07:05), about the same.",
            summaryWords(s, "kn", offset, hour(0)),
        )
    }

    @Test fun summaryInWordsOfADayEarlierForecast() {
        val s = LineSummary(5, 16.0, 5.0, honest = true, takenSecs = emptyList(), dayBefore = true)
        assertEquals(
            "So far today (5 h) the station averaged 16.0 kn against a forecast of 5.0 made a day earlier, 11.0 above it.",
            summaryWords(s, "kn", offset, hour(0)),
        )
    }

    @Test fun summaryInWordsSaysPlainlyWhenItIsNotATestOfTheForecast() {
        val s = LineSummary(16, 16.0, 12.0, honest = false, takenSecs = emptyList(), dayBefore = false)
        assertEquals(
            "So far today (16 h) the station averaged 29.6 km/h against 22.2 from the model as it stands now. " +
                "That is not a test of the forecast: no forecast made before these hours is kept on this phone yet, and a model's past values are updated after the fact. " +
                "Each day's first forecast for this spot is kept from now on.",
            summaryWords(s, "km/h", offset, hour(0)),
        )
    }

    @Test fun hourEpochsReadTheForecastsLocalTimes() {
        val f = forecast(0, 3, mapOf(WindModel.BEST to { _ -> 10.0 }))
        assertEquals(listOf(hour(0), hour(1), hour(2)), hourEpochs(f.times, offset))
        assertEquals(listOf(null), hourEpochs(listOf("not a time"), offset))
    }

    // ---- Night shading, direction marks, axis ---------------------------------------------------

    @Test fun nightsAreMergedAndClippedToTheChart() {
        val hours = (-2..26).map { hour(it) to (if (Math.floorMod(it, 24) in 6..20) 1 else 0) }
        assertEquals(listOf(hour(0) to hour(5) + 1800, hour(20) + 1800 to hour(24)), nightSpans(hours, hour(0), hour(24)))
    }

    @Test fun hoursWithoutADaylightFlagAreNotShaded() {
        assertTrue(nightSpans((0..24).map { hour(it) to null }, hour(0), hour(24)).isEmpty())
    }

    @Test fun directionMarksAreMeasuredBeforeNowAndForecastAfter() {
        val now = hour(15) + 1800
        val line = forecastLine(latest(), null, WindModel.BEST, hour(0), hour(24), now)
        val actual = (0..15 * 6).map { WindSample(hour(0) + it * 600L, 15.0, null, 240.0) }
        val marks = directionMarks(line, actual, hour(0), hour(24), now, offset)
        assertEquals((1..23 step 2).map { hour(it) }, marks.map { it.timeSec })
        assertTrue(marks.filter { it.timeSec <= now }.all { it.measured && it.dirDeg == 240.0 })
        assertTrue(marks.filter { it.timeSec > now }.all { !it.measured && it.dirDeg == 180.0 })
    }

    @Test fun aPassedHourWithoutAMeasuredDirectionShowsTheForecastDirection() {
        val line = forecastLine(latest(), null, WindModel.BEST, hour(0), hour(24), hour(15))
        val marks = directionMarks(line, emptyList(), hour(0), hour(24), hour(15), offset)
        assertEquals(12, marks.size)
        assertTrue(marks.none { it.measured })
    }

    @Test fun longerChartsCarryFewerMarks() {
        val line = forecastLine(latest(hours = 130), null, WindModel.BEST, hour(0), hour(120), hour(15))
        val three = directionMarks(line, emptyList(), hour(0), hour(72), hour(15), offset)
        assertEquals(listOf(3, 9, 15, 21, 27, 33, 39, 45, 51, 57, 63, 69).map { hour(it) }, three.map { it.timeSec })
        val five = directionMarks(line, emptyList(), hour(0), hour(120), hour(15), offset)
        assertEquals(listOf(6, 18, 30, 42, 54, 66, 78, 90, 102, 114).map { hour(it) }, five.map { it.timeSec })
    }

    @Test fun theAxisFitsTheUnit() {
        assertEquals(10.0, axisStep("kn"), 0.0)
        assertEquals(20.0, axisStep("km/h"), 0.0)
        assertEquals(5.0, axisStep("m/s"), 0.0)
        assertEquals(10.0, axisStep("mph"), 0.0)
        assertEquals(30.0, axisTop(24.0, "kn"), 0.0)
        assertEquals("a value on a grid line still gets room above it", 40.0, axisTop(30.0, "kn"), 0.0)
        assertEquals("never a cramped axis: at least two steps", 20.0, axisTop(3.0, "kn"), 0.0)
        assertEquals(60.0, axisTop(45.0, "km/h"), 0.0)
        assertEquals(15.0, axisTop(12.0, "m/s"), 0.0)
    }
}
