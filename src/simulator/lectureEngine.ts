export type DurationPreset = 'TEN_SECONDS' | 'FIVE_MINUTES';

export type LecturePhase =
  | 'IDLE'
  | 'WAITING_FOR_SERVICE'
  | 'LOCKED_COUNTDOWN'
  | 'AUTO_LAUNCHING'
  | 'PLAYING_LOCKED'
  | 'ERROR';

export type DeviceScreen = 'MAIN_ACTIVITY' | 'ACCESSIBILITY_SETTINGS' | 'YOUTUBE';

export interface LogEntry {
  id: number;
  time: string;
  level: 'I' | 'D' | 'W' | 'E';
  component: string;
  message: string;
}

export interface SimulatedYoutubeNode {
  id: string;
  title: string;
  channel: string;
  duration: string;
  contentDescription: string;
  actionLabel: string;
}

export interface SimulatorState {
  isServiceEnabled: boolean;
  pendingAutoStart: boolean;
  phase: LecturePhase;
  screen: DeviceScreen;
  durationPreset: DurationPreset;
  keyword: string;
  targetPackage: string;
  remainingSeconds: number;
  errorMessage: string | null;
  toastMessage: string | null;
  activeLectureId: string | null;
  matchedToken: string | null;
  searchAttempt: number;
  blockedTapsCount: number;
}

export const DEFAULT_TARGET_PACKAGE = 'com.google.android.youtube';
export const FALLBACK_PLAY_KEYWORDS = ['Play', 'Воспроизвести', 'Смотреть'] as const;
export const EMERGENCY_HOLD_MS = 3000;
export const MAX_SEARCH_ATTEMPTS = 10;

export const DURATION_SECONDS: Record<DurationPreset, number> = {
  TEN_SECONDS: 10,
  FIVE_MINUTES: 300,
};

export const SIMULATED_YOUTUBE_FEED: SimulatedYoutubeNode[] = [
  {
    id: 'lec-quantum',
    title: 'Квантовая физика: Лекция 1 — Волновая функция',
    channel: 'Физтех Лекторий',
    duration: '48:12',
    contentDescription: 'Смотреть видео Квантовая физика Лекция 1',
    actionLabel: 'Смотреть',
  },
  {
    id: 'lec-calculus',
    title: 'Математический анализ: Пределы и ряды',
    channel: 'МГУ Математика',
    duration: '54:05',
    contentDescription: 'Воспроизвести Математический анализ',
    actionLabel: 'Воспроизвести',
  },
  {
    id: 'lec-algorithms',
    title: 'Алгоритмы и структуры данных: Графы и BFS',
    channel: 'CS Center',
    duration: '42:30',
    contentDescription: 'Play Algorithms and Data Structures',
    actionLabel: 'Play',
  },
];

export function formatCountdown(totalSeconds: number): string {
  const safe = Math.max(0, Math.floor(totalSeconds));
  const minutes = Math.floor(safe / 60);
  const seconds = safe % 60;
  return `${String(minutes).padStart(2, '0')}:${String(seconds).padStart(2, '0')}`;
}

export function buildSearchTargets(userKeyword: string): string[] {
  const cleaned = userKeyword.trim();
  return cleaned.length > 0
    ? [cleaned, ...FALLBACK_PLAY_KEYWORDS]
    : [...FALLBACK_PLAY_KEYWORDS];
}

export function matchesNodeText(
  title: string,
  contentDescription: string,
  actionLabel: string,
  token: string,
): boolean {
  const normalized = token.trim().toLowerCase();
  if (!normalized) return false;
  return (
    title.toLowerCase().includes(normalized) ||
    contentDescription.toLowerCase().includes(normalized) ||
    actionLabel.toLowerCase().includes(normalized)
  );
}

export function findMatchingLectureNode(
  nodes: SimulatedYoutubeNode[],
  userKeyword: string,
): { node: SimulatedYoutubeNode; matchedToken: string } | null {
  const targets = buildSearchTargets(userKeyword);
  for (const token of targets) {
    const match = nodes.find((node) =>
      matchesNodeText(node.title, node.contentDescription, node.actionLabel, token),
    );
    if (match) {
      return { node: match, matchedToken: token };
    }
  }
  return null;
}

export function isOverlayActive(phase: LecturePhase): boolean {
  return (
    phase === 'LOCKED_COUNTDOWN' ||
    phase === 'AUTO_LAUNCHING' ||
    phase === 'PLAYING_LOCKED'
  );
}

export function createInitialSimulatorState(
  savedPreset: DurationPreset = 'TEN_SECONDS',
  savedKeyword = '',
): SimulatorState {
  return {
    isServiceEnabled: false,
    pendingAutoStart: false,
    phase: 'IDLE',
    screen: 'MAIN_ACTIVITY',
    durationPreset: savedPreset,
    keyword: savedKeyword,
    targetPackage: DEFAULT_TARGET_PACKAGE,
    remainingSeconds: 0,
    errorMessage: null,
    toastMessage: null,
    activeLectureId: null,
    matchedToken: null,
    searchAttempt: 0,
    blockedTapsCount: 0,
  };
}

export function handlePrimaryLaunch(state: SimulatorState): SimulatorState {
  if (state.isServiceEnabled) {
    return {
      ...state,
      pendingAutoStart: false,
      phase: 'LOCKED_COUNTDOWN',
      remainingSeconds: DURATION_SECONDS[state.durationPreset],
      errorMessage: null,
      toastMessage: null,
      activeLectureId: null,
      matchedToken: null,
      searchAttempt: 0,
    };
  }

  return {
    ...state,
    pendingAutoStart: true,
    phase: 'WAITING_FOR_SERVICE',
    screen: 'ACCESSIBILITY_SETTINGS',
    errorMessage: null,
    toastMessage: 'Включите службу в списке',
  };
}

export function handleServiceToggle(
  state: SimulatorState,
  enabled: boolean,
): SimulatorState {
  if (enabled) {
    if (state.pendingAutoStart) {
      return {
        ...state,
        isServiceEnabled: true,
        pendingAutoStart: false,
        screen: 'MAIN_ACTIVITY',
        phase: 'LOCKED_COUNTDOWN',
        remainingSeconds: DURATION_SECONDS[state.durationPreset],
        errorMessage: null,
        toastMessage: null,
        activeLectureId: null,
        matchedToken: null,
        searchAttempt: 0,
      };
    }
    return {
      ...state,
      isServiceEnabled: true,
    };
  }

  const wasActive = isOverlayActive(state.phase);
  return {
    ...state,
    isServiceEnabled: false,
    pendingAutoStart: false,
    phase: wasActive ? 'ERROR' : 'IDLE',
    remainingSeconds: 0,
    activeLectureId: null,
    matchedToken: null,
    errorMessage: wasActive
      ? 'Служба специальных возможностей была отключена системой.'
      : state.errorMessage,
  };
}

export function handleStopSession(state: SimulatorState): SimulatorState {
  return {
    ...state,
    pendingAutoStart: false,
    phase: 'IDLE',
    remainingSeconds: 0,
    activeLectureId: null,
    matchedToken: null,
    searchAttempt: 0,
    errorMessage: null,
  };
}

export function handleTimerTick(state: SimulatorState): SimulatorState {
  if (state.phase !== 'LOCKED_COUNTDOWN') return state;
  const nextSeconds = Math.max(0, state.remainingSeconds - 1);
  if (nextSeconds === 0) {
    return {
      ...state,
      remainingSeconds: 0,
      phase: 'AUTO_LAUNCHING',
      screen: 'YOUTUBE',
      searchAttempt: 1,
    };
  }
  return {
    ...state,
    remainingSeconds: nextSeconds,
  };
}
