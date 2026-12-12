package com.lecturemode.app.ui

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.lecturemode.app.LectureModeApp
import com.lecturemode.app.R
import com.lecturemode.app.databinding.ActivityMainBinding
import com.lecturemode.app.state.LectureStateRepository
import com.lecturemode.app.util.AccessibilityStatusMonitor
import com.lecturemode.app.util.LectureLogger
import kotlinx.coroutines.launch

/**
 * Минималистичный главный экран приложения (XML View + ViewBinding + Material Design 3).
 *
 * Отображает только одну кнопку «Начать проверку».
 * - Если AccessibilityService уже включён — сразу активируется защитный оверлей и таймер;
 * - Если выключен — открываются системные настройки (Settings.ACTION_ACCESSIBILITY_SETTINGS)
 *   с подсказкой «Включите службу в списке» и автоматическим запуском после включения.
 */
class MainActivity : AppCompatActivity() {

    private var bindingOrNull: ActivityMainBinding? = null
    private val viewModel: MainViewModel by viewModels()
    private var statusMonitor: AccessibilityStatusMonitor? = null
    private var lastShownError: String? = null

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

        // Потребляем запись предыдущего сбоя, если она была сохранена
        LectureModeApp.consumeLastCrashSummary(this)?.let { crashSummary ->
            LectureLogger.w(COMPONENT, "Предыдущий запуск завершился ошибкой: $crashSummary")
        }

        setupControls(binding)
        observeUiState()

        val serviceEnabled = AccessibilityStatusMonitor.isServiceEnabled(this)
        viewModel.onServiceSettingsStatusChanged(serviceEnabled)

        LectureLogger.i(COMPONENT, "MainActivity создана (savedInstanceState=${savedInstanceState != null}).")
    }

    override fun onStart() {
        super.onStart()
        statusMonitor?.startMonitoring()
    }

    override fun onResume() {
        super.onResume()
        val enabled = AccessibilityStatusMonitor.isServiceEnabled(this)
        viewModel.onServiceSettingsStatusChanged(enabled)
    }

    override fun onStop() {
        super.onStop()
        statusMonitor?.stopMonitoring()
    }

    /**
     * Настраивает единственную кнопку главного экрана «Начать проверку».
     */
    private fun setupControls(binding: ActivityMainBinding) {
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
    }

    /**
     * Отслеживает ошибки состояния и показывает их через Toast без перегрузки интерфейса.
     */
    private fun observeUiState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state ->
                    val error = state.errorMessage
                    if (!error.isNullOrBlank() && error != lastShownError) {
                        lastShownError = error
                        Toast.makeText(this@MainActivity, error, Toast.LENGTH_LONG).show()
                        viewModel.onDismissErrorClicked()
                    } else if (error.isNullOrBlank()) {
                        lastShownError = null
                    }
                }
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
