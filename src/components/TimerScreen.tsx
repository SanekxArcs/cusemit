import React from 'react';
import { Pause, Play, RotateCcw } from 'lucide-react';
import { Clock } from '@/components/Clock';
import { useClockTime } from '@/hooks/useClockTime';
import type { TimerControls } from '@/hooks/useTimerArray';
import type { DriftOffset } from '@/lib/amoledSaver';
import { CLOCK_PAGE, formatTimerScreen } from '@/lib/timerScreen';
import {
  useSettingsStore,
  type ClockSettings,
  type TimerConfig,
} from '@/store/settings';
import { Button, Range, Section, Segments, Toggle } from './ui/controls';

const EXPIRED_COLOR = '#f87171';

/** One timer across the whole screen, set like the clock. */
export function TimerPage({
  settings,
  timer,
  control,
  controlsVisible,
  driftOffset,
  reducedMotion,
  rotation,
}: {
  settings: ClockSettings;
  timer: TimerConfig;
  control: TimerControls;
  controlsVisible: boolean;
  driftOffset: DriftOffset;
  reducedMotion: boolean;
  rotation: React.CSSProperties;
}) {
  const time = useClockTime(settings.clockFormat, false);
  const label = timer.label.trim();
  const name = !settings.timerScreenLabel
    ? ''
    : label.length > 40
      ? label.slice(0, 39).trimEnd() + '…'
      : label;
  const clock =
    settings.timerScreenClock && time.main
      ? time.main + (time.ampm ? ' ' + time.ampm : '')
      : '';
  const nameOnTop = settings.timerScreenLabelPosition !== 'bottom';
  const top = nameOnTop ? name : clock;
  const bottom = nameOnTop ? clock : name;
  const total =
    (timer.hours * 3600 + timer.minutes * 60 + (timer.seconds ?? 0)) * 1000;
  const showSeconds = timer.showSeconds ?? true;
  return (
    <div className="timer-page" style={rotation}>
      <div className="timer-page-digits">
        <Clock
          time={formatTimerScreen(
            control.remainingMs,
            showSeconds,
            settings.timerScreenTrimHours
          )}
          clockMode={control.isExpired ? 'solid' : settings.clockMode}
          color={control.isExpired ? EXPIRED_COLOR : settings.clockColor}
          gradientStart={settings.clockGradientStart}
          gradientEnd={settings.clockGradientEnd}
          gradientAngle={settings.clockGradientAngle}
          showStroke={settings.showStroke}
          strokeWidth={settings.strokeWidth}
          strokeColor={settings.strokeColor}
          fontFamily={settings.customFontFamily || settings.fontFamily}
          fontWeight={settings.fontWeight}
          scale={1}
          autoFit
          edgePadding={settings.edgePadding}
          driftMargin={
            settings.enableAMOLEDSaver && settings.amoledSaverMode === 'drift'
              ? 3
              : 0
          }
          offsetX={0}
          offsetY={0}
          driftOffset={driftOffset}
          prefersReducedMotion={reducedMotion}
          refreshKey={time.revision}
          animationMode={settings.animationMode}
          topText={top}
          bottomText={bottom}
          showTopText={!!top}
          showBottomText={!!bottom}
          topTextSize={settings.timerScreenLabelSize}
          bottomTextSize={settings.timerScreenLabelSize}
          topTextColor={settings.topTextColor}
          bottomTextColor={settings.bottomTextColor}
          narrowLabels
          showSeconds={showSeconds}
          pulseColon={settings.pulseColon && control.isRunning}
          tabularNums={settings.tabularNums}
          tabularNumsFallback={settings.tabularNumsFallback}
        />
      </div>
      {settings.timerScreenProgress &&
        timer.inputMode === 'duration' &&
        total > 0 && (
          <div
            className="timer-page-progress"
            aria-hidden="true"
            style={{
              color:
                settings.clockMode === 'gradient'
                  ? settings.clockGradientStart
                  : settings.clockColor,
              opacity: controlsVisible ? 0 : 1,
              transform: `translate(${driftOffset.x}px, ${driftOffset.y}px)`,
            }}
          >
            <i
              style={{
                width: Math.min(100, (control.remainingMs / total) * 100) + '%',
              }}
            />
          </div>
        )}
    </div>
  );
}

/** Dots for the pages, with pause and reset for the timer on screen. */
export function TimerPageNav({
  pages,
  shown,
  timers,
  controls,
  visible,
  onGo,
}: {
  pages: string[];
  shown: string;
  timers: TimerConfig[];
  controls: Record<string, TimerControls>;
  visible: boolean;
  onGo: (id: string) => void;
}) {
  if (pages.length < 2) return null;
  const timer = timers.find((item) => item.id === shown);
  const control = timer && controls[timer.id];
  return (
    <nav
      className={'timer-nav' + (visible ? '' : ' timer-nav-hidden')}
      aria-label="Clock and timers"
      inert={!visible}
    >
      {timer?.inputMode === 'duration' && control && (
        <div className="timer-nav-actions">
          <Button
            variant="ghost"
            onClick={control.isRunning ? control.pause : control.play}
          >
            {control.isRunning ? <Pause size={15} /> : <Play size={15} />}{' '}
            {control.isRunning ? 'Pause' : 'Resume'}
          </Button>
          <Button variant="ghost" onClick={control.reset}>
            <RotateCcw size={15} /> Reset
          </Button>
        </div>
      )}
      <div className="timer-nav-dots">
        {pages.map((id) => (
          <button
            key={id}
            type="button"
            aria-label={
              id === CLOCK_PAGE
                ? 'Show clock'
                : 'Show ' +
                  (timers.find((item) => item.id === id)?.label || 'timer')
            }
            aria-current={id === shown ? 'page' : undefined}
            onClick={() => onGo(id)}
          />
        ))}
      </div>
    </nav>
  );
}

export function TimerScreenSettings() {
  const { settings: s, updateSetting: set } = useSettingsStore();
  return (
    <>
      <Section title="Full-screen timer">
        <Toggle
          label="Full-screen timers"
          description="Swipe left on the clock, or press the right arrow, to see a running timer across the whole screen."
          checked={s.timerScreen}
          onChange={(v) => set('timerScreen', v)}
        />
        {s.timerScreen && (
          <>
            <Segments
              label="Timers to show"
              value={s.timerScreenWhich}
              options={[
                { value: 'all', label: 'All active' },
                { value: 'next', label: 'Ends first' },
              ]}
              onChange={(v) => set('timerScreenWhich', v)}
            />
            <Toggle
              label="Open when a timer starts"
              description="Jumps to the new timer, also after a voice command."
              checked={s.timerScreenAutoOpen}
              onChange={(v) => set('timerScreenAutoOpen', v)}
            />
            <Toggle
              label="Hide these timers on the clock"
              description="Keeps the clock clean while a timer has a screen of its own."
              checked={s.timerScreenHideOnClock}
              onChange={(v) => set('timerScreenHideOnClock', v)}
            />
          </>
        )}
      </Section>
      {s.timerScreen && (
        <>
          <Section title="Auto-scroll">
            <Toggle
              label="Auto-scroll"
              description="Shows the clock and the timers in turn. Waits while a panel is open, an alarm rings or you are speaking."
              checked={s.timerCarousel}
              onChange={(v) => set('timerCarousel', v)}
            />
            {s.timerCarousel && (
              <>
                <Range
                  label="Clock"
                  value={s.timerCarouselClockSeconds}
                  min={2}
                  max={60}
                  step={1}
                  unit="s"
                  onChange={(v) => set('timerCarouselClockSeconds', v)}
                />
                <Range
                  label="Each timer"
                  value={s.timerCarouselTimerSeconds}
                  min={2}
                  max={60}
                  step={1}
                  unit="s"
                  onChange={(v) => set('timerCarouselTimerSeconds', v)}
                />
              </>
            )}
            <Segments
              label="Transition"
              value={s.timerScreenTransition}
              options={[
                { value: 'slide', label: 'Slide' },
                { value: 'fade', label: 'Fade' },
                { value: 'none', label: 'None' },
              ]}
              onChange={(v) => set('timerScreenTransition', v)}
            />
          </Section>
          <Section title="Look">
            <p className="setting-note">
              Font, color and digit animation come from the clock.
            </p>
            <Toggle
              label="Show the name"
              checked={s.timerScreenLabel}
              onChange={(v) => set('timerScreenLabel', v)}
            />
            {s.timerScreenLabel && (
              <Segments
                label="Name position"
                value={s.timerScreenLabelPosition}
                options={[
                  { value: 'top', label: 'Above' },
                  { value: 'bottom', label: 'Below' },
                ]}
                onChange={(v) => set('timerScreenLabelPosition', v)}
              />
            )}
            <Toggle
              label="Show the time of day"
              description="A small clock on the other side of the timer."
              checked={s.timerScreenClock}
              onChange={(v) => set('timerScreenClock', v)}
            />
            {(s.timerScreenLabel || s.timerScreenClock) && (
              <Range
                label="Text size"
                value={s.timerScreenLabelSize}
                min={10}
                max={60}
                step={1}
                onChange={(v) => set('timerScreenLabelSize', v)}
              />
            )}
            <Toggle
              label="Progress bar"
              description="For timers with a duration."
              checked={s.timerScreenProgress}
              onChange={(v) => set('timerScreenProgress', v)}
            />
            <Toggle
              label="Hide empty hours"
              description="04:59 instead of 00:04:59, so the digits are larger."
              checked={s.timerScreenTrimHours}
              onChange={(v) => set('timerScreenTrimHours', v)}
            />
          </Section>
        </>
      )}
    </>
  );
}
