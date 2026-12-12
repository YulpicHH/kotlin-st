import { useCallback, useEffect, useRef, useState } from 'react';
import {
  AlertTriangle,
  Moon,
  RotateCcw,
  Smartphone,
  Sun,
  Trash2,
} from 'lucide-react';
import { AndroidDeviceSimulator } from './components/AndroidDeviceSimulator';
import { ProjectExplorer } from './components/ProjectExplorer';
import { GuideView } from './components/GuideView';
import {
  DurationPreset,
  LogEntry,
  SIMULATED_YOUTUBE_FEED,
  SimulatorState,
  createInitialSimulatorState,
  findMatchingLectureNode,
  formatCountdown,
  handlePrimaryLaunch,
  handleServiceToggle,
  handleStopSession,
  handleTimerTick,
  isOverlayActive,
} from './simulator/lectureEngine';

type WorkspaceTab = 'simulator' | 'code' | 'guide';

const STORAGE_KEY_PRESET = 'lecture_mode_sim_preset';
const STORAGE_KEY_KEYWORD = 'lecture_mode_sim_keyword';
const STORAGE_KEY_THEME = 'lecture_mode_sim_dark';

function formatLogTime(): string {
  const now = new Date();
  return now.toTimeString().slice(0, 8);
}

export default function App() {
  const [activeTab, setActiveTab] = useState<WorkspaceTab>('simulator');
  const [codeInitialFileId, setCodeInitialFileId] = useState<string>('workflow');

  const [isDark, setIsDark] = useState<boolean>(() => {
    try {
      return localStorage.getItem(STORAGE_KEY_THEME) === 'dark';
    } catch {
      return false;
    }
  });
  const [landscape, setLandscape] = useState(false);
  const [fastMode, setFastMode] = useState(false);

  const [simState, setSimState] = useState<SimulatorState>(() => {
    try {
      const savedPreset =
        localStorage.getItem(STORAGE_KEY_PRESET) === 'FIVE_MINUTES'
          ? 'FIVE_MINUTES'
          : 'TEN_SECONDS';
      const savedKeyword = localStorage.getItem(STORAGE_KEY_KEYWORD) ?? '';
      return createInitialSimulatorState(savedPreset, savedKeyword);
    } catch {
      return createInitialSimulatorState();
    }
  });

  const [logs, setLogs] = useState<LogEntry[]>([
    {
      id: 1,
      time: formatLogTime(),
      level: 'I',
      component: 'LectureModeApp',
      message: 'Приложение «Режим лекции» запущено (API 35, minSdk 29).',
    },
    {
      id: 2,
      time: formatLogTime(),
      level: 'I',
      component: 'StatusMonitor',
      message: 'AccessibilityService выключена в системных настройках.',
    },
  ]);

  const logIdRef = useRef(3);

  const appendLog = useCallback(
    (level: LogEntry['level'], component: string, message: string) => {
      const entry: LogEntry = {
        id: logIdRef.current++,
        time: formatLogTime(),
        level,
        component,
        message,
      };
      setLogs((prev) => [entry, ...prev].slice(0, 80));
    },
    [],
  );

  // Sync Tailwind v4 dark class on <html>
  useEffect(() => {
    document.documentElement.classList.toggle('dark', isDark);
    try {
      localStorage.setItem(STORAGE_KEY_THEME, isDark ? 'dark' : 'light');
    } catch {
      // ignore storage errors
    }
  }, [isDark]);

  // Persist user settings (duration preset & keyword)
  useEffect(() => {
    try {
      localStorage.setItem(STORAGE_KEY_PRESET, simState.durationPreset);
      localStorage.setItem(STORAGE_KEY_KEYWORD, simState.keyword);
    } catch {
      // ignore storage errors
    }
  }, [simState.durationPreset, simState.keyword]);

  // Auto-hide Android Toast after 2.8 seconds
  useEffect(() => {
    if (!simState.toastMessage) return;
    const t = window.setTimeout(() => {
      setSimState((prev) => ({ ...prev, toastMessage: null }));
    }, 2800);
    return () => window.clearTimeout(t);
  }, [simState.toastMessage]);

  // Countdown timer loop
  useEffect(() => {
    if (simState.phase !== 'LOCKED_COUNTDOWN') return;
    const tickMs = fastMode ? 150 : 1000;
    const interval = window.setInterval(() => {
      setSimState((prev) => {
        if (prev.phase !== 'LOCKED_COUNTDOWN') return prev;
        const next = handleTimerTick(prev);
        if (next.phase === 'AUTO_LAUNCHING') {
          appendLog(
            'I',
            'TimerController',
            'Таймер завершён (00:00). Запускаем com.google.android.youtube без снятия оверлея.',
          );
          appendLog(
            'I',
            'TargetLauncher',
            `Отправлен Intent запуска приложения: ${prev.targetPackage}`,
          );
        }
        return next;
      });
    }, tickMs);
    return () => window.clearInterval(interval);
  }, [simState.phase, fastMode, appendLog]);

  // Bounded AccessibilityNodeInfo search loop when AUTO_LAUNCHING
  useEffect(() => {
    if (simState.phase !== 'AUTO_LAUNCHING') return;

    const timer = window.setTimeout(() => {
      setSimState((prev) => {
        if (prev.phase !== 'AUTO_LAUNCHING') return prev;
        const match = findMatchingLectureNode(SIMULATED_YOUTUBE_FEED, prev.keyword);
        if (match) {
          appendLog(
            'I',
            'NodeFinder',
            `Успешный ACTION_CLICK по элементу «${match.node.title}» (ключ «${match.matchedToken}»).`,
          );
          return {
            ...prev,
            phase: 'PLAYING_LOCKED',
            activeLectureId: match.node.id,
            matchedToken: match.matchedToken,
            toastMessage: 'Лекция запущена автоматически.',
          };
        }

        appendLog(
          'E',
          'AccessibilityService',
          'Элемент лекции не найден за 10 попыток. Блокировка снята автоматически.',
        );
        return {
          ...prev,
          phase: 'ERROR',
          screen: 'MAIN_ACTIVITY',
          errorMessage:
            'Не удалось найти элемент по запросу или кнопку воспроизведения. Блокировка снята.',
          toastMessage: 'Элемент не найден. Блокировка снята.',
        };
      });
    }, 1300);

    return () => window.clearTimeout(timer);
  }, [simState.phase, appendLog]);

  const onSelectDuration = (preset: DurationPreset) => {
    setSimState((prev) => ({ ...prev, durationPreset: preset }));
    appendLog(
      'D',
      'StateRepo',
      `Сохранена длительность таймера: ${preset === 'TEN_SECONDS' ? '10 сек (Тест)' : '5 минут'}.`,
    );
  };

  const onKeywordChange = (keyword: string) => {
    setSimState((prev) => ({ ...prev, keyword }));
  };

  const onPrimaryLaunch = () => {
    setSimState((prev) => {
      const next = handlePrimaryLaunch(prev);
      if (next.phase === 'WAITING_FOR_SERVICE') {
        appendLog(
          'I',
          'MainActivity',
          'Служба выключена — показан Toast «Включите службу в списке» и открыт экран Settings.ACTION_ACCESSIBILITY_SETTINGS.',
        );
      } else {
        appendLog(
          'I',
          'LockOverlay',
          `Защитный оверлей TYPE_ACCESSIBILITY_OVERLAY отображён. Старт таймера на ${next.remainingSeconds} сек.`,
        );
      }
      return next;
    });
  };

  const onToggleService = (enabled: boolean) => {
    setSimState((prev) => {
      const wasPending = prev.pendingAutoStart;
      const next = handleServiceToggle(prev, enabled);
      if (enabled) {
        appendLog(
          'I',
          'AccessibilityService',
          wasPending
            ? 'onServiceConnected(): обнаружен отложенный автозапуск — оверлей и таймер запущены автоматически.'
            : 'onServiceConnected(): служба подключена и готова к работе.',
        );
      } else {
        appendLog('W', 'AccessibilityService', 'Служба отключена пользователем (onUnbind).');
      }
      return next;
    });
  };

  const onStopSession = (reason: string) => {
    setSimState((prev) => ({
      ...handleStopSession(prev),
      screen: 'MAIN_ACTIVITY',
      toastMessage: 'Режим лекции остановлен.',
    }));
    appendLog('I', 'AccessibilityService', `Остановка режима: ${reason}`);
  };

  const onEmergencyReset = () => {
    setSimState((prev) => ({
      ...handleStopSession(prev),
      screen: 'MAIN_ACTIVITY',
      toastMessage: 'Аварийный сброс выполнен. Блокировка снята.',
    }));
    appendLog(
      'W',
      'LockOverlay',
      'Сработал скрытый аварийный сброс (непрерывное удержание капсулы 3 сек).',
    );
  };

  const onBlockedTap = (x: number, y: number) => {
    setSimState((prev) => ({
      ...prev,
      blockedTapsCount: prev.blockedTapsCount + 1,
    }));
    appendLog(
      'D',
      'LockOverlay',
      `Перехвачено касание на защитном оверлее (x=${x}, y=${y}).`,
    );
  };

  const onSimulateMissingAppError = () => {
    setSimState((prev) => ({
      ...handleStopSession(prev),
      phase: 'ERROR',
      screen: 'MAIN_ACTIVITY',
      errorMessage:
        'Целевое приложение (com.google.android.youtube) не установлено или недоступно. Блокировка снята.',
      toastMessage: 'Ошибка запуска. Блокировка снята.',
    }));
    appendLog(
      'E',
      'TargetLauncher',
      'Пакет com.google.android.youtube недоступен — оверлей автоматически снят.',
    );
  };

  const openWorkflowTab = () => {
    setCodeInitialFileId('workflow');
    setActiveTab('code');
  };

  const overlayActive = isOverlayActive(simState.phase);

  return (
    <div className="min-h-screen bg-[#F8FAFC] dark:bg-[#0B1120] text-[#0F172A] dark:text-[#F1F5F9] transition-colors">
      {/* Top Navigation Bar (Strict 3-Zone Contract) */}
      <header className="sticky top-0 z-40 border-b border-slate-200 dark:border-slate-800 bg-white/90 dark:bg-[#0B1120]/90 backdrop-blur-md">
        <div className="max-w-7xl mx-auto px-4 sm:px-6 h-16 flex items-center justify-between gap-3 sm:gap-8">
          {/* Zone 1: Brand Wordmark */}
          <a
            href="#simulator"
            onClick={(e) => {
              e.preventDefault();
              setActiveTab('simulator');
            }}
            className="font-display text-sm sm:text-base font-bold tracking-tight text-slate-900 dark:text-slate-100 whitespace-nowrap shrink-0"
          >
            Режим лекции
          </a>

          {/* Zone 2: Primary Navigation Links */}
          <nav
            aria-label="Основные разделы"
            className="flex items-center gap-3.5 sm:gap-6 text-xs sm:text-sm font-medium"
          >
            <button
              type="button"
              onClick={() => setActiveTab('simulator')}
              className={`py-1 transition-colors whitespace-nowrap shrink-0 border-b-2 ${
                activeTab === 'simulator'
                  ? 'border-blue-700 dark:border-blue-400 text-slate-900 dark:text-white'
                  : 'border-transparent text-slate-600 dark:text-slate-400 hover:text-slate-900 dark:hover:text-slate-200'
              }`}
            >
              Симулятор
            </button>
            <button
              type="button"
              onClick={() => setActiveTab('code')}
              className={`py-1 transition-colors whitespace-nowrap shrink-0 border-b-2 ${
                activeTab === 'code'
                  ? 'border-blue-700 dark:border-blue-400 text-slate-900 dark:text-white'
                  : 'border-transparent text-slate-600 dark:text-slate-400 hover:text-slate-900 dark:hover:text-slate-200'
              }`}
            >
              Код и CI
            </button>
            <button
              type="button"
              onClick={() => setActiveTab('guide')}
              className={`py-1 transition-colors whitespace-nowrap shrink-0 border-b-2 ${
                activeTab === 'guide'
                  ? 'border-blue-700 dark:border-blue-400 text-slate-900 dark:text-white'
                  : 'border-transparent text-slate-600 dark:text-slate-400 hover:text-slate-900 dark:hover:text-slate-200'
              }`}
            >
              Инструкция
            </button>
          </nav>

          {/* Zone 3: Single Primary Action */}
          <div className="hidden sm:block shrink-0">
            <button
              type="button"
              onClick={openWorkflowTab}
              className="px-4 py-2 rounded-lg bg-[#1D4ED8] hover:bg-[#1E40AF] text-white text-xs font-semibold transition-colors whitespace-nowrap shrink-0"
            >
              Сборка APK в CI
            </button>
          </div>
        </div>
      </header>

      {/* Main Content */}
      <main className="max-w-7xl mx-auto px-4 sm:px-6 py-8">
        {activeTab === 'simulator' && (
          <div className="space-y-6">
            {/* Compact Workspace Toolbar */}
            <div className="flex flex-wrap items-center justify-between gap-4 pb-5 border-b border-slate-200 dark:border-slate-800">
              <div>
                <h1 className="text-xl sm:text-2xl font-bold tracking-tight text-slate-900 dark:text-slate-100">
                  Интерактивный стенд Android AccessibilityService
                </h1>
                <p className="text-xs sm:text-sm text-slate-600 dark:text-slate-400 mt-1">
                  Проверьте сценарий запуска по одной кнопке, оверлей с рамкой 3dp,
                  аварийное удержание 3 сек и автоклик в YouTube.
                </p>
              </div>

              <div className="flex flex-wrap items-center gap-2">
                <button
                  type="button"
                  onClick={() => setIsDark((prev) => !prev)}
                  className="px-3 py-2 rounded-lg border border-slate-200 dark:border-slate-700 bg-white dark:bg-slate-900 text-xs font-medium text-slate-700 dark:text-slate-200 hover:bg-slate-50 dark:hover:bg-slate-800 transition-colors flex items-center gap-1.5 whitespace-nowrap"
                >
                  {isDark ? <Sun className="w-3.5 h-3.5" /> : <Moon className="w-3.5 h-3.5" />}
                  <span>{isDark ? 'Светлая тема' : 'Тёмная тема'}</span>
                </button>

                <button
                  type="button"
                  onClick={() => setLandscape((prev) => !prev)}
                  className="px-3 py-2 rounded-lg border border-slate-200 dark:border-slate-700 bg-white dark:bg-slate-900 text-xs font-medium text-slate-700 dark:text-slate-200 hover:bg-slate-50 dark:hover:bg-slate-800 transition-colors flex items-center gap-1.5 whitespace-nowrap"
                >
                  <Smartphone className="w-3.5 h-3.5" />
                  <span>{landscape ? 'Портрет' : 'Поворот экрана'}</span>
                </button>

                <button
                  type="button"
                  onClick={() => setFastMode((prev) => !prev)}
                  className={`px-3 py-2 rounded-lg border text-xs font-medium transition-colors whitespace-nowrap ${
                    fastMode
                      ? 'border-blue-600 bg-blue-50 dark:bg-blue-950/60 text-blue-700 dark:text-blue-300'
                      : 'border-slate-200 dark:border-slate-700 bg-white dark:bg-slate-900 text-slate-700 dark:text-slate-200 hover:bg-slate-50 dark:hover:bg-slate-800'
                  }`}
                >
                  {fastMode ? 'Ускорение таймера: ВКЛ' : 'Ускорить таймер'}
                </button>
              </div>
            </div>

            {/* 2-Column Workspace: Android Device + Live State & Logcat */}
            <div className="grid grid-cols-1 lg:grid-cols-12 gap-8 items-start">
              {/* Left: Android Phone Simulator */}
              <div className="lg:col-span-5 flex flex-col items-center">
                <AndroidDeviceSimulator
                  state={simState}
                  phoneDark={isDark}
                  landscape={landscape}
                  onSelectDuration={onSelectDuration}
                  onKeywordChange={onKeywordChange}
                  onPrimaryLaunch={onPrimaryLaunch}
                  onStopSession={onStopSession}
                  onToggleService={onToggleService}
                  onDismissError={() =>
                    setSimState((prev) => ({
                      ...prev,
                      errorMessage: null,
                      phase: prev.phase === 'ERROR' ? 'IDLE' : prev.phase,
                    }))
                  }
                  onReturnToMain={() =>
                    setSimState((prev) => ({
                      ...prev,
                      screen: 'MAIN_ACTIVITY',
                    }))
                  }
                  onBlockedTap={onBlockedTap}
                  onEmergencyReset={onEmergencyReset}
                />
              </div>

              {/* Right: Live AccessibilityService State & Logcat */}
              <div className="lg:col-span-7 space-y-6">
                {/* State Summary Table (Clean unboxed dividers) */}
                <section className="rounded-xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-5">
                  <div className="flex flex-wrap items-center justify-between gap-3 pb-4 border-b border-slate-100 dark:border-slate-800">
                    <div>
                      <h2 className="text-sm font-semibold text-slate-900 dark:text-slate-100">
                        Состояние LectureStateRepository
                      </h2>
                      <p className="text-xs text-slate-500 dark:text-slate-400 mt-0.5">
                        Реактивная модель StateFlow между MainViewModel и LectureAccessibilityService
                      </p>
                    </div>
                    <div className="flex items-center gap-2">
                      <button
                        type="button"
                        onClick={onSimulateMissingAppError}
                        className="px-3 py-1.5 rounded-lg border border-slate-200 dark:border-slate-700 text-xs font-medium text-slate-700 dark:text-slate-300 hover:bg-slate-50 dark:hover:bg-slate-800 transition-colors flex items-center gap-1.5 whitespace-nowrap"
                      >
                        <AlertTriangle className="w-3.5 h-3.5 text-amber-600" />
                        <span>Тест ошибки</span>
                      </button>
                      <button
                        type="button"
                        onClick={() => {
                          setSimState(createInitialSimulatorState(simState.durationPreset, simState.keyword));
                          appendLog('I', 'Simulator', 'Состояние стенда сброшено к начальному.');
                        }}
                        className="px-3 py-1.5 rounded-lg border border-slate-200 dark:border-slate-700 text-xs font-medium text-slate-700 dark:text-slate-300 hover:bg-slate-50 dark:hover:bg-slate-800 transition-colors flex items-center gap-1.5 whitespace-nowrap"
                      >
                        <RotateCcw className="w-3.5 h-3.5" />
                        <span>Сбросить</span>
                      </button>
                    </div>
                  </div>

                  <dl className="grid grid-cols-2 sm:grid-cols-3 gap-x-6 gap-y-4 pt-4 text-xs">
                    <div>
                      <dt className="text-slate-500 dark:text-slate-400">AccessibilityService</dt>
                      <dd className="mt-1 font-semibold text-slate-900 dark:text-slate-100">
                        {simState.isServiceEnabled ? 'Включена' : 'Выключена'}
                      </dd>
                    </div>
                    <div>
                      <dt className="text-slate-500 dark:text-slate-400">Фаза режима</dt>
                      <dd className="mt-1 font-mono font-medium text-slate-900 dark:text-slate-100">
                        {simState.phase}
                      </dd>
                    </div>
                    <div>
                      <dt className="text-slate-500 dark:text-slate-400">Оверлей 3dp</dt>
                      <dd className="mt-1 font-semibold text-slate-900 dark:text-slate-100">
                        {overlayActive ? 'Активен (перехват)' : 'Снят'}
                      </dd>
                    </div>
                    <div>
                      <dt className="text-slate-500 dark:text-slate-400">Таймер</dt>
                      <dd className="mt-1 font-mono font-semibold tabular-nums text-slate-900 dark:text-slate-100">
                        {formatCountdown(simState.remainingSeconds)}
                      </dd>
                    </div>
                    <div>
                      <dt className="text-slate-500 dark:text-slate-400">Перехвачено касаний</dt>
                      <dd className="mt-1 font-mono font-semibold tabular-nums text-slate-900 dark:text-slate-100">
                        {simState.blockedTapsCount}
                      </dd>
                    </div>
                    <div>
                      <dt className="text-slate-500 dark:text-slate-400">Целевой пакет</dt>
                      <dd className="mt-1 font-mono text-slate-900 dark:text-slate-100 truncate">
                        {simState.targetPackage}
                      </dd>
                    </div>
                  </dl>
                </section>

                {/* Real-Time Logcat Panel */}
                <section className="rounded-xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 overflow-hidden">
                  <div className="flex items-center justify-between px-5 py-3.5 border-b border-slate-200 dark:border-slate-800">
                    <div>
                      <h2 className="text-sm font-semibold text-slate-900 dark:text-slate-100">
                        Logcat · tag: LectureMode
                      </h2>
                      <p className="text-xs text-slate-500 dark:text-slate-400">
                        События службы, таймера, перехвата касаний и ACTION_CLICK
                      </p>
                    </div>
                    <button
                      type="button"
                      onClick={() => setLogs([])}
                      className="px-2.5 py-1.5 rounded-lg text-xs font-medium text-slate-600 dark:text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-800 transition-colors flex items-center gap-1.5 whitespace-nowrap"
                    >
                      <Trash2 className="w-3.5 h-3.5" />
                      <span>Очистить</span>
                    </button>
                  </div>

                  <div className="bg-slate-950 text-slate-200 font-mono text-xs p-4 h-[340px] overflow-y-auto space-y-2">
                    {logs.length === 0 ? (
                      <div className="text-slate-500 py-8 text-center">
                        Журнал Logcat пуст. Нажмите «Запустить режим лекции» на экране устройства.
                      </div>
                    ) : (
                      logs.map((entry) => (
                        <div
                          key={entry.id}
                          className="flex items-start gap-2.5 leading-relaxed border-b border-slate-900 pb-1.5"
                        >
                          <span className="text-slate-500 tabular-nums shrink-0">
                            {entry.time}
                          </span>
                          <span
                            className={`font-semibold shrink-0 w-4 text-center ${
                              entry.level === 'E'
                                ? 'text-red-400'
                                : entry.level === 'W'
                                  ? 'text-amber-400'
                                  : entry.level === 'D'
                                    ? 'text-sky-400'
                                    : 'text-emerald-400'
                            }`}
                          >
                            {entry.level}
                          </span>
                          <span className="text-slate-400 shrink-0">[{entry.component}]</span>
                          <span className="text-slate-100 break-words min-w-0">
                            {entry.message}
                          </span>
                        </div>
                      ))
                    )}
                  </div>
                </section>
              </div>
            </div>
          </div>
        )}

        {activeTab === 'code' && (
          <ProjectExplorer key={codeInitialFileId} initialFileId={codeInitialFileId} />
        )}

        {activeTab === 'guide' && <GuideView onOpenWorkflowCode={openWorkflowTab} />}
      </main>
    </div>
  );
}
