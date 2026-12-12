import React, { useEffect, useRef, useState } from 'react';
import { ArrowLeft, Clock, Play, Tv } from 'lucide-react';
import {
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
  onPrimaryLaunch: () => void;
  onToggleService: (enabled: boolean) => void;
  onReturnToMain: () => void;
  onBlockedTap: (x: number, y: number) => void;
  onEmergencyReset: () => void;
}

export const AndroidDeviceSimulator: React.FC<AndroidDeviceSimulatorProps> = ({
  state,
  phoneDark,
  landscape,
  onPrimaryLaunch,
  onToggleService,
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

  const activeVideo = SIMULATED_YOUTUBE_FEED.find(
    (item) => item.id === state.activeLectureId,
  );

  const surfaceBg = phoneDark ? 'bg-[#0B1120] text-[#F1F5F9]' : 'bg-[#F8FAFC] text-[#0F172A]';
  const cardBg = phoneDark
    ? 'bg-[#111827] border-[#1E293B]'
    : 'bg-white border-[#E2E8F0]';
  const mutedText = phoneDark ? 'text-[#94A3B8]' : 'text-[#475569]';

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
          className={`relative h-[calc(100%-70px)] overflow-y-auto ${
            landscape ? 'px-6 py-3' : 'px-6 py-4'
          }`}
        >
          {/* SCREEN 1: MainActivity — ONLY the single "Начать проверку" button */}
          {state.screen === 'MAIN_ACTIVITY' && (
            <div className="flex h-full items-center justify-center">
              <button
                type="button"
                data-testid="btn-start-check"
                onClick={onPrimaryLaunch}
                className={`w-full h-14 rounded-2xl font-semibold text-base flex items-center justify-center transition-colors whitespace-nowrap ${
                  phoneDark
                    ? 'bg-[#60A5FA] text-[#0F172A] hover:bg-[#93C5FD]'
                    : 'bg-[#1D4ED8] text-white hover:bg-[#1E40AF]'
                }`}
              >
                Начать проверку
              </button>
            </div>
          )}

          {/* SCREEN 2: System Settings.ACTION_ACCESSIBILITY_SETTINGS */}
          {state.screen === 'ACCESSIBILITY_SETTINGS' && (
            <div className="flex flex-col h-full gap-4">
              <div className="flex items-center gap-3">
                <button
                  type="button"
                  aria-label="Назад"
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
                    <div className="text-sm font-semibold">Проверка</div>
                  </div>
                  <button
                    type="button"
                    role="switch"
                    aria-checked={state.isServiceEnabled}
                    aria-label="Включить службу Проверка"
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
              </div>
            </div>
          )}

          {/* SCREEN 3: Target App */}
          {state.screen === 'YOUTUBE' && (
            <div className="flex flex-col h-full gap-3">
              <div className="flex items-center justify-between pt-8">
                <div className="flex items-center gap-2">
                  <div className="w-7 h-5 rounded-md bg-red-600 flex items-center justify-center">
                    <Play className="w-3 h-3 text-white fill-white" />
                  </div>
                  <span className="text-sm font-bold tracking-tight">YouTube</span>
                </div>
              </div>

              {state.phase === 'PLAYING_LOCKED' && activeVideo ? (
                <div className="flex flex-col gap-3">
                  <div className="rounded-2xl overflow-hidden bg-slate-950 text-white border border-slate-800">
                    <div className="aspect-video bg-gradient-to-br from-slate-900 via-blue-950 to-slate-900 flex flex-col items-center justify-center p-4 text-center">
                      <Tv className="w-8 h-8 text-blue-400 mb-2" />
                      <div className="text-xs font-semibold leading-snug">
                        {activeVideo.title}
                      </div>
                      <div className="text-[11px] text-slate-400 mt-1 font-mono tabular-nums">
                        Воспроизведение · 00:04 / {activeVideo.duration}
                      </div>
                    </div>
                    <div className="h-1 bg-slate-800">
                      <div className="h-full w-1/4 bg-red-600" />
                    </div>
                  </div>
                </div>
              ) : (
                <div className="flex flex-col gap-2.5">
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

        {/* Android System Navigation Bar (hidden in immersive mode while locked) */}
        <div
          aria-hidden="true"
          className={`h-9 px-12 flex items-center justify-between transition-opacity duration-200 ${
            overlayVisible ? 'opacity-0 pointer-events-none' : 'opacity-60'
          }`}
        >
          <span className="w-3 h-3 border-l-2 border-b-2 border-current rotate-45" />
          <span className="w-3.5 h-3.5 rounded-full border-2 border-current" />
          <span className="w-3 h-3 rounded-[2px] border-2 border-current" />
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
                aria-label="Капсула таймера"
                onClick={(e) => e.stopPropagation()}
                onPointerDown={startHold}
                onPointerUp={cancelHold}
                onPointerLeave={cancelHold}
                onPointerCancel={cancelHold}
                className="pointer-events-auto cursor-pointer bg-[#0F172A]/95 text-[#F8FAFC] border border-white/20 rounded-3xl px-4 py-2 shadow-lg flex flex-col items-center min-w-[140px] transition-transform active:scale-95"
              >
                <div className="flex items-center gap-2 text-xs">
                  <Clock className="w-3.5 h-3.5 text-slate-300 shrink-0" />
                  <span className="text-slate-300 whitespace-nowrap">
                    {state.phase === 'AUTO_LAUNCHING' ? 'Проверка…' : 'Проверка'}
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
