package dev.od.cusemit.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import dev.od.cusemit.data.CLOCK_PAGE
import dev.od.cusemit.data.ClockSettings
import dev.od.cusemit.data.SettingsStore
import dev.od.cusemit.data.TimerConfig
import dev.od.cusemit.data.TimerEngine
import dev.od.cusemit.data.formatTimerScreen
import dev.od.cusemit.data.timerPages
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

private const val FADE_MS = 260

/**
 * The clock with a full-screen page for each active timer beside it: swiped
 * through by hand, or in turns by itself.
 */
@Composable
fun TimerPager(
    s: ClockSettings,
    ringing: Set<String>,
    paused: Boolean,
    lastTouch: Long,
    controlsVisible: Boolean,
    drift: Offset,
    driftMargin: Float,
    reducedMotion: Boolean,
    clock: @Composable (onPages: Set<String>) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val alarms by rememberUpdatedState(ringing)
    val pages by remember {
        derivedStateOf {
            val now = SettingsStore.settings
            if (now.timerScreen) timerPages(now.timers, now.timerScreenWhich, alarms, TimerEngine::state) else listOf(CLOCK_PAGE)
        }
    }
    val pager = rememberPagerState { pages.size }
    val veil = remember { Animatable(1f) }
    val transition = if (reducedMotion) "none" else s.timerScreenTransition
    var moving by remember { mutableStateOf<Job?>(null) }

    fun open(id: String) {
        // Outside the effects that ask for it: arriving restarts them, and that
        // must not cut the animation short.
        moving?.cancel()
        moving = scope.launch {
            val target = pages.indexOf(id).takeIf { it >= 0 } ?: return@launch
            try {
                when (transition) {
                    "slide" -> pager.animateScrollToPage(target, animationSpec = tween(650))
                    "fade" -> {
                        veil.animateTo(0f, tween(FADE_MS))
                        pager.scrollToPage(target)
                        veil.animateTo(1f, tween(FADE_MS))
                    }
                    else -> pager.scrollToPage(target)
                }
            } finally {
                veil.snapTo(1f)
            }
        }
    }

    // A timer that is over takes its page with it; go home rather than to its neighbour.
    var current by remember { mutableStateOf(CLOCK_PAGE) }
    LaunchedEffect(pages) {
        if (current !in pages) {
            current = CLOCK_PAGE
            pager.scrollToPage(0)
        } else pages.indexOf(current).let { if (it != pager.currentPage && !pager.isScrollInProgress) pager.scrollToPage(it) }
    }
    LaunchedEffect(pager) { snapshotFlow { pager.settledPage }.collect { page -> pages.getOrNull(page)?.let { current = it } } }

    // Timers already running when the clock opens are not news.
    LaunchedEffect(Unit) {
        delay(600)
        var known: Set<String>? = null
        snapshotFlow { TimerEngine.states.filterValues { it.isRunning }.keys.toSet() }.collect { running ->
            val started = known?.let { running - it }?.lastOrNull()
            known = running
            if (started != null && SettingsStore.settings.timerScreenAutoOpen && started in pages) open(started)
        }
    }

    val turning = s.timerCarousel && !paused && ringing.isEmpty() && pages.size > 1
    LaunchedEffect(turning, pages, pager.settledPage, lastTouch, s.timerCarouselClockSeconds, s.timerCarouselTimerSeconds) {
        if (!turning) return@LaunchedEffect
        val page = pager.settledPage
        delay(((if (page == 0) s.timerCarouselClockSeconds else s.timerCarouselTimerSeconds) * 1000).toLong().coerceAtLeast(1000))
        open(pages[(page + 1) % pages.size])
    }

    Box(Modifier.fillMaxSize()) {
        HorizontalPager(
            pager, Modifier.fillMaxSize().graphicsLayer { alpha = veil.value },
            userScrollEnabled = pages.size > 1, key = { pages.getOrElse(it) { _ -> "gone-$it" } },
        ) { index ->
            Box(
                Modifier.fillMaxSize().graphicsLayer {
                    // Without a slide the pages stay put and only change places.
                    if (transition != "slide") {
                        val offset = (pager.currentPage - index) + pager.currentPageOffsetFraction
                        translationX = size.width * offset
                        alpha = if (transition == "fade") (1 - abs(offset)).coerceIn(0f, 1f) else if (abs(offset) < 0.5f) 1f else 0f
                    }
                },
            ) {
                val id = pages.getOrNull(index)
                if (id == CLOCK_PAGE) clock(pages.drop(1).toSet())
                else s.timers.firstOrNull { it.id == id }?.let { TimerPage(s, it, controlsVisible, drift, driftMargin, reducedMotion) }
            }
        }

        val dots by animateFloatAsState(if (controlsVisible && pages.size > 1) 1f else 0f, tween(300), label = "dots")
        if (dots > 0.01f) Row(
            Modifier.align(Alignment.BottomCenter).padding(bottom = 2.dp).graphicsLayer { alpha = dots },
        ) {
            pages.forEachIndexed { index, id ->
                Box(Modifier.size(20.dp).tap { open(id) }, contentAlignment = Alignment.Center) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(C.Foreground.copy(alpha = if (index == pager.currentPage) 0.95f else 0.35f)))
                }
            }
        }
    }
}

/** One timer across the whole screen, set like the clock. */
@Composable
private fun TimerPage(
    s: ClockSettings, timer: TimerConfig, controlsVisible: Boolean, drift: Offset, driftMargin: Float, reducedMotion: Boolean,
) {
    val state = TimerEngine.state(timer.id)
    val (time, ampm) = rememberClockTime(s.clockFormat == "12h", false)
    val name = if (s.timerScreenLabel) timer.label.trim().let { if (it.length > 40) it.take(39).trimEnd() + "…" else it } else ""
    val clock = if (s.timerScreenClock) time + (ampm?.let { " $it" } ?: "") else ""
    val nameOnTop = s.timerScreenLabelPosition != "bottom"
    val look = remember(s, timer.showSeconds, state.isExpired) {
        s.copy(
            topTextSize = s.timerScreenLabelSize, bottomTextSize = s.timerScreenLabelSize,
            showSeconds = timer.showSeconds, autoFit = true,
        ).let { if (state.isExpired) it.copy(clockMode = "solid", clockColor = "#f87171") else it }
    }
    Box(Modifier.fillMaxSize()) {
        ClockView(
            look, formatTimerScreen(state.remainingMs, timer.showSeconds, s.timerScreenTrimHours), null,
            topText = if (nameOnTop) name else clock, bottomText = if (nameOnTop) clock else name,
            // The same room above and below keeps the digits in the middle.
            modifier = Modifier.fillMaxSize().padding(vertical = 30.dp).graphicsLayer(),
            narrowLabels = true, drift = drift, driftMargin = driftMargin, reducedMotion = reducedMotion,
        )
        val controls by animateFloatAsState(if (controlsVisible) 1f else 0f, tween(300), label = "timerControls")
        if (s.timerScreenProgress && timer.inputMode == "duration" && timer.durationMs > 0) Box(
            Modifier
                .align(Alignment.BottomCenter).padding(bottom = 22.dp).fillMaxWidth(0.6f).height(4.dp)
                .graphicsLayer {
                    translationX = drift.x
                    translationY = drift.y
                    alpha = 1 - controls
                }
                .clip(CircleShape).background(parseCssColor(s.clockColor).copy(alpha = 0.18f)),
        ) {
            Box(
                Modifier.fillMaxHeight().fillMaxWidth((state.remainingMs.toFloat() / timer.durationMs).coerceIn(0f, 1f))
                    .background(parseCssColor(if (s.clockMode == "gradient") s.clockGradientStart else s.clockColor).copy(alpha = 0.8f)),
            )
        }
        if (timer.inputMode == "duration" && controls > 0.01f) Row(
            Modifier
                .align(Alignment.BottomCenter).padding(bottom = 24.dp).graphicsLayer { alpha = controls }
                .clip(RoundedCornerShape(12.dp)).background(C.Background.copy(alpha = 0.92f)).padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            UiButton(
                { if (state.isRunning) TimerEngine.pause(timer.id) else TimerEngine.play(timer.id) },
                kind = ButtonKind.Ghost, icon = if (state.isRunning) Lucide.Pause else Lucide.Play, label = if (state.isRunning) "Pause" else "Resume",
            )
            UiButton({ TimerEngine.reset(timer.id) }, kind = ButtonKind.Ghost, icon = Lucide.RotateCcw, label = "Reset")
        }
    }
}
