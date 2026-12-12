package com.lecturemode.app.ui

import androidx.lifecycle.ViewModel
import com.lecturemode.app.state.DurationPreset
import com.lecturemode.app.state.LectureStateRepository
import com.lecturemode.app.state.LectureUiState
import com.lecturemode.app.util.LectureLogger
import kotlinx.coroutines.flow.StateFlow

/**
 * ViewModel главного экрана [MainActivity].
 * Сохраняет целостность UI-состояния при повороте экрана и пересоздании Activity,
 * разделяя логику управления сценарием и отображение XML-интерфейса.
 */
class MainViewModel : ViewModel() {

    /** Реактивный поток состояния экрана, привязанный к единому репозиторию */
    val uiState: StateFlow<LectureUiState> = LectureStateRepository.uiState

    /** Флаг, предотвращающий повторный показ стартового диалога разрешений при повороте экрана */
    var hasShownPermissionPrompt: Boolean = false

    /**
     * Результат нажатия пользователем на главную акцентную кнопку «Запустить режим лекции».
     */
    enum class LaunchActionResult {
        /** Служба уже включена — режим лекции запущен немедленно */
        STARTED_IMMEDIATELY,

        /** Служба выключена — необходимо открыть системные настройки и показать Toast */
        OPEN_ACCESSIBILITY_SETTINGS
    }

    /** Сохраняет выбранную длительность таймера (10 сек или 5 минут) */
    fun onDurationSelected(preset: DurationPreset) {
        LectureStateRepository.updateDurationPreset(preset)
    }

    /** Сохраняет введённое пользователем ключевое слово поиска лекции */
    fun onKeywordChanged(keyword: String) {
        LectureStateRepository.updateKeyword(keyword)
    }

    /** Обновляет признак включения службы из системного ContentObserver */
    fun onServiceSettingsStatusChanged(isEnabled: Boolean) {
        LectureStateRepository.updateServiceEnabledInSettings(isEnabled)
    }

    /**
     * Реализует сценарий работы по одной кнопке «Запустить режим лекции»:
     * - Если AccessibilityService включён и подключён -> мгновенный запуск оверлея и таймера;
     * - Если выключен -> включаем флаг отложенного автозапуска и сигнализируем Activity
     *   открыть Settings.ACTION_ACCESSIBILITY_SETTINGS.
     */
    fun onPrimaryLaunchClicked(): LaunchActionResult {
        LectureStateRepository.clearError()
        val current = uiState.value

        return if (current.isServiceReady) {
            LectureLogger.i(COMPONENT, "Служба активна — запускаем режим лекции сразу.")
            LectureStateRepository.dispatchStartCommand()
            LaunchActionResult.STARTED_IMMEDIATELY
        } else {
            LectureLogger.i(COMPONENT, "Служба выключена — включаем ожидание и открываем настройки.")
            LectureStateRepository.setPendingAutoStart(true)
            LaunchActionResult.OPEN_ACCESSIBILITY_SETTINGS
        }
    }

    /** Немедленная остановка режима лекции или отмена ожидания включения службы */
    fun onStopClicked() {
        LectureStateRepository.dispatchStopCommand("Пользователь нажал «Остановить режим»")
    }

    /** Закрытие карточки сообщения об ошибке */
    fun onDismissErrorClicked() {
        LectureStateRepository.clearError()
    }

    companion object {
        private const val COMPONENT = "MainViewModel"
    }
}
