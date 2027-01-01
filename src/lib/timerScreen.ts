import type { ClockSettings, TimerConfig } from '@/store/settings';
import { formatMs, type TimerState } from '@/hooks/useTimerArray';

/** The first page of the full-screen view; every other page is a timer's id. */
export const CLOCK_PAGE = 'clock';

/**
 * The pages to swipe through: the clock, then each timer that is counting or
 * paused midway, plus one that is ringing until its alarm is dismissed.
 */
export function timerPages(
  timers: TimerConfig[],
  which: ClockSettings['timerScreenWhich'],
  ringing: ReadonlySet<string>,
  states: Record<string, TimerState | undefined>
): string[] {
  const active = timers.filter((timer) => {
    const state = states[timer.id];
    if (!state) return false;
    const total =
      (timer.hours * 3600 + timer.minutes * 60 + (timer.seconds ?? 0)) * 1000;
    return (
      ringing.has(timer.id) ||
      state.isRunning ||
      (timer.inputMode === 'duration' &&
        !state.isExpired &&
        state.remainingMs > 0 &&
        state.remainingMs < total)
    );
  });
  if (which !== 'next') return [CLOCK_PAGE, ...active.map((timer) => timer.id)];
  // What ends first; a paused timer only counts when nothing is running.
  const rank = (timer: TimerConfig) =>
    ringing.has(timer.id) || states[timer.id]!.isRunning ? 0 : 1;
  const [first] = [...active].sort(
    (a, b) =>
      rank(a) - rank(b) ||
      states[a.id]!.remainingMs - states[b.id]!.remainingMs
  );
  return first ? [CLOCK_PAGE, first.id] : [CLOCK_PAGE];
}

/** Without the leading hours once they are zero, so the digits can be larger. */
export function formatTimerScreen(
  ms: number,
  showSeconds: boolean,
  trimHours: boolean
): string {
  const full = formatMs(ms, showSeconds);
  return trimHours && showSeconds && full.startsWith('00:')
    ? full.slice(3)
    : full;
}
