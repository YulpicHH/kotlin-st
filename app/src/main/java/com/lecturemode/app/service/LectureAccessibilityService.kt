package com.lecturemode.app.service

import android.accessibilityservice.AccessibilityService
import android.app.PendingIntent
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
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
 * Основная служба специальных возможностей (AccessibilityService).
 *
 * Полная совместимость с Android 10–15 (API 29–35):
 * 1. Мгновенная блокировка экрана полноэкранным слоем [LockOverlayManager] сразу после нажатия
 *    «Начать проверку» или включения службы в системных настройках;
 * 2. Немедленное закрытие системных настроек телефона после старта проверки;
 * 3. Блокировка аппаратных/навигационных клавиш (Back, Recents/Вкладки, Menu) через [onKeyEvent]
 *    и автоматическое закрытие экрана недавних приложений (вкладок), шторки уведомлений и настроек
 *    при любой попытке взаимодействия во время активной блокировки;
 * 4. Автоматический запуск целевого приложения по таймеру и ограниченный поиск элемента;
 * 5. Скрытый аварийный выход по непрерывному удержанию верхней капсулы 3 секунды.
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
    private var settingsCloseJob: Job? = null

    /** Время последней событийной попытки поиска узла */
    private var lastEventSearchAtMs: Long = 0L

    /** Троттлинг принудительного закрытия вкладок/шторки/настроек во время блокировки */
    private var lastGuardActionAtMs: Long = 0L

    /** Параметры активной сессии */
    private var activeKeyword: String = ""
    private var activeTargetPackage: String = ""

    /**
     * Вызывается системой Android сразу после включения службы в настройках.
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

        // Автозапуск сразу после включения службы в системных настройках:
        // мгновенно ставим блокировку экрана и закрываем настройки телефона.
        if (LectureStateRepository.isPendingAutoStart()) {
            LectureLogger.i(COMPONENT, "Обнаружен отложенный автозапуск — блокируем экран и закрываем настройки.")
            val currentState = LectureStateRepository.uiState.value
            LectureStateRepository.setPendingAutoStart(false)

            startSession(
                durationSeconds = currentState.durationPreset.durationSeconds,
                keyword = currentState.keyword,
                targetPackage = currentState.targetPackage,
                closeSettingsImmediately = true
            )
        }
    }

    /**
     * Перехватывает аппаратные и навигационные клавиши (Назад, Вкладки/Recents, Меню, Громкость)
     * на системном уровне InputDispatcher, пока активен защитный оверлей.
     */
    override fun onKeyEvent(event: KeyEvent?): Boolean {
        val isOverlayShown = ::overlayManager.isInitialized && overlayManager.isShowing
        if (!isOverlayShown || event == null) {
            return super.onKeyEvent(event)
        }

        // Блокируем навигационные и системные клавиши (кроме кнопки питания — она обрабатывается ядром)
        return when (event.keyCode) {
            KeyEvent.KEYCODE_BACK,
            KeyEvent.KEYCODE_APP_SWITCH,
            KeyEvent.KEYCODE_HOME,
            KeyEvent.KEYCODE_MENU,
            KeyEvent.KEYCODE_SEARCH,
            KeyEvent.KEYCODE_ASSIST,
            KeyEvent.KEYCODE_VOICE_ASSIST,
            KeyEvent.KEYCODE_VOLUME_UP,
            KeyEvent.KEYCODE_VOLUME_DOWN,
            KeyEvent.KEYCODE_VOLUME_MUTE -> {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    LectureLogger.d(COMPONENT, "Перехвачена и заблокирована системная клавиша: ${event.keyCode}")
                    overlayManager.reinforceLock()
                }
                true
            }

            else -> true
        }
    }

    /**
     * Отслеживает события окон Android во время активной блокировки:
     * 1. Любая попытка открыть вкладки (Recents/Overview), шторку уведомлений или настройки телефона
     *    мгновенно пресекается — экран остаётся заблокированным, закрыть вкладки невозможно;
     * 2. Во время фазы AUTO_LAUNCHING помогает быстрее найти целевой элемент в окне приложения.
     */
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val packageName = event.packageName?.toString().orEmpty()
        val className = event.className?.toString().orEmpty()
        if (packageName.isBlank()) return

        val isOverlayShown = ::overlayManager.isInitialized && overlayManager.isShowing
        val now = System.currentTimeMillis()

        // Во время активной блокировки пресекаем любые попытки открыть настройки, вкладки (Recents) или шторку
        if (isOverlayShown && isBlockedSystemSurface(packageName, className)) {
            if (now - lastGuardActionAtMs >= GUARD_ACTION_THROTTLE_MS) {
                lastGuardActionAtMs = now
                LectureLogger.w(
                    COMPONENT,
                    "Заблокирована попытка перехода в системный экран ($packageName / $className) — закрываем."
                )
                dismissSystemSurfaceAndRestoreApp(packageName, className)
            }
            return
        }

        // Во время фазы поиска пробуем нажать целевой элемент при обновлении окна приложения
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
     * Подписывается на поток команд от UI-слоя.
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
                            targetPackage = command.targetPackage,
                            closeSettingsImmediately = true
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
     * Мгновенно включает полноэкранную блокировку касаний/клавиш, закрывает настройки телефона
     * и запускает обратный отсчёт.
     */
    private fun startSession(
        durationSeconds: Long,
        keyword: String,
        targetPackage: String,
        closeSettingsImmediately: Boolean
    ) {
        try {
            cancelActiveJobs()
            activeKeyword = keyword.trim()
            activeTargetPackage = targetPackage

            // 1. Первым действием ставим полноэкранный блокирующий оверлей (0 задержек)
            val attached = overlayManager.show(initialRemainingSeconds = durationSeconds)
            if (!attached) {
                handleFatalError(getString(R.string.error_overlay_attach_failed))
                return
            }

            LectureStateRepository.updatePhase(
                phase = LecturePhase.LOCKED_COUNTDOWN,
                remainingSeconds = durationSeconds
            )

            // 2. Сразу закрываем настройки телефона и сворачиваем системные панели
            if (closeSettingsImmediately) {
                closePhoneSettingsNow()
            }

            // 3. Запускаем обратный отсчёт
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
            LectureLogger.e(COMPONENT, "Непредвиденная ошибка при запуске проверки", e)
            handleFatalError(getString(R.string.error_overlay_attach_failed))
        }
    }

    /**
     * Немедленно закрывает системные настройки телефона (если они открыты или находятся под экраном)
     * и возвращает приложение на передний план под защитным оверлеем.
     */
    private fun closePhoneSettingsNow() {
        settingsCloseJob?.cancel()
        settingsCloseJob = serviceScope.launch {
            dismissNotificationShadeCompat()

            // Если в активных окнах присутствуют системные настройки — последовательно закрываем их
            if (isAnySettingsWindowVisible()) {
                LectureLogger.i(COMPONENT, "Обнаружены открытые настройки телефона — закрываем немедленно.")
                repeat(3) {
                    if (!isActive || !isAnySettingsWindowVisible()) return@repeat
                    performGlobalAction(GLOBAL_ACTION_BACK)
                    delay(140L)
                }
                if (isActive && isAnySettingsWindowVisible()) {
                    // Гарантированный выход из многоуровневых настроек на Android 10–15
                    performGlobalAction(GLOBAL_ACTION_HOME)
                    delay(160L)
                }
            }

            // Возвращаем наш заблокированный экран на передний план и усиливаем иммерсивный режим
            bringMainActivityToFront()
            if (::overlayManager.isInitialized && overlayManager.isShowing) {
                overlayManager.reinforceLock()
            }
        }
    }

    /**
     * Проверяет, принадлежит ли событие системным настройкам, экрану вкладок (Recents)
     * или шторке уведомлений, взаимодействие с которыми запрещено во время проверки.
     */
    private fun isBlockedSystemSurface(packageName: String, className: String): Boolean {
        if (SYSTEM_SETTINGS_PACKAGES.contains(packageName)) {
            return true
        }
        val lowerClass = className.lowercase()
        val isRecentsOrOverview = lowerClass.contains("recents") ||
            lowerClass.contains("overview") ||
            lowerClass.contains("taskswitcher") ||
            lowerClass.contains("quickstep")
        if (isRecentsOrOverview) {
            return true
        }
        if (packageName == "com.android.systemui") {
            val isShadeOrPanel = lowerClass.contains("shade") ||
                lowerClass.contains("statusbar") ||
                lowerClass.contains("quicksettings") ||
                lowerClass.contains("panel") ||
                lowerClass.contains("recents") ||
                lowerClass.contains("globalactions") ||
                lowerClass.contains("power") ||
                lowerClass.contains("framelayout")
            return isShadeOrPanel
        }
        // Во время фазы ожидания таймера также не позволяем уйти на рабочий стол или в другой лаунчер
        val phase = LectureStateRepository.uiState.value.phase
        if (phase == LecturePhase.LOCKED_COUNTDOWN &&
            packageName != this.packageName &&
            LAUNCHER_HINTS.any { packageName.lowercase().contains(it) }
        ) {
            return true
        }
        return false
    }

    /**
     * Немедленно закрывает меню вкладок (Recents), шторку уведомлений или настройки телефона
     * и возвращает заблокированное приложение на передний план.
     */
    private fun dismissSystemSurfaceAndRestoreApp(packageName: String, className: String) {
        val lowerClass = className.lowercase()
        if (packageName == "com.android.systemui" &&
            (lowerClass.contains("shade") || lowerClass.contains("statusbar") || lowerClass.contains("quicksettings"))
        ) {
            dismissNotificationShadeCompat()
        } else {
            performGlobalAction(GLOBAL_ACTION_BACK)
        }

        val phase = LectureStateRepository.uiState.value.phase
        if (phase == LecturePhase.LOCKED_COUNTDOWN) {
            bringMainActivityToFront()
        } else if (phase == LecturePhase.AUTO_LAUNCHING || phase == LecturePhase.PLAYING_LOCKED) {
            if (activeTargetPackage.isNotBlank()) {
                targetAppLauncher.launch(activeTargetPackage)
            }
        }
        if (::overlayManager.isInitialized && overlayManager.isShowing) {
            overlayManager.reinforceLock()
        }
    }

    /**
     * Закрывает шторку уведомлений (совместимо с Android 10–15).
     */
    private fun dismissNotificationShadeCompat() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
            } else {
                @Suppress("DEPRECATION")
                sendBroadcast(Intent(Intent.ACTION_CLOSE_SYSTEM_DIALOGS))
            }
        } catch (e: Exception) {
            LectureLogger.d(COMPONENT, "Не удалось свернуть системную шторку: ${e.message}")
        }
    }

    /**
     * Проверяет, открыто ли сейчас окно системных настроек в активном стеке окон.
     */
    private fun isAnySettingsWindowVisible(): Boolean {
        val activePkg = rootInActiveWindow?.packageName?.toString().orEmpty()
        if (SYSTEM_SETTINGS_PACKAGES.contains(activePkg)) return true

        return try {
            windows.orEmpty().any { win ->
                val pkg = win.root?.packageName?.toString().orEmpty()
                SYSTEM_SETTINGS_PACKAGES.contains(pkg)
            }
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Вызывается по истечении таймера: не снимая защиту от нажатий, запускает целевое приложение.
     */
    private fun onTimerFinished() {
        LectureLogger.i(
            COMPONENT,
            "Таймер истёк. Запускаем целевое приложение '$activeTargetPackage' без снятия оверлея."
        )
        overlayManager.showSearchingState()
        LectureStateRepository.updatePhase(LecturePhase.AUTO_LAUNCHING, remainingSeconds = 0L)

        when (targetAppLauncher.launch(activeTargetPackage)) {
            is TargetAppLauncher.LaunchResult.Failure -> {
                handleFatalError(getString(R.string.error_target_app_not_found))
            }

            is TargetAppLauncher.LaunchResult.Success -> {
                startBoundedNodeSearch()
            }
        }
    }

    /**
     * Запускает строго ограниченный цикл поиска целевого элемента в окнах интерфейса.
     */
    private fun startBoundedNodeSearch() {
        autoSearchJob?.cancel()
        autoSearchJob = serviceScope.launch {
            delay(INITIAL_APP_LOAD_DELAY_MS)

            for (attempt in 1..MAX_SEARCH_ATTEMPTS) {
                if (!isActive) return@launch
                LectureLogger.d(
                    COMPONENT,
                    "Поиск элемента: попытка $attempt из $MAX_SEARCH_ATTEMPTS."
                )

                if (tryClickLectureNodeOnce()) {
                    return@launch
                }

                if (attempt < MAX_SEARCH_ATTEMPTS) {
                    delay(SEARCH_RETRY_DELAY_MS)
                }
            }

            if (isActive && LectureStateRepository.uiState.value.phase == LecturePhase.AUTO_LAUNCHING) {
                handleFatalError(getString(R.string.error_target_node_not_found))
            }
        }
    }

    /**
     * Возвращает корневой узел целевого приложения (с многооконным обходом для Android 10–15).
     */
    private fun resolveTargetWindowRoot(): AccessibilityNodeInfo? {
        val activeRoot = rootInActiveWindow
        val activePkg = activeRoot?.packageName?.toString().orEmpty()
        if (activeRoot != null && (activeTargetPackage.isBlank() || activePkg == activeTargetPackage)) {
            return activeRoot
        }

        try {
            val allWindows = windows.orEmpty()
            for (window in allWindows) {
                if (window.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
                val windowRoot = window.root ?: continue
                val pkg = windowRoot.packageName?.toString().orEmpty()
                if (pkg == activeTargetPackage) {
                    LectureLogger.d(
                        COMPONENT,
                        "Целевое окно '$pkg' найдено через getWindows() (rootInActiveWindow='$activePkg')."
                    )
                    return windowRoot
                }
            }
        } catch (e: Exception) {
            LectureLogger.w(COMPONENT, "Не удалось получить список окон getWindows(): ${e.message}")
        }

        return activeRoot
    }

    /**
     * Выполняет единичную безопасную попытку найти и нажать элемент в целевом окне.
     */
    private fun tryClickLectureNodeOnce(): Boolean {
        return try {
            val root = resolveTargetWindowRoot()
            when (val result = nodeFinder.findAndClick(root, activeKeyword, activeTargetPackage)) {
                is LectureNodeFinder.SearchResult.Clicked -> {
                    autoSearchJob?.cancel()
                    autoSearchJob = null
                    overlayManager.showPlayingState()
                    LectureStateRepository.updatePhase(LecturePhase.PLAYING_LOCKED, remainingSeconds = 0L)
                    LectureLogger.i(
                        COMPONENT,
                        "Действие выполнено: нажат элемент '${result.label}' по ключу '${result.matchedToken}'."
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
     * Останавливает сессию и снимает защитный оверлей.
     */
    private fun stopSession(reason: String) {
        LectureLogger.i(COMPONENT, "Остановка проверки: $reason")
        cancelActiveJobs()
        if (::overlayManager.isInitialized) {
            overlayManager.dismiss()
        }
        LectureStateRepository.setPendingAutoStart(false)
        LectureStateRepository.updatePhase(LecturePhase.IDLE, remainingSeconds = 0L)
    }

    /**
     * Обработка ошибки: снимаем оверлей и уведомляем пользователя.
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
        settingsCloseJob?.cancel()
        settingsCloseJob = null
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

    /**
     * Возвращает MainActivity на передний план (с резервным PendingIntent для Android 11+).
     */
    private fun bringMainActivityToFront() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
            )
        }
        try {
            startActivity(intent)
        } catch (e: Exception) {
            LectureLogger.w(COMPONENT, "startActivity(MainActivity) отклонена (${e.message}), пробуем PendingIntent.")
            try {
                PendingIntent.getActivity(
                    this,
                    RETURN_MAIN_REQUEST_CODE,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                ).send()
            } catch (pendingError: Exception) {
                LectureLogger.w(COMPONENT, "PendingIntent возврата не сработал: ${pendingError.message}")
            }
        }
    }

    private fun showToast(message: String) {
        mainHandler.post {
            Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
        }
    }

    companion object {
        private const val COMPONENT = "AccessibilityService"
        private const val RETURN_MAIN_REQUEST_CODE = 1043

        private const val INITIAL_APP_LOAD_DELAY_MS = 1_400L
        private const val SEARCH_RETRY_DELAY_MS = 850L
        private const val EVENT_SEARCH_THROTTLE_MS = 350L
        private const val GUARD_ACTION_THROTTLE_MS = 280L
        private const val MAX_SEARCH_ATTEMPTS = 10

        /** Пакеты системных настроек, которые закрываются сразу после старта проверки */
        private val SYSTEM_SETTINGS_PACKAGES = setOf(
            "com.android.settings",
            "com.samsung.android.settings",
            "com.miui.securitycenter",
            "com.coloros.safecenter",
            "com.oplus.safecenter",
            "com.huawei.systemmanager",
            "com.vivo.permissionmanager"
        )

        /** Подстроки пакетов системных лаунчеров / экрана вкладок */
        private val LAUNCHER_HINTS = listOf(
            "launcher",
            "trebuchet",
            "miui.home",
            "sec.android.app.launcher",
            "huawei.android.launcher"
        )
    }
}
