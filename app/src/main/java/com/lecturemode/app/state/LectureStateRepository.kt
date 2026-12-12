package com.lecturemode.app.state

import com.lecturemode.app.data.LecturePreferences
import com.lecturemode.app.util.LectureLogger
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Единый потокобезопасный репозиторий состояния процесса приложения.
 * Связывает MainActivity/MainViewModel и LectureAccessibilityService без прямых
 * ссылок на Activity или утечек памяти при повороте экрана.
 */
object LectureStateRepository {

    private const val COMPONENT = "StateRepo"

    private val _uiState = MutableStateFlow(LectureUiState())
    val uiState: StateFlow<LectureUiState> = _uiState.asStateFlow()

    private val _commands = MutableSharedFlow<ServiceCommand>(
        extraBufferCapacity = 8,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val commands: SharedFlow<ServiceCommand> = _commands.asSharedFlow()

    @Volatile
    private var preferences: LecturePreferences? = null

    /**
     * Инициализирует репозиторий сохранёнными настройками при старте процесса Application.
     */
    fun initialize(prefs: LecturePreferences) {
        preferences = prefs
        _uiState.update { current ->
            current.copy(
                durationPreset = prefs.durationPreset,
                keyword = prefs.lectureKeyword,
                targetPackage = prefs.targetPackage,
                phase = if (prefs.pendingAutoStart && current.phase == LecturePhase.IDLE) {
                    LecturePhase.WAITING_FOR_SERVICE
                } else {
                    current.phase
                }
            )
        }
        LectureLogger.i(
            COMPONENT,
            "Репозиторий инициализирован: preset=${prefs.durationPreset}, keyword='${prefs.lectureKeyword}', target=${prefs.targetPackage}"
        )
    }

    /** Обновляет выбранную длительность и сохраняет её в SharedPreferences */
    fun updateDurationPreset(preset: DurationPreset) {
        preferences?.durationPreset = preset
        _uiState.update { it.copy(durationPreset = preset) }
    }

    /** Обновляет ключевое слово поиска лекции и сохраняет его в SharedPreferences */
    fun updateKeyword(keyword: String) {
        preferences?.lectureKeyword = keyword
        _uiState.update { it.copy(keyword = keyword) }
    }

    /** Сохраняет флаг отложенного автозапуска после перехода в системные настройки */
    fun setPendingAutoStart(pending: Boolean) {
        preferences?.pendingAutoStart = pending
        if (pending) {
            _uiState.update {
                it.copy(
                    phase = LecturePhase.WAITING_FOR_SERVICE,
                    errorMessage = null
                )
            }
            LectureLogger.i(COMPONENT, "Включён флаг отложенного автозапуска (ожидание службы)")
        } else if (_uiState.value.phase == LecturePhase.WAITING_FOR_SERVICE) {
            _uiState.update { it.copy(phase = LecturePhase.IDLE) }
        }
    }

    /** Возвращает текущее значение флага отложенного автозапуска */
    fun isPendingAutoStart(): Boolean = preferences?.pendingAutoStart == true

    /** Обновляет признак включения службы в системных настройках */
    fun updateServiceEnabledInSettings(enabled: Boolean) {
        _uiState.update { it.copy(isServiceEnabledInSettings = enabled) }
    }

    /** Обновляет признак активного подключения LectureAccessibilityService */
    fun updateServiceConnected(connected: Boolean) {
        _uiState.update { current ->
            current.copy(
                isServiceConnected = connected,
                isServiceEnabledInSettings = if (connected) true else current.isServiceEnabledInSettings
            )
        }
        LectureLogger.i(COMPONENT, "Статус подключения AccessibilityService: connected=$connected")
    }

    /** Переводит режим в указанную фазу с обновлением оставшихся секунд */
    fun updatePhase(phase: LecturePhase, remainingSeconds: Long = _uiState.value.remainingSeconds) {
        _uiState.update {
            it.copy(
                phase = phase,
                remainingSeconds = remainingSeconds,
                errorMessage = if (phase == LecturePhase.ERROR) it.errorMessage else null
            )
        }
    }

    /** Обновляет счётчик оставшихся секунд во время работы таймера */
    fun updateRemainingSeconds(seconds: Long) {
        _uiState.update { it.copy(remainingSeconds = seconds.coerceAtLeast(0L)) }
    }

    /** Фиксирует ошибку, сбрасывает таймер и сохраняет понятное сообщение пользователю */
    fun reportError(message: String) {
        preferences?.pendingAutoStart = false
        _uiState.update {
            it.copy(
                phase = LecturePhase.ERROR,
                remainingSeconds = 0L,
                errorMessage = message
            )
        }
        LectureLogger.e(COMPONENT, "Ошибка режима лекции: $message")
    }

    /** Скрывает баннер ошибки и возвращает интерфейс в спокойное состояние IDLE */
    fun clearError() {
        _uiState.update { current ->
            if (current.phase == LecturePhase.ERROR) {
                current.copy(phase = LecturePhase.IDLE, errorMessage = null)
            } else {
                current.copy(errorMessage = null)
            }
        }
    }

    /** Отправляет команду немедленного запуска или перезапуска сессии в AccessibilityService */
    fun dispatchStartCommand() {
        val state = _uiState.value
        preferences?.pendingAutoStart = false
        val command = ServiceCommand.StartSession(
            durationSeconds = state.durationPreset.durationSeconds,
            keyword = state.keyword.trim(),
            targetPackage = state.targetPackage
        )
        LectureLogger.i(
            COMPONENT,
            "Отправка команды запуска: duration=${command.durationSeconds}с, keyword='${command.keyword}', target=${command.targetPackage}"
        )
        _commands.tryEmit(command)
    }

    /** Отправляет команду немедленной остановки режима и снятия оверлея */
    fun dispatchStopCommand(reason: String) {
        preferences?.pendingAutoStart = false
        LectureLogger.i(COMPONENT, "Отправка команды остановки: reason=$reason")
        if (!_uiState.value.isServiceConnected) {
            _uiState.update {
                it.copy(
                    phase = LecturePhase.IDLE,
                    remainingSeconds = 0L,
                    errorMessage = null
                )
            }
            return
        }
        _commands.tryEmit(ServiceCommand.StopSession(reason))
    }
}
