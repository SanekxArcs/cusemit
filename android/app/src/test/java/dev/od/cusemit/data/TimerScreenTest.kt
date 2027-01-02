package dev.od.cusemit.data

import org.junit.Assert.assertEquals
import org.junit.Test

class TimerScreenTest {
    private val timers = listOf("idle", "running", "paused", "done", "date").map {
        TimerConfig(id = it, minutes = 5, inputMode = if (it == "date") "datetime" else "duration")
    }
    private val states = mapOf(
        "idle" to TimerState(300_000, false, false),
        "running" to TimerState(200_000, true, false),
        "paused" to TimerState(100_000, false, false),
        "done" to TimerState(0, false, true),
        "date" to TimerState(150_000, true, false),
    )

    private fun pages(which: String, ringing: Set<String> = emptySet(), from: List<TimerConfig> = timers) =
        timerPages(from, which, ringing) { states.getValue(it) }

    @Test
    fun showsTimersInProgress() {
        assertEquals(listOf(CLOCK_PAGE, "running", "paused", "date"), pages("all"))
        assertEquals(listOf(CLOCK_PAGE), pages("all", from = timers.filter { it.id == "idle" || it.id == "done" }))
    }

    @Test
    fun keepsARingingTimerUntilItIsDismissed() =
        assertEquals(listOf(CLOCK_PAGE, "running", "paused", "done", "date"), pages("all", setOf("done")))

    @Test
    fun nextPrefersWhatEndsFirst() {
        assertEquals(listOf(CLOCK_PAGE, "date"), pages("next"))
        assertEquals(listOf(CLOCK_PAGE, "paused"), pages("next", from = timers.filter { it.id == "paused" }))
        assertEquals(listOf(CLOCK_PAGE), pages("next", from = emptyList()))
    }

    @Test
    fun dropsEmptyHours() {
        assertEquals("04:09", formatTimerScreen(249_000, showSeconds = true, trimHours = true))
        assertEquals("00:04:09", formatTimerScreen(249_000, showSeconds = true, trimHours = false))
        assertEquals("01:04:09", formatTimerScreen(3_849_000, showSeconds = true, trimHours = true))
        // Without seconds, 04 on its own would say nothing.
        assertEquals("00:04", formatTimerScreen(249_000, showSeconds = false, trimHours = true))
        assertEquals("00:00", formatTimerScreen(0, showSeconds = true, trimHours = true))
    }
}
