package com.lecturemode.app.service

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import com.lecturemode.app.R
import com.lecturemode.app.automation.LectureNodeFinder
import com.lecturemode.app.automation.TargetAppLauncher
import com.lecturemode.app.overlay.LockOverlayManager
import com.lecturemode.app.state.LecturePhase
import com.lecturemode.app.state.LectureStateRepository
import com.lecturemode.app.state.ServiceCommand
import com.lecturemode.app.timer.LectureTimerController
import com.lecturemode.app.ui.MainActivity
import com.lecturemode.app.util.LectureLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Основная служба специальных возможностей (AccessibilityService) приложения «Режим лекции».
 *
 * Отвечает за:
 * 1. Автоматический запуск оверлея и таймера сразу после включения пользователем в настройках
 *    (если был установлен флаг отложенного автозапуска);
 * 2. Показ и управление полноэкранным защитным оверлеем [LockOverlayManager];
 * 3. Обратный отсчёт через [LectureTimerController];
 * 4. Запуск целевого приложения [TargetAppLauncher] без снятия защиты от нажатий
 *    и ограниченный по числу попыток поиск/нажатие лекции через [LectureNodeFinder];
 * 5. Гарантию безопасности: автоматическое снятие блокировки при любой ошибке или
 *    переходе пользователя в системные настройки Android.
 */
class LectureAccessibilityService : AccessibilityService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var overlayManager: LockOverlayManager
    private lateinit var timerController: LectureTimerController
    private lateinit var targetAppLauncher: TargetAppLauncher
    private val nodeFinder = LectureNodeFinder()

    private var commandCollectorJob: Job? = null
    private var autoSearchJob: Job? = null

    /** Время запуска текущей блокировки для защиты от ложного срабатывания при выходе из настроек */
    private var lockActivatedAtMs: Long = 0L

    /** Время последней событийной попытки поиска узла (защита от перегрузки главного потока) */
    private var lastEventSearchAtMs: Long = 0L

    /** Параметры активной сессии для событийного поиска */
    private var activeKeyword: String = ""
    private var activeTargetPackage: String = ""

    /**
     * Вызывается системой Android сразу после того, как пользователь включил службу в настройках.
     */
    override fun onServiceConnected() {
        super.onServiceConnected()
        LectureLogger.i(COMPONENT, "Служба LectureAccessibilityService подключена системой.")

        overlayManager = LockOverlayManager(
            context = this,
            onEmergencyResetTriggered = {
                stopSession(reason = "Скрытый аварийный сброс (удержание 3 сек)")
                showToast(getString(R.string.toast_emergency_reset))
            }
        )
        timerController = LectureTimerController(serviceScope)
        targetAppLauncher = TargetAppLauncher(this)

        LectureStateRepository.updateServiceConnected(true)
        observeCommands()

        // Ключевой сценарий по одной кнопке: если пользователь переходил в настройки
        // по нажатию «Запустить режим лекции», запускаем блокировку и таймер автоматически!
        if (LectureStateRepository.isPendingAutoStart()) {
            LectureLogger.i(COMPONENT, "Обнаружен отложенный автозапуск — стартуем режим лекции автоматически.")
            val currentState = LectureStateRepository.uiState.value
            LectureStateRepository.setPendingAutoStart(false)

            // Возвращаем пользователя из экрана настроек в MainActivity, чтобы не блокировать экран настроек
            bringMainActivityToFront()

            startSession(
                durationSeconds = currentState.durationPreset.durationSeconds,
                keyword = currentState.keyword,
                targetPackage = currentState.targetPackage
            )
        }
    }

    /**
     * Обработка событий окна Android:
     * 1. Никогда не блокируем системные настройки (если пользователь открыл Settings во время
     *    активной блокировки, оверлей автоматически снимается);
     * 2. Во время фазы AUTO_LAUNCHING используем события смены контента с троттлингом (350 мс)
     *    для более быстрого обнаружения нужного элемента без нагрузки на главный поток.
     */
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val packageName = event.packageName?.toString().orEmpty()
        if (packageName.isBlank()) return

        // Защита от блокировки системных настроек и возможности отключения службы
        val isOverlayShown = ::overlayManager.isInitialized && overlayManager.isShowing
        val elapsedSinceLock = System.currentTimeMillis() - lockActivatedAtMs
        if (isOverlayShown &&
            elapsedSinceLock > SETTINGS_EXIT_GRACE_MS &&
            SYSTEM_SETTINGS_PACKAGES.contains(packageName)
        ) {
            LectureLogger.w(
                COMPONENT,
                "Обнаружен переход в системные настройки ($packageName). Снимаем оверлей ради безопасности."
            )
            stopSession(reason = "Открыты системные настройки ($packageName)")
            showToast(getString(R.string.toast_settings_protection))
            return
        }

        // Если идёт фаза поиска лекции и пришло событие от целевого приложения — пробуем найти узел
        // не чаще одного раза в 350 мс, чтобы не нагружать UI-поток при быстрой перерисовке YouTube
        val now = System.currentTimeMillis()
        if (LectureStateRepository.uiState.value.phase == LecturePhase.AUTO_LAUNCHING &&
            packageName == activeTargetPackage &&
            autoSearchJob?.isActive == true &&
            now - lastEventSearchAtMs >= EVENT_SEARCH_THROTTLE_MS
        ) {
            lastEventSearchAtMs = now
            tryClickLectureNodeOnce()
        }
    }

    override fun onInterrupt() {
        LectureLogger.w(COMPONENT, "Служба прервана системой (onInterrupt). Снимаем блокировку.")
        stopSession(reason = "Прерывание службы системой (onInterrupt)")
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::overlayManager.isInitialized && overlayManager.isShowing) {
            overlayManager.onConfigurationChanged()
        }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        LectureLogger.w(COMPONENT, "Служба отвязана (onUnbind). Выполняем очистку ресурсов.")
        cleanupAll(markDisconnected = true)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        LectureLogger.i(COMPONENT, "Уничтожение службы (onDestroy).")
        cleanupAll(markDisconnected = true)
        serviceScope.cancel()
        super.onDestroy()
    }

    /**
     * Подписывается на поток команд от UI-слоя (запуск, перезапуск, немедленная остановка).
     */
    private fun observeCommands() {
        commandCollectorJob?.cancel()
        commandCollectorJob = serviceScope.launch {
            LectureStateRepository.commands.collect { command ->
                when (command) {
                    is ServiceCommand.StartSession -> {
                        startSession(
                            durationSeconds = command.durationSeconds,
                            keyword = command.keyword,
                            targetPackage = command.targetPackage
                        )
                    }

                    is ServiceCommand.StopSession -> {
                        stopSession(reason = command.reason)
                    }
                }
            }
        }
    }

    /**
     * Запускает или чисто перезапускает сессию блокировки и обратного отсчёта.
     */
    private fun startSession(
        durationSeconds: Long,
        keyword: String,
        targetPackage: String
    ) {
        try {
            // Корректно сбрасываем предыдущие задачи при повторном запуске
            cancelActiveJobs()
            activeKeyword = keyword.trim()
            activeTargetPackage = targetPackage
            lockActivatedAtMs = System.currentTimeMillis()

            val attached = overlayManager.show(initialRemainingSeconds = durationSeconds)
            if (!attached) {
                handleFatalError(getString(R.string.error_overlay_attach_failed))
                return
            }

            LectureStateRepository.updatePhase(
                phase = LecturePhase.LOCKED_COUNTDOWN,
                remainingSeconds = durationSeconds
            )

            timerController.start(
                durationSeconds = durationSeconds,
                onTick = { remaining ->
                    overlayManager.updateCountdown(remaining)
                    LectureStateRepository.updateRemainingSeconds(remaining)
                },
                onFinish = {
                    onTimerFinished()
                }
            )
        } catch (e: Exception) {
            LectureLogger.e(COMPONENT, "Непредвиденная ошибка при запуске режима лекции", e)
            handleFatalError(getString(R.string.error_overlay_attach_failed))
        }
    }

    /**
     * Вызывается по истечении таймера:
     * НЕ снимая защиту от нажатий, запускает целевое приложение и начинает ограниченный
     * по времени и попыткам поиск элемента лекции для автоматического нажатия.
     */
    private fun onTimerFinished() {
        LectureLogger.i(
            COMPONENT,
            "Таймер истёк. Запускаем целевое приложение '$activeTargetPackage' без снятия оверлея."
        )
        overlayManager.showSearchingState()
        LectureStateRepository.updatePhase(LecturePhase.AUTO_LAUNCHING, remainingSeconds = 0L)

        when (val result = targetAppLauncher.launch(activeTargetPackage)) {
            is TargetAppLauncher.LaunchResult.Failure -> {
                handleFatalError(
                    getString(R.string.error_target_app_not_found, activeTargetPackage)
                )
            }

            is TargetAppLauncher.LaunchResult.Success -> {
                startBoundedNodeSearch()
            }
        }
    }

    /**
     * Запускает строго ограниченный цикл поиска целевого элемента в [rootInActiveWindow].
     * Максимум [MAX_SEARCH_ATTEMPTS] попыток с интервалом [SEARCH_RETRY_DELAY_MS] мс —
     * бесконечные циклы полностью исключены.
     */
    private fun startBoundedNodeSearch() {
        autoSearchJob?.cancel()
        autoSearchJob = serviceScope.launch {
            // Даём целевому приложению время открыть основное окно
            delay(INITIAL_APP_LOAD_DELAY_MS)

            for (attempt in 1..MAX_SEARCH_ATTEMPTS) {
                if (!isActive) return@launch
                LectureLogger.d(
                    COMPONENT,
                    "Поиск элемента лекции: попытка $attempt из $MAX_SEARCH_ATTEMPTS (запрос='$activeKeyword')."
                )

                if (tryClickLectureNodeOnce()) {
                    return@launch
                }

                if (attempt < MAX_SEARCH_ATTEMPTS) {
                    delay(SEARCH_RETRY_DELAY_MS)
                }
            }

            // Если за отведённый лимит попыток элемент не найден — автоматически снимаем блокировку
            if (isActive && LectureStateRepository.uiState.value.phase == LecturePhase.AUTO_LAUNCHING) {
                handleFatalError(getString(R.string.error_target_node_not_found))
            }
        }
    }

    /**
     * Выполняет единичную безопасную попытку найти и нажать элемент в текущем окне.
     * Возвращает true, если клик выполнен успешно.
     */
    private fun tryClickLectureNodeOnce(): Boolean {
        return try {
            val root = rootInActiveWindow
            when (val result = nodeFinder.findAndClick(root, activeKeyword, activeTargetPackage)) {
                is LectureNodeFinder.SearchResult.Clicked -> {
                    autoSearchJob?.cancel()
                    autoSearchJob = null
                    overlayManager.showPlayingState()
                    LectureStateRepository.updatePhase(LecturePhase.PLAYING_LOCKED, remainingSeconds = 0L)
                    LectureLogger.i(
                        COMPONENT,
                        "Лекция запущена: нажат элемент '${result.label}' по ключу '${result.matchedToken}'."
                    )
                    showToast(getString(R.string.toast_lecture_started))
                    true
                }

                is LectureNodeFinder.SearchResult.NotFound -> false
            }
        } catch (e: Exception) {
            LectureLogger.e(COMPONENT, "Ошибка при анализе дерева окна", e)
            false
        }
    }

    /**
     * Немедленно останавливает режим лекции, отменяет таймер и поиск, снимает защитный оверлей.
     */
    private fun stopSession(reason: String) {
        LectureLogger.i(COMPONENT, "Остановка режима лекции: $reason")
        cancelActiveJobs()
        if (::overlayManager.isInitialized) {
            overlayManager.dismiss()
        }
        LectureStateRepository.setPendingAutoStart(false)
        LectureStateRepository.updatePhase(LecturePhase.IDLE, remainingSeconds = 0L)
    }

    /**
     * Обработка любой критической ошибки: гарантированно снимаем защитный оверлей,
     * записываем понятное сообщение в состояние и показываем Toast пользователю.
     */
    private fun handleFatalError(userMessage: String) {
        cancelActiveJobs()
        if (::overlayManager.isInitialized) {
            overlayManager.dismiss()
        }
        LectureStateRepository.reportError(userMessage)
        showToast(userMessage)
    }

    private fun cancelActiveJobs() {
        if (::timerController.isInitialized) {
            timerController.cancel()
        }
        autoSearchJob?.cancel()
        autoSearchJob = null
    }

    private fun cleanupAll(markDisconnected: Boolean) {
        cancelActiveJobs()
        commandCollectorJob?.cancel()
        commandCollectorJob = null
        if (::overlayManager.isInitialized) {
            overlayManager.dismiss()
        }
        if (markDisconnected) {
            val wasRunning = LectureStateRepository.uiState.value.isOverlayActive
            LectureStateRepository.updateServiceConnected(false)
            if (wasRunning) {
                LectureStateRepository.reportError(getString(R.string.error_service_disconnected))
            }
        }
    }

    private fun bringMainActivityToFront() {
        try {
            val intent = Intent(this, MainActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                )
            }
            startActivity(intent)
        } catch (e: Exception) {
            LectureLogger.w(COMPONENT, "Не удалось вернуть MainActivity на передний план: ${e.message}")
        }
    }

    private fun showToast(message: String) {
        mainHandler.post {
            Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
        }
    }

    companion object {
        private const val COMPONENT = "AccessibilityService"

        /** Начальная задержка после отправки Intent запуска целевого приложения */
        private const val INITIAL_APP_LOAD_DELAY_MS = 1_400L

        /** Интервал между ограниченными попытками поиска элемента в интерфейсе */
        private const val SEARCH_RETRY_DELAY_MS = 850L

        /** Минимальный интервал между событийными проходами поиска (защита UI-потока) */
        private const val EVENT_SEARCH_THROTTLE_MS = 350L

        /** Максимальное число попыток поиска (исключает бесконечный цикл) */
        private const val MAX_SEARCH_ATTEMPTS = 10

        /** Задержка после автозапуска из настроек, чтобы системный экран настроек успел закрыться */
        private const val SETTINGS_EXIT_GRACE_MS = 2_000L

        /** Пакеты системных настроек, которые приложение никогда не должно блокировать */
        private val SYSTEM_SETTINGS_PACKAGES = setOf(
            "com.android.settings",
            "com.samsung.android.settings",
            "com.miui.securitycenter",
            "com.coloros.safecenter"
        )
    }
}
