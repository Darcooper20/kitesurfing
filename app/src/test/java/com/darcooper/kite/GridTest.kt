package com.darcooper.kite

import com.darcooper.kite.ui.DayHead
import com.darcooper.kite.ui.columnsInView
import com.darcooper.kite.ui.dayHeads
import com.darcooper.kite.ui.forecastColumns
import com.darcooper.kite.ui.labelX
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime

/** The hourly table: only what is in view is drawn, and the date stays in view. */
class GridTest {
    private fun hours(from: String, n: Int) = LocalDateTime.parse(from).let { t -> (0 until n).map { t.plusHours(it.toLong()).toString().take(16) } }

    @Test fun `every day has its date over its own columns`() {
        // From Saturday 18:00: four columns of Saturday, sixteen of Sunday (06:00 to 21:00), and two of Monday.
        val times = hours("2026-12-05T18:00", 38)
        val cols = forecastColumns(times, 0)
        assertEquals(22, cols.size)
        assertEquals(listOf(DayHead(0, 3, "Sat 5 Dec"), DayHead(4, 19, "Sun 6 Dec"), DayHead(20, 21, "Mon")), dayHeads(times, cols))
        assertEquals(emptyList<DayHead>(), dayHeads(times, emptyList()))
    }

    @Test fun `only the columns in view are drawn, and those cut off at the edges`() {
        assertEquals(0..9, columnsInView(scroll = 0f, view = 1000f, w = 100f, count = 40))
        assertEquals("half a column at both ends", 2..12, columnsInView(250f, 1000f, 100f, 40))
        assertEquals("not past the last one", 30..39, columnsInView(3000f, 1000f, 100f, 40))
        assertEquals("fewer columns than fit", 0..3, columnsInView(0f, 1000f, 100f, 4))
        assertEquals("before its size is known", 0..39, columnsInView(0f, 0f, 100f, 40))
    }

    @Test fun `the date stays in view while its day is scrolled through`() {
        assertEquals("at its own start", 400f, labelX(left = 400f, right = 2000f, width = 150f, scroll = 0f), 0f)
        assertEquals("at the edge of the screen", 900f, labelX(400f, 2000f, 150f, 900f), 0f)
        assertEquals("pushed out by the next day", 1850f, labelX(400f, 2000f, 150f, 1950f), 0f)
        assertEquals("a day narrower than its name", 400f, labelX(400f, 500f, 150f, 450f), 0f)
    }
}
