/** Tells when someone has finished speaking, or never started. */
export class PauseDetector {
  private total = 0;
  private voiced = 0;
  private quiet = 0;
  private peak = 0;
  constructor(private silenceMs: number) {}
  push(level: number, ms: number): 'recording' | 'ready' | 'empty' {
    this.total += ms;
    this.peak = Math.max(this.peak, level);
    // Below a share of the loudest moment counts as a pause too, for noisy rooms.
    if (level >= Math.max(0.008, this.peak * 0.15)) {
      this.voiced += ms;
      this.quiet = 0;
    } else this.quiet += ms;
    if (this.voiced < 200) return this.total >= 5000 ? 'empty' : 'recording';
    return this.quiet >= this.silenceMs ? 'ready' : 'recording';
  }
}

/**
 * Measures how long a room has been quiet. Follows the background level, so a
 * fan or a fridge counts as silence and a voice over it does not. A single
 * click or knock is not enough to count as sound.
 */
export class QuietMeter {
  private floor = 0.002;
  private loud = 0;
  private quiet = 0;
  /** Milliseconds since the last sustained sound, up to and including this frame. */
  push(level: number, ms: number): number {
    this.quiet += ms;
    if (level >= Math.max(0.006, this.floor * 2.2)) {
      this.loud += ms;
      if (this.loud >= 200) this.quiet = 0;
    } else this.loud = 0;
    // Falls at once; rises by about a fiftieth a second.
    this.floor =
      level < this.floor
        ? this.floor * 0.8 + level * 0.2
        : this.floor + (level - this.floor) * 0.00002 * ms;
    return this.quiet;
  }
}

const POLL_MS = 100;

/** Listens beside a recording and reports once when it should end. */
export function watchForPause(
  input: MediaStream,
  silenceMs: number,
  onEnd: (heard: boolean) => void
): () => void {
  let context: AudioContext | null = null;
  try {
    context = new AudioContext();
    const source = context.createMediaStreamSource(input);
    const analyser = context.createAnalyser();
    analyser.fftSize = 4096;
    source.connect(analyser);
    const samples = new Float32Array(analyser.fftSize);
    const detector = new PauseDetector(silenceMs);
    let last = performance.now();
    const poll = setInterval(() => {
      const now = performance.now();
      const elapsed = now - last;
      last = now;
      // A context that could not start reads as silence; do not trust it.
      if (context?.state !== 'running') return;
      analyser.getFloatTimeDomainData(samples);
      let energy = 0;
      for (const sample of samples) energy += sample * sample;
      const state = detector.push(
        Math.sqrt(energy / samples.length),
        Math.min(elapsed, 500)
      );
      if (state === 'recording') return;
      clearInterval(poll);
      onEnd(state === 'ready');
    }, POLL_MS);
    void context.resume().catch(() => {});
    return () => {
      clearInterval(poll);
      source.disconnect();
      void context?.close().catch(() => {});
    };
  } catch {
    void context?.close().catch(() => {});
    return () => {};
  }
}
