import React, { useEffect, useRef, useState } from 'react';
import {
  AlertCircle,
  ArrowLeft,
  Clock,
  Play,
  ShieldAlert,
  ShieldCheck,
  ShieldOff,
  Square,
  Tv,
  X,
} from 'lucide-react';
import {
  DurationPreset,
  EMERGENCY_HOLD_MS,
  SIMULATED_YOUTUBE_FEED,
  SimulatorState,
  formatCountdown,
  isOverlayActive,
} from '../simulator/lectureEngine';

interface AndroidDeviceSimulatorProps {
  state: SimulatorState;
  phoneDark: boolean;
  landscape: boolean;
  onSelectDuration: (preset: DurationPreset) => void;
  onKeywordChange: (keyword: string) => void;
  onPrimaryLaunch: () => void;
  onStopSession: (reason: string) => void;
  onToggleService: (enabled: boolean) => void;
  onDismissError: () => void;
  onReturnToMain: () => void;
  onBlockedTap: (x: number, y: number) => void;
  onEmergencyReset: () => void;
}

export const AndroidDeviceSimulator: React.FC<AndroidDeviceSimulatorProps> = ({
  state,
  phoneDark,
  landscape,
  onSelectDuration,
  onKeywordChange,
  onPrimaryLaunch,
  onStopSession,
  onToggleService,
  onDismissError,
  onReturnToMain,
  onBlockedTap,
  onEmergencyReset,
}) => {
  const [holdProgress, setHoldProgress] = useState(0);
  const [isHolding, setIsHolding] = useState(false);
  const [ripple, setRipple] = useState<{ x: number; y: number; key: number } | null>(null);
  const holdStartRef = useRef<number | null>(null);
  const holdTimerRef = useRef<number | null>(null);

  const overlayVisible = isOverlayActive(state.phase);

  const cancelHold = () => {
    holdStartRef.current = null;
    if (holdTimerRef.current !== null) {
      window.clearInterval(holdTimerRef.current);
      holdTimerRef.current = null;
    }
    setIsHolding(false);
    setHoldProgress(0);
  };

  useEffect(() => {
    if (!overlayVisible) {
      cancelHold();
    }
  }, [overlayVisible]);

  useEffect(() => {
    return () => {
      if (holdTimerRef.current !== null) {
        window.clearInterval(holdTimerRef.current);
      }
    };
  }, []);

  const startHold = (e: React.PointerEvent) => {
    e.stopPropagation();
    cancelHold();
    holdStartRef.current = Date.now();
    setIsHolding(true);
    holdTimerRef.current = window.setInterval(() => {
      if (holdStartRef.current === null) return;
      const elapsed = Date.now() - holdStartRef.current;
      const pct = Math.min(100, Math.round((elapsed / EMERGENCY_HOLD_MS) * 100));
      setHoldProgress(pct);
      if (elapsed >= EMERGENCY_HOLD_MS) {
        cancelHold();
        onEmergencyReset();
      }
    }, 40);
  };

  const handleOverlaySurfaceClick = (e: React.MouseEvent<HTMLDivElement>) => {
    const rect = e.currentTarget.getBoundingClientRect();
    const x = Math.round(e.clientX - rect.left);
    const y = Math.round(e.clientY - rect.top);
    setRipple({ x, y, key: Date.now() });
    onBlockedTap(x, y);
  };

  const statusMeta = (() => {
    switch (state.phase) {
      case 'LOCKED_COUNTDOWN':
        return {
          text: `Режим лекции активен · ${formatCountdown(state.remainingSeconds)}`,
          tone: 'active',
        };
      case 'AUTO_LAUNCHING':
        return {
          text: `Таймер завершён · Поиск лекции (попытка ${state.searchAttempt}/10)`,
          tone: 'warning',
        };
      case 'PLAYING_LOCKED':
        return {
          text: 'Лекция запущена · Защита касаний активна',
          tone: 'active',
        };
      case 'WAITING_FOR_SERVICE':
        return {
          text: 'Ожидание включения службы в настройках…',
          tone: 'warning',
        };
      case 'ERROR':
        return {
          text: 'Режим остановлен из-за ошибки',
          tone: 'error',
        };
      default:
        return state.isServiceEnabled
          ? { text: 'Служба активна и готова к работе', tone: 'active' }
          : { text: 'Служба выключена', tone: 'inactive' };
    }
  })();

  const activeLecture = SIMULATED_YOUTUBE_FEED.find(
    (item) => item.id === state.activeLectureId,
  );

  const surfaceBg = phoneDark ? 'bg-[#0B1120] text-[#F1F5F9]' : 'bg-[#F8FAFC] text-[#0F172A]';
  const cardBg = phoneDark
    ? 'bg-[#111827] border-[#1E293B]'
    : 'bg-white border-[#E2E8F0]';
  const mutedText = phoneDark ? 'text-[#94A3B8]' : 'text-[#475569]';
  const inputBg = phoneDark
    ? 'bg-[#0F172A] border-[#334155] text-[#F1F5F9] placeholder-[#64748B]'
    : 'bg-white border-[#CBD5E1] text-[#0F172A] placeholder-[#94A3B8]';

  return (
    <div className="flex flex-col items-center">
      <div
        data-testid="android-device-frame"
        data-phase={state.phase}
        data-screen={state.screen}
        className={`relative rounded-[34px] border-[8px] border-slate-900 dark:border-slate-800 shadow-2xl overflow-hidden transition-all duration-300 select-none ${
          landscape ? 'w-full max-w-[600px] h-[350px]' : 'w-[348px] max-w-full h-[680px]'
        } ${surfaceBg}`}
      >
        {/* Android Status Bar */}
        <div
          className={`flex items-center justify-between px-6 pt-2.5 pb-1.5 text-[11px] font-mono tabular-nums ${mutedText}`}
        >
          <span>12:05</span>
          <div className="h-3.5 w-16 rounded-full bg-slate-900/90" aria-hidden="true" />
          <span>API 29–35 · 5G</span>
        </div>

        {/* Main Screen Container */}
        <div
          className={`relative h-[calc(100%-34px)] overflow-y-auto ${
            landscape ? 'px-6 py-3' : 'px-5 py-4'
          }`}
        >
          {/* SCREEN 1: MainActivity */}
          {state.screen === 'MAIN_ACTIVITY' && (
            <div className={`flex flex-col h-full ${landscape ? 'gap-3' : 'gap-4'}`}>
              <div>
                <h2 className="text-xl font-bold tracking-tight">Режим лекции</h2>
                <p className={`text-xs mt-0.5 ${mutedText}`}>
                  Блокировка экрана по таймеру и автозапуск видеолекции
                </p>
              </div>

              {/* Service Status Card */}
              <div className={`rounded-2xl border p-3.5 ${cardBg}`}>
                <div className="flex items-start gap-3">
                  <div
                    className={`w-10 h-10 rounded-full flex items-center justify-center shrink-0 ${
                      statusMeta.tone === 'active'
                        ? phoneDark
                          ? 'bg-[#14532D] text-[#4ADE80]'
                          : 'bg-[#DCFCE7] text-[#16A34A]'
                        : statusMeta.tone === 'warning'
                          ? phoneDark
                            ? 'bg-[#78350F] text-[#FBBF24]'
                            : 'bg-[#FEF3C7] text-[#D97706]'
                          : statusMeta.tone === 'error'
                            ? phoneDark
                              ? 'bg-[#7F1D1D] text-[#F87171]'
                              : 'bg-[#FEE2E2] text-[#DC2626]'
                            : phoneDark
                              ? 'bg-[#1E293B] text-[#94A3B8]'
                              : 'bg-[#F1F5F9] text-[#64748B]'
                    }`}
                  >
                    {statusMeta.tone === 'active' ? (
                      <ShieldCheck className="w-5 h-5" />
                    ) : statusMeta.tone === 'error' ? (
                      <ShieldAlert className="w-5 h-5" />
                    ) : (
                      <ShieldOff className="w-5 h-5" />
                    )}
                  </div>
                  <div className="min-w-0 flex-1">
                    <div className={`text-[11px] font-medium ${mutedText}`}>
                      Статус службы специальных возможностей
                    </div>
                    <div
                      data-testid="device-status-text"
                      className="text-sm font-semibold mt-0.5 leading-snug"
                    >
                      {statusMeta.text}
                    </div>
                    <div className={`text-[11px] font-mono mt-1 truncate ${mutedText}`}>
                      {state.targetPackage}
                    </div>
                  </div>
                </div>
              </div>

              {/* Error Banner */}
              {state.errorMessage && (
                <div
                  role="alert"
                  className={`rounded-2xl p-3.5 text-xs ${
                    phoneDark
                      ? 'bg-[#7F1D1D] text-[#FEE2E2]'
                      : 'bg-[#FEE2E2] text-[#7F1D1D]'
                  }`}
                >
                  <div className="flex items-start gap-2">
                    <AlertCircle className="w-4 h-4 shrink-0 mt-0.5" />
                    <p className="flex-1 leading-relaxed">{state.errorMessage}</p>
                  </div>
                  <div className="mt-2 flex justify-end">
                    <button
                      type="button"
                      onClick={onDismissError}
                      className="px-2.5 py-1 text-xs font-semibold rounded-lg hover:bg-black/10 transition-colors"
                    >
                      Скрыть
                    </button>
                  </div>
                </div>
              )}

              {/* Controls Grid (adapts to landscape) */}
              <div className={landscape ? 'grid grid-cols-2 gap-3' : 'flex flex-col gap-4'}>
                <div>
                  <span className="block text-xs font-semibold mb-1.5">
                    Длительность таймера
                  </span>
                  <div
                    role="group"
                    aria-label="Длительность таймера"
                    className={`grid grid-cols-2 rounded-xl border overflow-hidden ${
                      phoneDark ? 'border-[#334155]' : 'border-[#CBD5E1]'
                    }`}
                  >
                    <button
                      type="button"
                      onClick={() => onSelectDuration('TEN_SECONDS')}
                      className={`h-11 px-2 text-xs font-medium whitespace-nowrap transition-colors ${
                        state.durationPreset === 'TEN_SECONDS'
                          ? phoneDark
                            ? 'bg-[#1E3A8A] text-[#DBEAFE]'
                            : 'bg-[#DBEAFE] text-[#1E3A8A]'
                          : phoneDark
                            ? 'bg-transparent text-[#CBD5E1] hover:bg-white/5'
                            : 'bg-white text-[#334155] hover:bg-slate-50'
                      }`}
                    >
                      10 сек (Тест)
                    </button>
                    <button
                      type="button"
                      onClick={() => onSelectDuration('FIVE_MINUTES')}
                      className={`h-11 px-2 text-xs font-medium whitespace-nowrap border-l transition-colors ${
                        phoneDark ? 'border-[#334155]' : 'border-[#CBD5E1]'
                      } ${
                        state.durationPreset === 'FIVE_MINUTES'
                          ? phoneDark
                            ? 'bg-[#1E3A8A] text-[#DBEAFE]'
                            : 'bg-[#DBEAFE] text-[#1E3A8A]'
                          : phoneDark
                            ? 'bg-transparent text-[#CBD5E1] hover:bg-white/5'
                            : 'bg-white text-[#334155] hover:bg-slate-50'
                      }`}
                    >
                      5 минут
                    </button>
                  </div>
                </div>

                <div>
                  <label
                    htmlFor="sim-keyword-input"
                    className="block text-xs font-semibold mb-1.5"
                  >
                    Ключевое слово для поиска лекции
                  </label>
                  <div className="relative">
                    <input
                      id="sim-keyword-input"
                      type="text"
                      value={state.keyword}
                      onChange={(e) => onKeywordChange(e.target.value)}
                      placeholder="Например: Квантовая физика"
                      className={`w-full h-11 rounded-xl border px-3 pr-8 text-xs focus:outline-none focus:ring-2 focus:ring-blue-500/50 ${inputBg}`}
                    />
                    {state.keyword && (
                      <button
                        type="button"
                        aria-label="Очистить ключевое слово"
                        onClick={() => onKeywordChange('')}
                        className={`absolute right-2 top-1/2 -translate-y-1/2 p-1 rounded-md ${mutedText} hover:opacity-80`}
                      >
                        <X className="w-3.5 h-3.5" />
                      </button>
                    )}
                  </div>
                  <p className={`text-[11px] mt-1 leading-snug ${mutedText}`}>
                    Если пусто — поиск по «Play», «Воспроизвести», «Смотреть»
                  </p>
                </div>
              </div>

              <div className="mt-auto pt-2 flex flex-col gap-2.5">
                <button
                  type="button"
                  onClick={onPrimaryLaunch}
                  className={`w-full h-13 rounded-2xl font-semibold text-sm flex items-center justify-center gap-2 transition-colors whitespace-nowrap ${
                    phoneDark
                      ? 'bg-[#60A5FA] text-[#0F172A] hover:bg-[#93C5FD]'
                      : 'bg-[#1D4ED8] text-white hover:bg-[#1E40AF]'
                  }`}
                >
                  <Play className="w-4 h-4 fill-current" />
                  <span>
                    {overlayVisible ? 'Перезапустить режим лекции' : 'Запустить режим лекции'}
                  </span>
                </button>

                {(overlayVisible || state.phase === 'WAITING_FOR_SERVICE') && (
                  <button
                    type="button"
                    onClick={() => onStopSession('Пользователь нажал «Остановить режим»')}
                    className={`w-full h-11 rounded-xl border text-xs font-semibold flex items-center justify-center gap-1.5 transition-colors whitespace-nowrap ${
                      phoneDark
                        ? 'border-[#F87171] text-[#F87171] hover:bg-[#F87171]/10'
                        : 'border-[#DC2626] text-[#DC2626] hover:bg-[#DC2626]/5'
                    }`}
                  >
                    <Square className="w-3.5 h-3.5 fill-current" />
                    <span>Остановить режим</span>
                  </button>
                )}

                <p className={`text-[11px] text-center leading-snug ${mutedText}`}>
                  Аварийный выход: удерживайте тёмную капсулу таймера 3 секунды.
                </p>
              </div>
            </div>
          )}

          {/* SCREEN 2: System Settings.ACTION_ACCESSIBILITY_SETTINGS */}
          {state.screen === 'ACCESSIBILITY_SETTINGS' && (
            <div className="flex flex-col h-full gap-4">
              <div className="flex items-center gap-3">
                <button
                  type="button"
                  aria-label="Вернуться в Режим лекции"
                  onClick={onReturnToMain}
                  className={`w-9 h-9 rounded-full flex items-center justify-center transition-colors ${
                    phoneDark ? 'hover:bg-white/10' : 'hover:bg-slate-200'
                  }`}
                >
                  <ArrowLeft className="w-5 h-5" />
                </button>
                <div>
                  <div className={`text-[11px] font-mono ${mutedText}`}>
                    com.android.settings
                  </div>
                  <h2 className="text-base font-semibold">Специальные возможности</h2>
                </div>
              </div>

              <div className={`rounded-2xl border p-4 ${cardBg}`}>
                <div className={`text-xs font-medium mb-3 ${mutedText}`}>
                  Установленные приложения
                </div>

                <div className="flex items-center justify-between gap-3">
                  <div className="min-w-0">
                    <div className="text-sm font-semibold">
                      Режим лекции — защита экрана
                    </div>
                    <div className={`text-xs mt-0.5 leading-snug ${mutedText}`}>
                      {state.isServiceEnabled
                        ? 'Включено · Автоматический контроль касаний'
                        : 'Выключено · Нажмите переключатель для запуска'}
                    </div>
                  </div>
                  <button
                    type="button"
                    role="switch"
                    aria-checked={state.isServiceEnabled}
                    aria-label="Включить службу Режим лекции"
                    onClick={() => onToggleService(!state.isServiceEnabled)}
                    className={`relative w-12 h-7 rounded-full transition-colors shrink-0 ${
                      state.isServiceEnabled
                        ? 'bg-[#1D4ED8]'
                        : phoneDark
                          ? 'bg-slate-700'
                          : 'bg-slate-300'
                    }`}
                  >
                    <span
                      className={`block w-5 h-5 rounded-full bg-white shadow transition-transform ${
                        state.isServiceEnabled ? 'translate-x-6' : 'translate-x-1'
                      }`}
                    />
                  </button>
                </div>

                <p className={`text-[11px] mt-3 pt-3 border-t leading-relaxed ${mutedText} ${phoneDark ? 'border-slate-800' : 'border-slate-100'}`}>
                  После включения тумблера Android мгновенно вызовет{' '}
                  <span className="font-mono">onServiceConnected()</span>, и приложение
                  автоматически активирует оверлей и таймер без дополнительных нажатий.
                </p>
              </div>
            </div>
          )}

          {/* SCREEN 3: Target App (com.google.android.youtube) */}
          {state.screen === 'YOUTUBE' && (
            <div className="flex flex-col h-full gap-3">
              <div className="flex items-center justify-between pt-8">
                <div className="flex items-center gap-2">
                  <div className="w-7 h-5 rounded-md bg-red-600 flex items-center justify-center">
                    <Play className="w-3 h-3 text-white fill-white" />
                  </div>
                  <span className="text-sm font-bold tracking-tight">YouTube</span>
                </div>
                <span className={`text-[11px] font-mono ${mutedText}`}>
                  {state.targetPackage}
                </span>
              </div>

              {state.phase === 'PLAYING_LOCKED' && activeLecture ? (
                <div className="flex flex-col gap-3">
                  <div className="rounded-2xl overflow-hidden bg-slate-950 text-white border border-slate-800">
                    <div className="aspect-video bg-gradient-to-br from-slate-900 via-blue-950 to-slate-900 flex flex-col items-center justify-center p-4 text-center">
                      <Tv className="w-8 h-8 text-blue-400 mb-2" />
                      <div className="text-xs font-semibold leading-snug">
                        {activeLecture.title}
                      </div>
                      <div className="text-[11px] text-slate-400 mt-1 font-mono tabular-nums">
                        Воспроизведение · 00:04 / {activeLecture.duration}
                      </div>
                    </div>
                    <div className="h-1 bg-slate-800">
                      <div className="h-full w-1/4 bg-red-600" />
                    </div>
                  </div>
                  <div className={`rounded-xl border p-3 text-xs ${cardBg}`}>
                    <div className="font-semibold">{activeLecture.title}</div>
                    <div className={`text-[11px] mt-1 ${mutedText}`}>
                      {activeLecture.channel} · ACTION_CLICK по ключу «{state.matchedToken}»
                    </div>
                  </div>
                </div>
              ) : (
                <div className="flex flex-col gap-2.5">
                  <div className={`text-xs ${mutedText}`}>
                    Сканирование rootInActiveWindow… (попытка {state.searchAttempt}/10)
                  </div>
                  {SIMULATED_YOUTUBE_FEED.map((item) => (
                    <div
                      key={item.id}
                      className={`rounded-xl border p-3 flex items-center justify-between gap-2 ${cardBg}`}
                    >
                      <div className="min-w-0">
                        <div className="text-xs font-semibold leading-snug">
                          {item.title}
                        </div>
                        <div className={`text-[11px] mt-0.5 ${mutedText}`}>
                          {item.channel} · {item.duration}
                        </div>
                      </div>
                      <span
                        className={`text-[11px] font-medium shrink-0 px-2 py-1 rounded-md ${
                          phoneDark
                            ? 'bg-slate-800 text-slate-200'
                            : 'bg-slate-100 text-slate-700'
                        }`}
                      >
                        {item.actionLabel}
                      </span>
                    </div>
                  ))}
                </div>
              )}
            </div>
          )}
        </div>

        {/* FULL-SCREEN TYPE_ACCESSIBILITY_OVERLAY (3dp colored border + top dark timer capsule) */}
        {overlayVisible && (
          <div
            data-testid="accessibility-lock-overlay"
            onClick={handleOverlaySurfaceClick}
            className="absolute inset-0 z-30 border-[3px] border-[#2563EB] rounded-[26px] cursor-not-allowed"
          >
            {/* Touch Intercept Ripple Feedback */}
            {ripple && (
              <span
                key={ripple.key}
                style={{ left: ripple.x - 18, top: ripple.y - 18 }}
                className="pointer-events-none absolute w-9 h-9 rounded-full border-2 border-blue-500/80 bg-blue-500/15 animate-ping"
              />
            )}

            {/* Compact Top Dark Timer Capsule with 3-second Hidden Emergency Reset */}
            <div className="flex justify-center pt-9">
              <button
                type="button"
                data-testid="overlay-timer-capsule"
                aria-label="Капсула таймера. Удерживайте 3 секунды для аварийного сброса"
                onClick={(e) => e.stopPropagation()}
                onPointerDown={startHold}
                onPointerUp={cancelHold}
                onPointerLeave={cancelHold}
                onPointerCancel={cancelHold}
                className="pointer-events-auto cursor-pointer bg-[#0F172A]/95 text-[#F8FAFC] border border-white/20 rounded-3xl px-4 py-2 shadow-lg flex flex-col items-center min-w-[164px] transition-transform active:scale-95"
              >
                <div className="flex items-center gap-2 text-xs">
                  <Clock className="w-3.5 h-3.5 text-slate-300 shrink-0" />
                  <span className="text-slate-300 whitespace-nowrap">
                    {state.phase === 'LOCKED_COUNTDOWN'
                      ? 'Режим лекции'
                      : state.phase === 'AUTO_LAUNCHING'
                        ? 'Поиск лекции…'
                        : 'Лекция идёт'}
                  </span>
                  {state.phase !== 'PLAYING_LOCKED' && (
                    <span
                      data-testid="overlay-countdown-value"
                      className="font-mono font-bold tabular-nums text-white"
                    >
                      {formatCountdown(state.remainingSeconds)}
                    </span>
                  )}
                </div>

                {isHolding && (
                  <div className="w-full h-1 bg-slate-700 rounded-full overflow-hidden mt-1.5">
                    <div
                      className="h-full bg-sky-400 transition-[width] duration-75"
                      style={{ width: `${holdProgress}%` }}
                    />
                  </div>
                )}
              </button>
            </div>
          </div>
        )}

        {/* Android Toast Notification */}
        {state.toastMessage && (
          <div
            role="status"
            data-testid="android-toast"
            className="absolute bottom-6 left-1/2 -translate-x-1/2 z-40 max-w-[85%] bg-slate-900/95 text-white text-xs px-4 py-2.5 rounded-full shadow-xl whitespace-nowrap truncate"
          >
            {state.toastMessage}
          </div>
        )}
      </div>
    </div>
  );
};
