import { test, expect } from '@playwright/test';
import { readFile } from 'node:fs/promises';
import ts from 'typescript';

const source = await readFile(new URL('../src/lib/silenceWatch.ts', import.meta.url), 'utf8');
const javascript = ts.transpileModule(source, {
  compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.ESNext },
}).outputText;
const { PauseDetector, QuietMeter } = await import(
  'data:text/javascript;base64,' + Buffer.from(javascript).toString('base64')
);
const feed = (target, level, seconds) => {
  let result;
  for (let i = 0; i < seconds * 10; i++) result = target.push(level, 100);
  return result;
};

test('a recording ends after the pause, also over background noise', () => {
  const detector = new PauseDetector(2000);
  expect(feed(detector, 0.3, 2)).toBe('recording');
  expect(feed(detector, 0.02, 1.9)).toBe('recording');
  expect(detector.push(0.02, 100)).toBe('ready');
});

test('a recording without speech ends after five seconds', () => {
  const detector = new PauseDetector(1000);
  expect(feed(detector, 0.001, 4.9)).toBe('recording');
  expect(detector.push(0.001, 100)).toBe('empty');
});

test('quiet adds up, speech restarts it and a knock does not', () => {
  const meter = new QuietMeter();
  expect(feed(meter, 0.001, 60)).toBe(60_000);
  meter.push(0.4, 100);
  expect(feed(meter, 0.001, 1)).toBe(61_100);
  expect(feed(meter, 0.1, 1)).toBe(0);
});

test('a fan becomes silence and a voice over it is still heard', () => {
  const meter = new QuietMeter();
  expect(feed(meter, 0.03, 300)).toBeGreaterThan(120_000);
  expect(feed(meter, 0.2, 1)).toBe(0);
});
