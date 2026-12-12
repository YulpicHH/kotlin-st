import React from 'react';
import { ArrowRight, CheckCircle2, ShieldAlert, Terminal } from 'lucide-react';

interface GuideViewProps {
  onOpenWorkflowCode: () => void;
}

export const GuideView: React.FC<GuideViewProps> = ({ onOpenWorkflowCode }) => {
  return (
    <div className="max-w-4xl mx-auto space-y-8">
      {/* Header */}
      <div className="border-b border-slate-200 dark:border-slate-800 pb-6">
        <h1 className="text-2xl font-bold tracking-tight text-slate-900 dark:text-slate-100">
          Сборка APK через GitHub Actions и установка на Android
        </h1>
        <p className="text-sm text-slate-600 dark:text-slate-400 mt-2 leading-relaxed">
          Проект полностью готов к автоматической сборке на GitHub: добавлен workflow{' '}
          <code className="font-mono text-xs px-1.5 py-0.5 rounded bg-slate-100 dark:bg-slate-800">
            .github/workflows/android-build.yml
          </code>
          , пройдены статические проверки всех XML-ресурсов, ViewBinding и манифеста.
        </p>
      </div>

      {/* Step-by-step GitHub Actions */}
      <section className="space-y-4">
        <div className="flex items-center justify-between gap-4">
          <h2 className="text-lg font-semibold text-slate-900 dark:text-slate-100">
            01. Как получить готовый app-debug.apk через GitHub Actions
          </h2>
          <button
            type="button"
            onClick={onOpenWorkflowCode}
            className="text-xs font-medium text-blue-700 dark:text-blue-400 hover:underline flex items-center gap-1 whitespace-nowrap shrink-0"
          >
            <span>Открыть YAML workflow</span>
            <ArrowRight className="w-3.5 h-3.5" />
          </button>
        </div>

        <ol className="space-y-3 text-sm text-slate-700 dark:text-slate-300">
          <li className="rounded-xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-4 flex gap-3">
            <span className="font-mono font-semibold text-blue-700 dark:text-blue-400 shrink-0">
              1.
            </span>
            <div>
              <div className="font-semibold text-slate-900 dark:text-slate-100">
                Отправьте проект на GitHub
              </div>
              <p className="text-xs text-slate-600 dark:text-slate-400 mt-1 leading-relaxed">
                Нажмите кнопку <strong>Save to GitHub</strong> на верхней панели AI Studio
                и отправьте изменения в ветку <code className="font-mono">main</code> или{' '}
                <code className="font-mono">master</code>.
              </p>
            </div>
          </li>

          <li className="rounded-xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-4 flex gap-3">
            <span className="font-mono font-semibold text-blue-700 dark:text-blue-400 shrink-0">
              2.
            </span>
            <div>
              <div className="font-semibold text-slate-900 dark:text-slate-100">
                Дождитесь завершения workflow «Android Debug APK Build»
              </div>
              <p className="text-xs text-slate-600 dark:text-slate-400 mt-1 leading-relaxed">
                Во вкладке <strong>Actions</strong> автоматически запустятся установка JDK
                17, Gradle 8.11.1, проверка Android SDK 35, модульные тесты{' '}
                <code className="font-mono">testDebugUnitTest</code> и сборка{' '}
                <code className="font-mono">assembleDebug</code>.
              </p>
            </div>
          </li>

          <li className="rounded-xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-4 flex gap-3">
            <span className="font-mono font-semibold text-blue-700 dark:text-blue-400 shrink-0">
              3.
            </span>
            <div>
              <div className="font-semibold text-slate-900 dark:text-slate-100">
                Скачайте артефакт lecture-mode-debug-apk
              </div>
              <p className="text-xs text-slate-600 dark:text-slate-400 mt-1 leading-relaxed">
                Внизу страницы завершённого запуска откройте блок <strong>Artifacts</strong>{' '}
                и скачайте архив с файлом{' '}
                <code className="font-mono">app/build/outputs/apk/debug/app-debug.apk</code>.
              </p>
            </div>
          </li>
        </ol>
      </section>

      {/* ADB & Local Commands */}
      <section className="space-y-3">
        <h2 className="text-lg font-semibold text-slate-900 dark:text-slate-100 flex items-center gap-2">
          <Terminal className="w-4 h-4 text-slate-500" />
          <span>02. Установка и отладка через ADB</span>
        </h2>
        <div className="rounded-xl border border-slate-200 dark:border-slate-800 bg-slate-950 text-slate-100 p-4 font-mono text-xs space-y-2 overflow-x-auto">
          <div className="text-slate-400"># Установка собранного APK на Android 10+</div>
          <div>adb install -r app/build/outputs/apk/debug/app-debug.apk</div>
          <div className="text-slate-400 pt-2">
            # Просмотр логов работы службы, оверлея и поиска элементов
          </div>
          <div>adb logcat -s LectureMode</div>
        </div>
      </section>

      {/* Known Limitations & Safety */}
      <section className="grid grid-cols-1 md:grid-cols-3 gap-4">
        <div className="rounded-xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-5 space-y-2">
          <div className="flex items-center gap-2 text-sm font-semibold text-slate-900 dark:text-slate-100">
            <CheckCircle2 className="w-4 h-4 text-blue-600 shrink-0" />
            <span>Android 10–12 (включая Android 11)</span>
          </div>
          <p className="text-xs text-slate-600 dark:text-slate-400 leading-relaxed">
            Ограниченные настройки не требуются: сразу включите службу в разделе{' '}
            <strong>«Скачанные сервисы»</strong>. Поддерживаются многооконный поиск{' '}
            <code className="font-mono">windows</code>, обход BAL через{' '}
            <code className="font-mono">PendingIntent</code> и резервный слой{' '}
            <code className="font-mono">TYPE_APPLICATION_OVERLAY</code>.
          </p>
        </div>

        <div className="rounded-xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-5 space-y-2">
          <div className="flex items-center gap-2 text-sm font-semibold text-slate-900 dark:text-slate-100">
            <ShieldAlert className="w-4 h-4 text-amber-600 shrink-0" />
            <span>Android 13–15 Restricted Settings</span>
          </div>
          <p className="text-xs text-slate-600 dark:text-slate-400 leading-relaxed">
            При ручной установке APK на Android 13–15 система может заблокировать тумблер
            AccessibilityService. Откройте{' '}
            <strong>Настройки → Приложения → Режим лекции → Меню (⋮) → Разрешить ограниченные настройки</strong>,
            затем включите службу.
          </p>
        </div>

        <div className="rounded-xl border border-slate-200 dark:border-slate-800 bg-white dark:bg-slate-900 p-5 space-y-2">
          <div className="flex items-center gap-2 text-sm font-semibold text-slate-900 dark:text-slate-100">
            <CheckCircle2 className="w-4 h-4 text-emerald-600 shrink-0" />
            <span>Гарантии безопасности блокировки</span>
          </div>
          <p className="text-xs text-slate-600 dark:text-slate-400 leading-relaxed">
            Удерживайте тёмную капсулу таймера 3 секунды для скрытого аварийного сброса.
            При открытии системных настроек Android или ошибке поиска (лимит 10 попыток)
            защитный оверлей снимается автоматически.
          </p>
        </div>
      </section>
    </div>
  );
};
