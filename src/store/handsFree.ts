import { create } from 'zustand';

export type WakePhrase = 'Computer' | 'Hey Clock' | 'One Plus';
type WakeConfig = {
  phrase: WakePhrase;
  silenceMs: number;
  /** Minutes of silence before listening turns itself off; 0 is never. */
  idleMinutes: number;
};
type HandsFreeState = WakeConfig & {
  enabled: boolean;
  update: (patch: Partial<WakeConfig>) => void;
  setEnabled: (value: boolean) => void;
  setIdleMinutes: (value: number) => void;
};
export const IDLE_MINUTES = [0, 1, 5, 15, 30, 60];
const STORAGE_KEY = 'app.clock.handsfree.v2';
const LEGACY_KEY = 'app.clock.handsfree.v1';
const defaults: WakeConfig = { phrase: 'Hey Clock', silenceMs: 1500, idleMinutes: 15 };
function load(): WakeConfig {
  try {
    const saved = JSON.parse(
      localStorage.getItem(STORAGE_KEY) ||
        localStorage.getItem(LEGACY_KEY) ||
        '{}'
    );
    const config: WakeConfig = {
      phrase: saved.phrase === 'Hey Cusemit'
        ? 'One Plus'
        : ['Computer', 'Hey Clock', 'One Plus'].includes(saved.phrase)
          ? saved.phrase : defaults.phrase,
      silenceMs: typeof saved.silenceMs === 'number' && Number.isFinite(saved.silenceMs)
        ? Math.max(1000, Math.min(3000, saved.silenceMs)) : 1500,
      idleMinutes: IDLE_MINUTES.includes(saved.idleMinutes) ? saved.idleMinutes : defaults.idleMinutes,
    };
    localStorage.setItem(STORAGE_KEY, JSON.stringify(config));
    return config;
  } catch {
    return defaults;
  } finally {
    try { localStorage.removeItem(LEGACY_KEY); } catch {}
  }
}
export const useHandsFreeStore = create<HandsFreeState>((set, get) => ({
  ...load(),
  enabled: false,
  setEnabled: (enabled) => set({ enabled }),
  setIdleMinutes: (idleMinutes) => {
    // Unlike the rest, this needs no restart: listening goes on.
    const { enabled } = get();
    get().update({ idleMinutes });
    set({ enabled });
  },
  update: (patch) => {
    const current = get();
    const config: WakeConfig = {
      phrase: patch.phrase ?? current.phrase,
      silenceMs: patch.silenceMs ?? current.silenceMs,
      idleMinutes: patch.idleMinutes ?? current.idleMinutes,
    };
    set({ ...config, enabled: false });
    try { localStorage.setItem(STORAGE_KEY, JSON.stringify(config)); } catch {}
  },
}));
