package com.lecturemode.app.ui

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.viewModels
import androidx.annotation.RequiresApi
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
 * - Сразу после нажатия мгновенно блокирует любые касания и нажатия кнопок на экране
 *   (ещё до асинхронного прикрепления системного оверлея) и включает полноэкранный режим;
 * - Если AccessibilityService выключен — открывает настройки с флагами FLAG_ACTIVITY_NO_HISTORY
 *   и FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS, чтобы системные настройки автоматически закрылись
 *   сразу после включения службы.
 */
class MainActivity : AppCompatActivity() {

    private var bindingOrNull: ActivityMainBinding? = null
    private val viewModel: MainViewModel by viewModels()
    private var statusMonitor: AccessibilityStatusMonitor? = null
    private var lastShownError: String? = null

    /** Мгновенная локальная блокировка экрана Activity с 0 мс задержкой при старте проверки */
    private var isLocalScreenLocked: Boolean = false

    private val backBlockerCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            // Кнопка «Назад» полностью заблокирована во время активной проверки
            LectureLogger.d(COMPONENT, "Заблокирована кнопка Назад в MainActivity.")
        }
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

        onBackPressedDispatcher.addCallback(this, backBlockerCallback)

        statusMonitor = AccessibilityStatusMonitor(this) { isEnabled ->
            viewModel.onServiceSettingsStatusChanged(isEnabled)
        }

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
        if (isLocalScreenLocked) {
            applyActivityImmersiveMode(true)
        }
    }

    override fun onStop() {
        super.onStop()
        statusMonitor?.stopMonitoring()
    }

    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
        if (isLocalScreenLocked) {
            // Полностью блокируем любые касания на уровне самой Activity
            return true
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (isLocalScreenLocked) {
            // Полностью блокируем клавиши (Back / Menu / Recents и т.д.)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    /**
     * Настраивает единственную кнопку главного экрана «Начать проверку».
     */
    private fun setupControls(binding: ActivityMainBinding) {
        binding.btnStartLectureMode.setOnClickListener {
            when (viewModel.onPrimaryLaunchClicked()) {
                MainViewModel.LaunchActionResult.STARTED_IMMEDIATELY -> {
                    // Мгновенно блокируем экран на 0 мс до прикрепления оверлея службой
                    setLocalScreenLocked(true)
                    LectureLogger.i(COMPONENT, "Мгновенная блокировка включена, запрос отправлен в службу.")
                }

                MainViewModel.LaunchActionResult.OPEN_ACCESSIBILITY_SETTINGS -> {
                    openAccessibilitySettingsWithHint()
                }
            }
        }
    }

    /**
     * Синхронизирует состояние мгновенной блокировки Activity и отображает ошибки через Toast.
     */
    private fun observeUiState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state ->
                    setLocalScreenLocked(state.isOverlayActive)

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

    private fun setLocalScreenLocked(locked: Boolean) {
        isLocalScreenLocked = locked
        backBlockerCallback.isEnabled = locked
        bindingOrNull?.btnStartLectureMode?.isEnabled = !locked
        applyActivityImmersiveMode(locked)
    }

    @Suppress("DEPRECATION")
    private fun applyActivityImmersiveMode(immersive: Boolean) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Api30ActivityImmersiveHelper.setImmersive(window, immersive)
            } else {
                window.decorView.systemUiVisibility = if (immersive) {
                    (
                        View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            or View.SYSTEM_UI_FLAG_FULLSCREEN
                            or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        )
                } else {
                    View.SYSTEM_UI_FLAG_VISIBLE
                }
            }
        } catch (e: Exception) {
            LectureLogger.d(COMPONENT, "Не удалось переключить иммерсивный режим Activity: ${e.message}")
        }
    }

    /**
     * Показывает подсказку Toast «Включите службу в списке» и открывает системные настройки
     * с флагами автозакрытия (NO_HISTORY + EXCLUDE_FROM_RECENTS), чтобы после включения службы
     * настройки автоматически закрылись и исчезли из списка вкладок.
     */
    private fun openAccessibilitySettingsWithHint() {
        Toast.makeText(
            this,
            getString(R.string.toast_enable_service_in_list),
            Toast.LENGTH_LONG
        ).show()

        try {
            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_NO_HISTORY or
                        Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                )
            }
            startActivity(intent)
            LectureLogger.i(COMPONENT, "Открыт экран Settings.ACTION_ACCESSIBILITY_SETTINGS (auto-close flags).")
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

    @RequiresApi(Build.VERSION_CODES.R)
    private object Api30ActivityImmersiveHelper {
        fun setImmersive(window: Window, immersive: Boolean) {
            val controller = window.insetsController ?: return
            if (immersive) {
                controller.systemBarsBehavior =
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
            } else {
                controller.show(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
            }
        }
    }

    companion object {
        private const val COMPONENT = "MainActivity"
    }
}
