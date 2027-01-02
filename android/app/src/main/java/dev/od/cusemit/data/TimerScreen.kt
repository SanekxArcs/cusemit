package dev.od.cusemit.data

/** The first page of the full-screen view; every other page is a timer's id. */
const val CLOCK_PAGE = "clock"

/**
 * The pages to swipe through: the clock, then each timer that is counting or
 * paused midway, plus one that is [ringing] until its alarm is dismissed.
 */
fun timerPages(
    timers: List<TimerConfig>,
    which: String,
    ringing: Set<String>,
    state: (String) -> TimerState,
): List<String> {
    val active = timers.filter {
        val now = state(it.id)
        it.id in ringing || now.isRunning ||
            (it.inputMode == "duration" && !now.isExpired && now.remainingMs > 0 && now.remainingMs < it.durationMs)
    }
    val shown = if (which == "next")
        // What ends first; a paused timer only counts when nothing is running.
        listOfNotNull(active.minWithOrNull(compareBy({ it.id !in ringing && !state(it.id).isRunning }, { state(it.id).remainingMs })))
    else active
    return listOf(CLOCK_PAGE) + shown.map { it.id }
}

/** Without the leading hours once they are zero, so the digits can be larger. */
fun formatTimerScreen(ms: Long, showSeconds: Boolean, trimHours: Boolean): String {
    val full = formatMs(ms, showSeconds)
    return if (trimHours && showSeconds && full.startsWith("00:")) full.drop(3) else full
}
