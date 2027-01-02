import { test, expect } from '@playwright/test';

const KEY = 'app.clock.settings.v1';
const timer = (id, over = {}) => ({
  id, label: id, inputMode: 'duration', hours: 0, minutes: 5, seconds: 0,
  targetDatetime: '', displayPosition: 'bottom', showSeconds: true,
  alarmSound: 'none', ...over,
});
const later = (minutes) => new Date(Date.now() + minutes * 60_000).toISOString();
const until = (id, minutes, over) =>
  timer(id, { inputMode: 'datetime', targetDatetime: later(minutes), ...over });

async function open(page, timers, over = {}) {
  await page.route('https://fonts.googleapis.com/**', (route) => route.abort());
  await page.addInitScript(
    ([key, settings]) => {
      if (!localStorage.getItem(key)) localStorage.setItem(key, JSON.stringify(settings));
    },
    [KEY, { autoHideControls: false, animationMode: 'none', timerScreenTransition: 'none', timers, ...over }]
  );
  await page.goto('/');
  await expect(page.locator('.clock-svg')).toHaveCount(1);
}
const shown = (page, id) => page.locator(`[data-timer-page="${id}"] .clock-svg`);
const onClock = (page) => expect(page.locator('[data-timer-page] .clock-svg')).toHaveCount(0);
async function swipe(page, dx, dy = 0) {
  const { width, height } = page.viewportSize();
  const x = width / 2, y = height / 2;
  await page.mouse.move(x, y);
  await page.mouse.down();
  await page.mouse.move(x + dx / 2, y + dy / 2, { steps: 4 });
  await page.mouse.move(x + dx, y + dy, { steps: 4 });
  await page.mouse.up();
}

test('swiping left opens the running timer with its name, right goes back', async ({ page }) => {
  await open(page, [until('Tea', 10)], { timerScreenTransition: 'slide' });
  await swipe(page, -400);
  await expect(shown(page, 'Tea')).toHaveAttribute('aria-label', /^09:\d\d Tea$/);
  const box = await shown(page, 'Tea').locator('[data-clock-ink]').evaluate((ink) => ink.getBoundingClientRect().width);
  expect(box).toBeGreaterThan(page.viewportSize().width * 0.6);
  await swipe(page, 400);
  await onClock(page);
  // Nothing before the clock.
  await swipe(page, 400);
  await onClock(page);
});

test('a short drag springs back and the swipe follows a turned clock', async ({ page }) => {
  await open(page, [until('Tea', 10)], { orientation: 'rotate90' });
  await swipe(page, -400);
  await onClock(page);
  await swipe(page, 0, -300);
  await expect(shown(page, 'Tea')).toBeVisible();
});

test('arrow keys and dots turn pages; idle timers have none', async ({ page }) => {
  await open(page, [until('Tea', 10), timer('Idle'), until('Eggs', 4)]);
  await page.keyboard.press('ArrowRight');
  await expect(shown(page, 'Tea')).toBeVisible();
  await page.keyboard.press('ArrowRight');
  await expect(shown(page, 'Eggs')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Show Idle' })).toHaveCount(0);
  await page.getByRole('button', { name: 'Show clock' }).click();
  await onClock(page);
});

test('"ends first" keeps one page', async ({ page }) => {
  await open(page, [until('Tea', 10), until('Eggs', 4)], { timerScreenWhich: 'next' });
  await expect(page.locator('.timer-nav-dots button')).toHaveCount(2);
  await page.keyboard.press('ArrowRight');
  await expect(shown(page, 'Eggs')).toBeVisible();
});

test('pauses, resumes and resets from the page; a reset timer goes back to the clock', async ({ page }) => {
  await open(page, [timer('Tea')]);
  await expect(page.locator('.timer-nav')).toHaveCount(0);
  await page.getByRole('button', { name: 'Timers', exact: true }).click();
  await page.getByRole('button', { name: 'Start' }).click();
  await page.keyboard.press('Escape');
  await page.keyboard.press('ArrowRight');
  await expect(shown(page, 'Tea')).toHaveAttribute('aria-label', /^04:5\d/);
  await page.getByRole('button', { name: 'Pause' }).click();
  await expect(page.getByRole('button', { name: 'Resume' })).toBeVisible();
  await expect(shown(page, 'Tea')).toBeVisible();
  await page.getByRole('button', { name: 'Reset' }).click();
  await onClock(page);
  await expect(page.locator('.timer-nav')).toHaveCount(0);
});

test('a finished timer hands the screen back to the clock', async ({ page }) => {
  await open(page, [until('Tea', 0.08), until('Eggs', 10)]);
  await page.keyboard.press('ArrowRight');
  await expect(shown(page, 'Tea')).toBeVisible();
  await expect(page.locator('.timer-nav-dots button')).toHaveCount(2, { timeout: 10_000 });
  await onClock(page);
});

test('auto-scroll takes turns, and waits while a panel is open', async ({ page }) => {
  await open(page, [until('Tea', 10)], {
    timerCarousel: true, timerCarouselClockSeconds: 2, timerCarouselTimerSeconds: 2,
  });
  await expect(shown(page, 'Tea')).toBeVisible({ timeout: 4000 });
  await expect(page.locator('[data-timer-page] .clock-svg')).toHaveCount(0, { timeout: 4000 });
  await expect(shown(page, 'Tea')).toBeVisible({ timeout: 4000 });
  await page.getByRole('button', { name: 'Timers', exact: true }).click();
  await page.waitForTimeout(3000);
  await expect(shown(page, 'Tea')).toHaveCount(1);
});

test('the look follows its settings and survives a reload', async ({ page }) => {
  await open(page, [until('Tea', 10)]);
  await page.keyboard.press('ArrowRight');
  await page.getByRole('button', { name: 'Timers', exact: true }).click();
  await page.getByRole('radio', { name: 'Full screen' }).click();
  await page.getByRole('switch', { name: 'Hide empty hours' }).click();
  await page.getByRole('switch', { name: 'Show the time of day' }).click();
  await expect(shown(page, 'Tea')).toHaveAttribute('aria-label', /^00:09:\d\d Tea \d\d:\d\d$/);
  await page.getByRole('switch', { name: 'Show the name' }).click();
  await expect(shown(page, 'Tea')).toHaveAttribute('aria-label', /^00:09:\d\d \d\d:\d\d$/);
  await page.getByRole('switch', { name: 'Auto-scroll' }).click();
  await expect(page.getByRole('slider', { name: 'Each timer' })).toBeVisible();
  await page.waitForTimeout(700);
  await page.reload();
  const saved = await page.evaluate((key) => JSON.parse(localStorage.getItem(key)), KEY);
  expect(saved).toMatchObject({ timerCarousel: true, timerScreenTrimHours: false, timerScreenClock: true, timerScreenLabel: false });
});

test('can open by itself, hide timers from the clock, and be turned off', async ({ page }) => {
  await open(page, [timer('Tea')], { timerScreenAutoOpen: true, timerScreenHideOnClock: true });
  await expect(page.locator('.clock-svg')).toHaveAttribute('aria-label', /00:05:00/);
  await page.getByRole('button', { name: 'Timers', exact: true }).click();
  await page.getByRole('button', { name: 'Start' }).click();
  await expect(shown(page, 'Tea')).toHaveCount(1);
  await expect(page.locator('.stage-page').first().locator('.clock-svg')).toHaveAttribute('aria-label', /^\d\d:\d\d$/);
  await page.getByRole('radio', { name: 'Full screen' }).click();
  await page.getByRole('switch', { name: 'Full-screen timers' }).click();
  await onClock(page);
  await expect(page.locator('.timer-nav')).toHaveCount(0);
});

test('dragging a floating timer does not turn the page', async ({ page }) => {
  await open(page, [until('Tea', 10, {
    displayPosition: 'floating', floatX: 50, floatY: 50, floatScale: 1.5, floatRotation: 0, useClockFont: false,
  })]);
  const box = await page.locator('.cursor-grab').boundingBox();
  await page.mouse.move(box.x + box.width / 2, box.y + 12);
  await page.mouse.down();
  await page.mouse.move(box.x - 300, box.y + 12, { steps: 8 });
  await page.mouse.up();
  await onClock(page);
  expect((await page.locator('.cursor-grab').boundingBox()).x).toBeLessThan(box.x - 200);
});

test('a long name does not shrink the digits', async ({ page }) => {
  const width = () => page.locator('[data-timer-page]:not([aria-hidden]) [data-clock-ink]').evaluate((ink) => Number(ink.dataset.fitScale));
  await open(page, [until('Tea', 10), until('Long', 10, { label: 'The very long name of a timer for the oven' })]);
  await page.keyboard.press('ArrowRight');
  await expect(shown(page, 'Tea')).toBeVisible();
  const short = await width();
  await page.keyboard.press('ArrowRight');
  await expect(shown(page, 'Long')).toBeVisible();
  expect(await width()).toBeGreaterThan(short * 0.95);
});
