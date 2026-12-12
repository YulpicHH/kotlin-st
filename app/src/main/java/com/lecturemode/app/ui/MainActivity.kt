package com.lecturemode.app.ui

import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Toast
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.lecturemode.app.R
import com.lecturemode.app.databinding.ActivityMainBinding
import com.lecturemode.app.state.DurationPreset
import com.lecturemode.app.state.LecturePhase
import com.lecturemode.app.state.LectureRules
import com.lecturemode.app.state.LectureStateRepository
import com.lecturemode.app.state.LectureUiState
import com.lecturemode.app.util.AccessibilityStatusMonitor
import com.lecturemode.app.util.LectureLogger
import kotlinx.coroutines.launch

/**
 * Главный экран приложения (классические XML View + ViewBinding + Material Design 3).
 *
 * Содержит:
 * - Карточку статуса службы AccessibilityService;
 * - Переключатель времени: «10 сек (Тест)» и «5 минут»;
 * - Поле ввода ключевого слова для поиска лекции;
 * - Одну главную акцентную кнопку «Запустить режим лекции» и кнопку немедленной остановки.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val viewModel: MainViewModel by viewModels()
    private lateinit var statusMonitor: AccessibilityStatusMonitor

    /** Флаг для предотвращения циклических обновлений поля ввода при синхронизации StateFlow */
    private var isProgrammaticUiUpdate = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        statusMonitor = AccessibilityStatusMonitor(this) { isEnabled ->
            viewModel.onServiceSettingsStatusChanged(isEnabled)
        }

        setupControls()
        observeUiState()
        LectureLogger.i(COMPONENT, "MainActivity создана (savedInstanceState=${savedInstanceState != null}).")
    }

    override fun onStart() {
        super.onStart()
        // Подписываемся на изменения статуса AccessibilityService в системных настройках
        statusMonitor.startMonitoring()
    }

    override fun onResume() {
        super.onResume()
        // Повторная проверка статуса при возврате из системных настроек Android
        val enabled = AccessibilityStatusMonitor.isServiceEnabled(this)
        viewModel.onServiceSettingsStatusChanged(enabled)
    }

    override fun onStop() {
        super.onStop()
        statusMonitor.stopMonitoring()
    }

    /**
     * Настройка обработчиков нажатий, переключателя длительности и поля ключевого слова.
     */
    private fun setupControls() {
        // Переключатель длительности таймера («10 сек (Тест)» / «5 минут»)
        binding.toggleDurationGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked || isProgrammaticUiUpdate) return@addOnButtonCheckedListener
            when (checkedId) {
                R.id.btnDuration10Sec -> viewModel.onDurationSelected(DurationPreset.TEN_SECONDS)
                R.id.btnDuration5Min -> viewModel.onDurationSelected(DurationPreset.FIVE_MINUTES)
            }
        }

        // Сохраняем ключевое слово по мере ввода, чтобы не потерять его при повороте или перезапуске
        binding.etKeyword.doAfterTextChanged { editable ->
            if (isProgrammaticUiUpdate) return@doAfterTextChanged
            viewModel.onKeywordChanged(editable?.toString().orEmpty())
        }

        // Главная акцентная кнопка «Запустить режим лекции»
        binding.btnStartLectureMode.setOnClickListener {
            when (viewModel.onPrimaryLaunchClicked()) {
                MainViewModel.LaunchActionResult.STARTED_IMMEDIATELY -> {
                    LectureLogger.i(COMPONENT, "Запрос немедленного старта отправлен в службу.")
                }

                MainViewModel.LaunchActionResult.OPEN_ACCESSIBILITY_SETTINGS -> {
                    openAccessibilitySettingsWithHint()
                }
            }
        }

        // Кнопка немедленной остановки активного режима или отмены ожидания службы
        binding.btnStopLectureMode.setOnClickListener {
            viewModel.onStopClicked()
        }

        // Кнопка скрытия карточки ошибки
        binding.btnDismissError.setOnClickListener {
            viewModel.onDismissErrorClicked()
        }
    }

    /**
     * Подписка на StateFlow состояния с учётом жизненного цикла Activity (repeatOnLifecycle).
     */
    private fun observeUiState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state ->
                    renderState(state)
                }
            }
        }
    }

    /**
     * Обновляет все элементы интерфейса в соответствии с текущим [LectureUiState].
     */
    private fun renderState(state: LectureUiState) {
        isProgrammaticUiUpdate = true

        // 1. Синхронизация переключателя длительности
        val targetToggleId = when (state.durationPreset) {
            DurationPreset.TEN_SECONDS -> R.id.btnDuration10Sec
            DurationPreset.FIVE_MINUTES -> R.id.btnDuration5Min
        }
        if (binding.toggleDurationGroup.checkedButtonId != targetToggleId) {
            binding.toggleDurationGroup.check(targetToggleId)
        }

        // 2. Синхронизация поля ввода ключевого слова без сброса позиции курсора
        val currentText = binding.etKeyword.text?.toString().orEmpty()
        if (currentText != state.keyword) {
            binding.etKeyword.setText(state.keyword)
            binding.etKeyword.setSelection(binding.etKeyword.text?.length ?: 0)
        }

        isProgrammaticUiUpdate = false

        // 3. Отображение целевого пакета приложения
        binding.tvTargetPackageInfo.text = getString(R.string.label_target_package, state.targetPackage)

        // 4. Обновление карточки статуса службы
        renderStatusCard(state)

        // 5. Обновление карточки ошибки
        if (!state.errorMessage.isNullOrBlank()) {
            binding.cardError.visibility = View.VISIBLE
            binding.tvErrorMessage.text = state.errorMessage
        } else {
            binding.cardError.visibility = View.GONE
        }

        // 6. Состояние главной кнопки и кнопки немедленной остановки
        binding.btnStartLectureMode.setText(
            if (state.isOverlayActive) {
                R.string.action_restart_lecture_mode
            } else {
                R.string.action_start_lecture_mode
            }
        )
        binding.btnStopLectureMode.visibility = if (state.isSessionRunning) View.VISIBLE else View.GONE
    }

    /**
     * Оформляет карточку статуса AccessibilityService с понятным текстом и семантическими цветами.
     */
    private fun renderStatusCard(state: LectureUiState) {
        val statusText: String
        val iconColorRes: Int
        val containerColorRes: Int

        when (state.phase) {
            LecturePhase.LOCKED_COUNTDOWN -> {
                val formatted = LectureRules.formatCountdown(state.remainingSeconds)
                statusText = getString(R.string.status_service_locked, formatted)
                iconColorRes = R.color.status_active
                containerColorRes = R.color.status_active_container
            }

            LecturePhase.AUTO_LAUNCHING -> {
                statusText = getString(R.string.status_service_launching)
                iconColorRes = R.color.status_warning
                containerColorRes = R.color.status_warning_container
            }

            LecturePhase.PLAYING_LOCKED -> {
                statusText = getString(R.string.status_service_playing)
                iconColorRes = R.color.status_active
                containerColorRes = R.color.status_active_container
            }

            LecturePhase.WAITING_FOR_SERVICE -> {
                statusText = getString(R.string.status_service_waiting)
                iconColorRes = R.color.status_warning
                containerColorRes = R.color.status_warning_container
            }

            LecturePhase.ERROR -> {
                statusText = getString(R.string.status_service_error)
                iconColorRes = R.color.md_theme_error
                containerColorRes = R.color.md_theme_errorContainer
            }

            LecturePhase.IDLE -> {
                if (state.isServiceReady) {
                    statusText = getString(R.string.status_service_enabled)
                    iconColorRes = R.color.status_active
                    containerColorRes = R.color.status_active_container
                } else {
                    statusText = getString(R.string.status_service_disabled)
                    iconColorRes = R.color.status_inactive
                    containerColorRes = R.color.status_inactive_container
                }
            }
        }

        binding.tvServiceStatusText.text = statusText
        binding.ivStatusIcon.imageTintList =
            ColorStateList.valueOf(ContextCompat.getColor(this, iconColorRes))
        binding.statusIconContainer.backgroundTintList =
            ColorStateList.valueOf(ContextCompat.getColor(this, containerColorRes))
    }

    /**
     * Показывает подсказку Toast «Включите службу в списке» и открывает системные настройки
     * специальных возможностей Android (Settings.ACTION_ACCESSIBILITY_SETTINGS).
     */
    private fun openAccessibilitySettingsWithHint() {
        Toast.makeText(
            this,
            getString(R.string.toast_enable_service_in_list),
            Toast.LENGTH_LONG
        ).show()

        try {
            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
            LectureLogger.i(COMPONENT, "Открыт экран Settings.ACTION_ACCESSIBILITY_SETTINGS.")
        } catch (e: Exception) {
            LectureLogger.e(COMPONENT, "Не удалось открыть настройки Accessibility", e)
            LectureStateRepository.reportError(getString(R.string.error_open_settings_failed))
        }
    }

    companion object {
        private const val COMPONENT = "MainActivity"
    }
}
