import React from 'react';
import type { ClockSettings } from '@/store/settings';
import type { TimerControls } from '@/hooks/useTimerArray';
import { CLOCK_PAGE, timerPages } from '@/lib/timerScreen';

const MOVE_MS = 650;
/** Share of the screen a drag has to cover, or its speed in px/ms, to turn the page. */
const TURN_SHARE = 0.18;
const TURN_SPEED = 0.5;
const DRAG_START_PX = 8;

/** Which way the next page lies on screen for a turned clock. */
const AXES: Record<ClockSettings['orientation'], [number, number]> = {
  default: [1, 0],
  rotate90: [0, 1],
  rotate180: [-1, 0],
  rotate270: [0, -1],
};

/**
 * The clock with a full-screen page for each active timer beside it: swiped
 * through by hand or with the arrow keys, or in turns by itself.
 */
export function useTimerPager({
  settings,
  controls,
  ringing,
  paused,
  reducedMotion,
}: {
  settings: ClockSettings;
  controls: Record<string, TimerControls>;
  ringing: ReadonlySet<string>;
  /** A panel is open or a command is being spoken: stay put. */
  paused: boolean;
  reducedMotion: boolean;
}) {
  const pages = settings.timerScreen
    ? timerPages(settings.timers, settings.timerScreenWhich, ringing, controls)
    : [CLOCK_PAGE];
  const pagesRef = React.useRef(pages);
  pagesRef.current = pages;
  const [current, setCurrent] = React.useState(CLOCK_PAGE);
  // The page on its way out stays drawn until the move is over.
  const [leaving, setLeaving] = React.useState<string | null>(null);
  const [drag, setDrag] = React.useState<number | null>(null);
  const [touches, setTouches] = React.useState(0);
  // A timer that is over takes its page with it; go home, not to its neighbour.
  const shown = pages.includes(current) ? current : CLOCK_PAGE;
  const index = pages.indexOf(shown);
  const shownRef = React.useRef(shown);
  shownRef.current = shown;
  const transition = reducedMotion ? 'none' : settings.timerScreenTransition;

  const go = React.useCallback((id: string) => {
    if (id === shownRef.current || !pagesRef.current.includes(id)) return;
    setLeaving(shownRef.current);
    setCurrent(id);
  }, []);
  const step = React.useCallback(
    (by: number) => {
      const list = pagesRef.current;
      const next = list[list.indexOf(shownRef.current) + by];
      if (next) go(next);
    },
    [go]
  );

  React.useEffect(() => {
    if (current !== shown) setCurrent(shown);
  }, [current, shown]);
  React.useEffect(() => {
    if (!leaving) return;
    const done = setTimeout(() => setLeaving(null), MOVE_MS + 50);
    return () => clearTimeout(done);
  }, [leaving, shown]);

  // Timers already running when the clock opens are not news.
  const running = settings.timers
    .filter((timer) => controls[timer.id]?.isRunning)
    .map((timer) => timer.id);
  const knownRef = React.useRef(running);
  const runningKey = running.join('|');
  React.useEffect(() => {
    const started = running.filter((id) => !knownRef.current.includes(id)).pop();
    knownRef.current = running;
    if (started && settings.timerScreenAutoOpen) go(started);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [runningKey, settings.timerScreenAutoOpen, go]);

  const turning =
    settings.timerCarousel &&
    !paused &&
    drag === null &&
    ringing.size === 0 &&
    pages.length > 1;
  const seconds =
    shown === CLOCK_PAGE
      ? settings.timerCarouselClockSeconds
      : settings.timerCarouselTimerSeconds;
  const pagesKey = pages.join('|');
  React.useEffect(() => {
    if (!turning) return;
    const timeout = setTimeout(
      () => {
        const list = pagesRef.current;
        go(list[(list.indexOf(shownRef.current) + 1) % list.length]);
      },
      Math.max(1, Number(seconds) || 5) * 1000
    );
    return () => clearTimeout(timeout);
  }, [turning, shown, seconds, pagesKey, touches, go]);

  React.useEffect(() => {
    if (paused || pages.length < 2) return;
    const onKey = (event: KeyboardEvent) => {
      if (event.altKey || event.ctrlKey || event.metaKey || event.shiftKey) return;
      if (event.key !== 'ArrowLeft' && event.key !== 'ArrowRight') return;
      if (
        event.target instanceof Element &&
        event.target.closest('input, textarea, select, [role="slider"], [role="dialog"]')
      )
        return;
      setTouches((count) => count + 1);
      step(event.key === 'ArrowRight' ? 1 : -1);
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [paused, pages.length, step]);

  const [ax, ay] = AXES[settings.orientation] ?? AXES.default;
  const gesture = React.useRef<{
    id: number; x: number; y: number; at: number; size: number; moving: boolean;
  } | null>(null);
  const along = (event: React.PointerEvent) =>
    (event.clientX - gesture.current!.x) * ax + (event.clientY - gesture.current!.y) * ay;
  const end = (event: React.PointerEvent, turn: boolean) => {
    const held = gesture.current;
    if (!held || held.id !== event.pointerId) return;
    if (held.moving && turn) {
      const moved = along(event);
      const speed = Math.abs(moved) / Math.max(1, event.timeStamp - held.at);
      if (Math.abs(moved) > held.size * TURN_SHARE || speed > TURN_SPEED)
        step(moved < 0 ? 1 : -1);
    }
    gesture.current = null;
    setDrag(null);
  };
  const swipe = {
    onPointerDown: (event: React.PointerEvent<HTMLElement>) => {
      // Floating clocks and timers are dragged themselves.
      if (
        pages.length < 2 || gesture.current || event.button !== 0 ||
        !(event.target as Element).matches('.clock-stage, .stage-page')
      )
        return;
      const box = event.currentTarget;
      gesture.current = {
        id: event.pointerId, x: event.clientX, y: event.clientY, at: event.timeStamp,
        size: (ax ? box.clientWidth : box.clientHeight) || 1, moving: false,
      };
      setTouches((count) => count + 1);
    },
    onPointerMove: (event: React.PointerEvent<HTMLElement>) => {
      const held = gesture.current;
      if (!held || held.id !== event.pointerId) return;
      const moved = along(event);
      if (!held.moving) {
        if (Math.abs(moved) < DRAG_START_PX) return;
        held.moving = true;
        event.currentTarget.setPointerCapture(event.pointerId);
      }
      const edge = moved > 0 ? index === 0 : index === pages.length - 1;
      setDrag((moved / held.size) * (edge ? 0.25 : 1));
    },
    onPointerUp: (event: React.PointerEvent<HTMLElement>) => end(event, true),
    onPointerCancel: (event: React.PointerEvent<HTMLElement>) => end(event, false),
  };

  const isDrawn = (id: string) =>
    id === shown ||
    (id === leaving && transition !== 'none') ||
    (drag !== null && Math.abs(pages.indexOf(id) - index) === 1);

  const pageStyle = (id: string): React.CSSProperties => {
    const offset =
      Math.max(-1, Math.min(1, pages.indexOf(id) - index)) + (drag ?? 0);
    const still = drag !== null || transition === 'none';
    const style: React.CSSProperties = {
      visibility: isDrawn(id) ? 'visible' : 'hidden',
      pointerEvents: id === shown ? undefined : 'none',
    };
    if (transition === 'slide') {
      style.transform = offset
        ? `translate(${offset * ax * 100}%, ${offset * ay * 100}%)`
        : 'none';
      style.transition = still ? 'none' : `transform ${MOVE_MS}ms cubic-bezier(0.22, 0.8, 0.3, 1)`;
    } else if (transition === 'fade') {
      style.opacity = Math.max(0, 1 - Math.abs(offset));
      style.transition = still ? 'none' : `opacity ${MOVE_MS}ms ease-in-out`;
    } else style.opacity = id === shown ? 1 : 0;
    return style;
  };

  return { pages, shown, go, isDrawn, pageStyle, swipe };
}
