package dev.od.cusemit.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import kotlin.math.max

data class TimerState(val remainingMs: Long, val isRunning: Boolean, val isExpired: Boolean)

/** HH:MM:SS, or HH:MM when seconds are hidden. */
fun formatMs(ms: Long, showSeconds: Boolean = true): String {
    if (ms <= 0) return if (showSeconds) "00:00:00" else "00:00"
    val total = ms / 1000
    val base = "%02d:%02d".format(total / 3600, total % 3600 / 60)
    return if (showSeconds) base + ":%02d".format(total % 60) else base
}

/**
 * Countdown state for the timers in settings (the web app's useTimerArray).
 * Date-and-time timers always run towards their target; duration timers are
 * started, paused and reset by hand.
 */
object TimerEngine {
    val states = mutableStateMapOf<String, TimerState>()
    private val endAt = HashMap<String, Long>()
    private val fired = HashSet<String>()
    private var previous = emptyMap<String, TimerConfig>()

    /** Wall clock of the last tick, for anything that redraws with the timers. */
    var now by mutableLongStateOf(System.currentTimeMillis())
        private set

    private fun datetimeMs(config: TimerConfig): Long =
        parseTargetMillis(config.targetDatetime)?.let { max(0, it - System.currentTimeMillis()) } ?: 0

    private fun datetimeState(config: TimerConfig): TimerState {
        val ms = datetimeMs(config)
        return TimerState(ms, ms > 0, config.targetDatetime.isNotEmpty() && ms <= 0)
    }

    fun state(id: String): TimerState = states[id] ?: TimerState(0, false, false)

    /** Brings the states in line with settings after timers are added, removed or edited. */
    fun sync(configs: List<TimerConfig>) {
        val live = configs.map { it.id }.toSet()
        fired.retainAll(live)
        endAt.keys.retainAll(live)
        states.keys.retainAll(live)
        for (config in configs) {
            val before = previous[config.id]
            val durationChanged = before == null || before.inputMode != config.inputMode ||
                before.durationMs != config.durationMs
            if (config.inputMode == "datetime") {
                endAt.remove(config.id)
                states[config.id] = datetimeState(config)
            } else if (states[config.id] == null || durationChanged) {
                // Editing a timer prepares the entered duration at once; other
                // timers and cosmetic edits keep their progress.
                states[config.id] = TimerState(config.durationMs, false, false)
                endAt.remove(config.id)
            }
        }
        previous = configs.associateBy { it.id }
    }

    private fun config(id: String) = SettingsStore.settings.timers.firstOrNull { it.id == id }

    fun play(id: String) {
        val state = states[id] ?: return
        val config = config(id) ?: return
        if (state.isRunning || config.inputMode != "duration") return
        val ms = if (state.isExpired || state.remainingMs <= 0) config.durationMs else state.remainingMs
        if (ms <= 0) return
        fired.remove(id)
        endAt[id] = System.currentTimeMillis() + ms
        states[id] = TimerState(ms, true, false)
    }

    fun pause(id: String) {
        endAt.remove(id)
        states[id]?.let { states[id] = it.copy(isRunning = false) }
    }

    fun reset(id: String) {
        endAt.remove(id)
        fired.remove(id)
        val config = config(id) ?: return
        states[id] = TimerState(config.durationMs, false, false)
    }

    /** Puts a duration timer back exactly as an earlier [state] call captured it. */
    fun restore(id: String, snapshot: TimerState) {
        val config = config(id) ?: return
        if (config.inputMode != "duration") return
        if (snapshot.isRunning) endAt[id] = System.currentTimeMillis() + snapshot.remainingMs else endAt.remove(id)
        if (snapshot.isExpired) fired.add(id) else fired.remove(id)
        states[id] = snapshot
    }

    /** Ticks until cancelled; [onExpire] runs once when a timer first reaches zero. */
    suspend fun run(onExpire: (String) -> Unit) {
        while (true) {
            delay(200)
            now = System.currentTimeMillis()
            val expired = ArrayList<String>()
            for (config in SettingsStore.settings.timers) {
                val state = states[config.id] ?: continue
                if (config.inputMode == "datetime" && config.targetDatetime.isNotEmpty()) {
                    val next = datetimeState(config)
                    if (next != state) states[config.id] = next
                    if (next.isExpired && fired.add(config.id)) expired += config.id
                } else if (state.isRunning) {
                    val end = endAt[config.id] ?: continue
                    val ms = max(0, end - now)
                    states[config.id] = TimerState(ms, ms > 0, ms <= 0)
                    if (ms <= 0) {
                        endAt.remove(config.id)
                        if (fired.add(config.id)) expired += config.id
                    }
                }
            }
            expired.forEach(onExpire)
        }
    }
}
