package com.lecturemode.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.lecturemode.app.LectureModeApp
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
 * - Блок специальных разрешений (AccessibilityService, Поверх других окон, Android 13+);
 * - Переключатель времени: «10 сек (Тест)» и «5 минут»;
 * - Поле ввода ключевого слова для поиска лекции;
 * - Главную акцентную кнопку «Запустить режим лекции» и кнопку немедленной остановки.
 */
class MainActivity : AppCompatActivity() {

    private var bindingOrNull: ActivityMainBinding? = null
    private val viewModel: MainViewModel by viewModels()
    private var statusMonitor: AccessibilityStatusMonitor? = null

    /** Флаг для предотвращения циклических обновлений поля ввода при синхронизации StateFlow */
    private var isProgrammaticUiUpdate = false

    /** Запрос разрешения на уведомления для Android 13+ (API 33+) */
    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        LectureLogger.i(COMPONENT, "Результат запроса POST_NOTIFICATIONS: granted=$granted")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val binding = try {
            ActivityMainBinding.inflate(layoutInflater).also {
                setContentView(it.root)
            }
        } catch (e: Exception) {
            LectureLogger.e(COMPONENT, "Критическая ошибка разметки activity_main.xml", e)
            showDiagnosticFallbackScreen(e)
            return
        }
        bindingOrNull = binding

        statusMonitor = AccessibilityStatusMonitor(this) { isEnabled ->
            viewModel.onServiceSettingsStatusChanged(isEnabled)
        }

        // Проверяем, не было ли аварийного сбоя в предыдущем запуске
        LectureModeApp.consumeLastCrashSummary(this)?.let { crashSummary ->
            LectureStateRepository.reportError("Предыдущий запуск завершился ошибкой: $crashSummary")
        }

        setupControls(binding)
        observeUiState()
        requestNotificationPermissionIfNeeded()

        // Показываем понятный запрос специальных разрешений при первом открытии, если служба выключена
        val serviceEnabled = AccessibilityStatusMonitor.isServiceEnabled(this)
        viewModel.onServiceSettingsStatusChanged(serviceEnabled)
        if (!serviceEnabled && !viewModel.hasShownPermissionPrompt) {
            viewModel.hasShownPermissionPrompt = true
            showSpecialPermissionsDialog()
        }

        LectureLogger.i(COMPONENT, "MainActivity создана (savedInstanceState=${savedInstanceState != null}).")
    }

    override fun onStart() {
        super.onStart()
        statusMonitor?.startMonitoring()
    }

    override fun onResume() {
        super.onResume()
        // Повторная проверка всех специальных разрешений при возврате из системных настроек Android
        val enabled = AccessibilityStatusMonitor.isServiceEnabled(this)
        viewModel.onServiceSettingsStatusChanged(enabled)
        bindingOrNull?.let { updateSpecialPermissionsUi(it, viewModel.uiState.value) }
    }

    override fun onStop() {
        super.onStop()
        statusMonitor?.stopMonitoring()
    }

    /**
     * Настройка обработчиков нажатий, кнопок разрешений, переключателя длительности и поля поиска.
     */
    private fun setupControls(binding: ActivityMainBinding) {
        // Кнопка включения службы специальных возможностей
        binding.btnOpenAccessibilitySettings.setOnClickListener {
            openAccessibilitySettingsWithHint()
        }

        // Кнопка выдачи специального разрешения «Поверх других окон» (SYSTEM_ALERT_WINDOW)
        binding.btnGrantOverlayPermission.setOnClickListener {
            openOverlayPermissionSettings()
        }

        // Кнопка открытия сведений о приложении для Android 13+ («Разрешить ограниченные настройки»)
        binding.btnOpenAppDetails.setOnClickListener {
            openAppDetailsSettings()
        }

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
                    bindingOrNull?.let { renderState(it, state) }
                }
            }
        }
    }

    /**
     * Обновляет все элементы интерфейса в соответствии с текущим [LectureUiState].
     */
    private fun renderState(binding: ActivityMainBinding, state: LectureUiState) {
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

        // 4. Обновление карточки статуса службы и блока специальных разрешений
        renderStatusCard(binding, state)
        updateSpecialPermissionsUi(binding, state)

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
    private fun renderStatusCard(binding: ActivityMainBinding, state: LectureUiState) {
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
                when {
                    state.isServiceReady -> {
                        statusText = getString(R.string.status_service_enabled)
                        iconColorRes = R.color.status_active
                        containerColorRes = R.color.status_active_container
                    }

                    state.isServiceEnabledInSettings -> {
                        statusText = getString(R.string.status_service_rebind_needed)
                        iconColorRes = R.color.status_warning
                        containerColorRes = R.color.status_warning_container
                    }

                    else -> {
                        statusText = getString(R.string.status_service_disabled)
                        iconColorRes = R.color.status_inactive
                        containerColorRes = R.color.status_inactive_container
                    }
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
     * Обновляет статус и доступность кнопок в карточке специальных разрешений.
     */
    private fun updateSpecialPermissionsUi(binding: ActivityMainBinding, state: LectureUiState) {
        val accessibilityGranted = state.isServiceReady
        binding.tvAccessibilityPermStatus.setText(
            if (accessibilityGranted) {
                R.string.permission_accessibility_granted
            } else {
                R.string.permission_accessibility_missing
            }
        )
        binding.tvAccessibilityPermStatus.setTextColor(
            ContextCompat.getColor(
                this,
                if (accessibilityGranted) R.color.status_active else R.color.md_theme_onSurfaceVariant
            )
        )
        binding.btnOpenAccessibilitySettings.visibility =
            if (accessibilityGranted) View.GONE else View.VISIBLE

        val overlayGranted = try {
            Settings.canDrawOverlays(this)
        } catch (_: Exception) {
            false
        }
        binding.tvOverlayPermStatus.setText(
            if (overlayGranted) {
                R.string.permission_overlay_granted
            } else {
                R.string.permission_overlay_missing
            }
        )
        binding.tvOverlayPermStatus.setTextColor(
            ContextCompat.getColor(
                this,
                if (overlayGranted) R.color.status_active else R.color.md_theme_onSurfaceVariant
            )
        )
        binding.btnGrantOverlayPermission.visibility =
            if (overlayGranted) View.GONE else View.VISIBLE

        // Подсказка по «Ограниченным настройкам» актуальна на Android 13+ (API 33+)
        val showRestrictedHint = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !accessibilityGranted
        binding.containerRestrictedSettingsHint.visibility =
            if (showRestrictedHint) View.VISIBLE else View.GONE
    }

    /**
     * Показывает понятный стартовый диалог запроса специальных разрешений
     * с учётом версии Android (Android 10–12 vs Android 13+).
     */
    private fun showSpecialPermissionsDialog() {
        try {
            val isAndroid13Plus = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
            val messageRes = if (isAndroid13Plus) {
                R.string.dialog_permissions_message
            } else {
                R.string.dialog_permissions_message_legacy
            }

            val builder = MaterialAlertDialogBuilder(this)
                .setTitle(R.string.dialog_permissions_title)
                .setMessage(messageRes)
                .setPositiveButton(R.string.dialog_permissions_positive) { _, _ ->
                    openAccessibilitySettingsWithHint()
                }
                .setNegativeButton(R.string.dialog_permissions_later, null)

            if (isAndroid13Plus) {
                builder.setNeutralButton(R.string.dialog_permissions_app_info) { _, _ ->
                    openAppDetailsSettings()
                }
            } else if (!canDrawOverlaysSafe()) {
                builder.setNeutralButton(R.string.dialog_permissions_overlay_btn) { _, _ ->
                    openOverlayPermissionSettings()
                }
            }
            builder.show()
        } catch (e: Exception) {
            LectureLogger.w(COMPONENT, "Не удалось показать диалог разрешений: ${e.message}")
        }
    }

    private fun canDrawOverlaysSafe(): Boolean {
        return try {
            Settings.canDrawOverlays(this)
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Запрашивает runtime-разрешение POST_NOTIFICATIONS на Android 13+ (API 33+).
     * На Android 10–12 (API 29–32) это разрешение не требуется.
     */
    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            try {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } catch (e: Exception) {
                LectureLogger.w(COMPONENT, "Ошибка запроса POST_NOTIFICATIONS: ${e.message}")
            }
        }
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

    /**
     * Открывает системный экран выдачи специального разрешения «Поверх других окон» (SYSTEM_ALERT_WINDOW).
     * На Android 11+ (API 30+) система открывает общий список приложений; предусмотрен fallback без URI.
     */
    private fun openOverlayPermissionSettings() {
        Toast.makeText(
            this,
            getString(R.string.toast_enable_overlay_permission),
            Toast.LENGTH_LONG
        ).show()

        try {
            val directIntent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(directIntent)
            LectureLogger.i(COMPONENT, "Открыт экран Settings.ACTION_MANAGE_OVERLAY_PERMISSION (с URI).")
        } catch (e: Exception) {
            LectureLogger.w(COMPONENT, "Не удалось открыть ACTION_MANAGE_OVERLAY_PERMISSION с URI: ${e.message}")
            try {
                val listIntent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(listIntent)
                LectureLogger.i(COMPONENT, "Открыт общий список Settings.ACTION_MANAGE_OVERLAY_PERMISSION.")
            } catch (fallbackError: Exception) {
                LectureLogger.e(COMPONENT, "Не удалось открыть настройки SYSTEM_ALERT_WINDOW", fallbackError)
                openAppDetailsSettings()
            }
        }
    }

    /**
     * Открывает экран «О приложении» (нужен на Android 13+ для «Разрешить ограниченные настройки»).
     */
    private fun openAppDetailsSettings() {
        Toast.makeText(
            this,
            getString(R.string.toast_restricted_settings_hint),
            Toast.LENGTH_LONG
        ).show()

        try {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:$packageName")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
            LectureLogger.i(COMPONENT, "Открыт экран Settings.ACTION_APPLICATION_DETAILS_SETTINGS.")
        } catch (e: Exception) {
            LectureLogger.e(COMPONENT, "Не удалось открыть настройки приложения", e)
        }
    }

    /**
     * Резервный экран диагностики на случай несовместимости системной темы OEM-прошивки.
     */
    private fun showDiagnosticFallbackScreen(error: Throwable) {
        val scroll = ScrollView(this)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 72, 48, 48)
        }
        val title = TextView(this).apply {
            text = "Ошибка запуска интерфейса"
            textSize = 20f
        }
        val details = TextView(this).apply {
            text = "\n${error.javaClass.name}: ${error.message}\n\n${error.stackTraceToString().take(1200)}"
            textSize = 12f
        }
        container.addView(title)
        container.addView(details)
        scroll.addView(container)
        setContentView(scroll)
    }

    companion object {
        private const val COMPONENT = "MainActivity"
    }
}
