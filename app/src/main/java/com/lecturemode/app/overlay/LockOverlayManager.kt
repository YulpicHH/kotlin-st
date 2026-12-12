package com.lecturemode.app.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ProgressBar
import android.widget.TextView
import androidx.annotation.RequiresApi
import com.lecturemode.app.R
import com.lecturemode.app.state.LectureRules
import com.lecturemode.app.util.LectureLogger

/**
 * Управляет полноэкранным защитным слоем TYPE_ACCESSIBILITY_OVERLAY
 * (с автоматическим резервным переключением на TYPE_APPLICATION_OVERLAY при наличии разрешения).
 *
 * Полная совместимость с Android 10 / Android 11 / Android 12–15 (API 29–35):
 * - Перехват всех касаний пользователя поверх любых приложений;
 * - Тонкая цветная рамка 3dp по краям экрана и компактная тёмная капсула сверху
 *   с безопасным отступом от строки состояния и выреза камеры;
 * - Скрытый аварийный сброс по непрерывному удержанию (3 секунды) капсулы таймера;
 * - Отслеживание фактического WindowManager и типа окна, чтобы поворот экрана и снятие
 *   оверлея работали без BadTokenException на Android 11 и OEM-прошивках.
 */
class LockOverlayManager(
    private val context: Context,
    private val onEmergencyResetTriggered: () -> Unit
) {

    private val accessibilityWindowManager: WindowManager =
        context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val appWindowManager: WindowManager =
        context.applicationContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var activeWindowManager: WindowManager? = null
    private var activeWindowType: Int = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY

    private var overlayView: View? = null
    private var tvStatus: TextView? = null
    private var tvCountdown: TextView? = null
    private var pbEmergencyHold: ProgressBar? = null

    private var isHoldingCapsule = false
    private var holdStartTimeMs = 0L

    /** Возвращает true, если защитный оверлей сейчас прикреплён к WindowManager */
    val isShowing: Boolean
        get() = overlayView != null

    /**
     * Периодическая задача для плавного обновления прогресса 3-секундного аварийного удержания.
     */
    private val holdProgressRunnable = object : Runnable {
        override fun run() {
            if (!isHoldingCapsule) return

            val elapsed = System.currentTimeMillis() - holdStartTimeMs
            val progress = ((elapsed * 100L) / EMERGENCY_HOLD_DURATION_MS).toInt().coerceIn(0, 100)
            pbEmergencyHold?.progress = progress

            if (elapsed >= EMERGENCY_HOLD_DURATION_MS) {
                isHoldingCapsule = false
                pbEmergencyHold?.visibility = View.GONE
                pbEmergencyHold?.progress = 0
                triggerHapticFeedback()
                LectureLogger.w(COMPONENT, "Сработал скрытый аварийный сброс (удержание 3 сек).")
                onEmergencyResetTriggered()
            } else {
                mainHandler.postDelayed(this, HOLD_UPDATE_INTERVAL_MS)
            }
        }
    }

    /**
     * Показывает полноэкранный защитный оверлей поверх экрана.
     * Сначала пробует TYPE_ACCESSIBILITY_OVERLAY (не требует SYSTEM_ALERT_WINDOW),
     * а при отказе OEM-прошивки использует TYPE_APPLICATION_OVERLAY через applicationContext.
     */
    @SuppressLint("InflateParams", "ClickableViewAccessibility")
    fun show(initialRemainingSeconds: Long): Boolean {
        if (overlayView != null) {
            updateCountdown(initialRemainingSeconds)
            return true
        }

        return try {
            // Оборачиваем контекст темой приложения для стабильной инфляции на Android 10–15
            val themedContext = ContextThemeWrapper(context, R.style.Theme_LectureMode)
            val inflater = LayoutInflater.from(themedContext)
            val rootView = inflater.inflate(R.layout.overlay_lecture_lock, null)

            tvStatus = rootView.findViewById(R.id.tvOverlayStatus)
            tvCountdown = rootView.findViewById(R.id.tvOverlayCountdown)
            pbEmergencyHold = rootView.findViewById(R.id.pbEmergencyHold)

            // Корневой слой перехватывает и поглощает все касания пользователя по экрану
            rootView.setOnTouchListener { _, event ->
                if (event.action == MotionEvent.ACTION_DOWN) {
                    LectureLogger.d(
                        COMPONENT,
                        "Перехвачено касание на защитном оверлее (x=${event.rawX.toInt()}, y=${event.rawY.toInt()})"
                    )
                }
                true
            }

            // Капсула таймера: позиционируем ниже строки состояния и вешаем удержание 3 сек
            val capsuleView: View = rootView.findViewById(R.id.overlayTimerCapsule)
            applySafeTopMargin(capsuleView)
            capsuleView.setOnTouchListener { _, event ->
                handleCapsuleTouch(event)
                true
            }

            attachOverlayView(rootView)
            overlayView = rootView

            updateCountdown(initialRemainingSeconds)
            LectureLogger.i(
                COMPONENT,
                "Защитный оверлей успешно отображён (type=$activeWindowType, sdk=${Build.VERSION.SDK_INT})."
            )
            true
        } catch (e: Exception) {
            LectureLogger.e(COMPONENT, "Не удалось добавить защитный оверлей", e)
            cleanupViewReferences()
            false
        }
    }

    /**
     * Прикрепляет View к WindowManager с безопасным fallback для Android 10/11 и OEM-прошивок.
     */
    private fun attachOverlayView(rootView: View) {
        val primaryType = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        val primaryParams = buildOverlayLayoutParams(primaryType)
        try {
            accessibilityWindowManager.addView(rootView, primaryParams)
            activeWindowManager = accessibilityWindowManager
            activeWindowType = primaryType
        } catch (primaryError: Exception) {
            val canDrawOverlays = try {
                Settings.canDrawOverlays(context)
            } catch (_: Exception) {
                false
            }
            if (canDrawOverlays) {
                LectureLogger.w(
                    COMPONENT,
                    "TYPE_ACCESSIBILITY_OVERLAY отклонён (${primaryError.message}), используем TYPE_APPLICATION_OVERLAY."
                )
                val fallbackType = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                val fallbackParams = buildOverlayLayoutParams(fallbackType)
                // Для TYPE_APPLICATION_OVERLAY на Android 11 используем applicationContext WindowManager
                appWindowManager.addView(rootView, fallbackParams)
                activeWindowManager = appWindowManager
                activeWindowType = fallbackType
            } else {
                throw primaryError
            }
        }
    }

    /**
     * Обновляет время обратного отсчёта в верхней тёмной капсуле.
     */
    fun updateCountdown(remainingSeconds: Long) {
        mainHandler.post {
            tvStatus?.setText(R.string.overlay_state_countdown)
            tvCountdown?.visibility = View.VISIBLE
            tvCountdown?.text = LectureRules.formatCountdown(remainingSeconds)
        }
    }

    /**
     * Переключает капсулу в состояние поиска и автозапуска лекции (оверлей остаётся активным).
     */
    fun showSearchingState() {
        mainHandler.post {
            tvStatus?.setText(R.string.overlay_state_searching)
            tvCountdown?.text = "00:00"
        }
    }

    /**
     * Переключает капсулу в состояние активного воспроизведения лекции под защитой.
     */
    fun showPlayingState() {
        mainHandler.post {
            tvStatus?.setText(R.string.overlay_state_playing)
            tvCountdown?.visibility = View.GONE
        }
    }

    /**
     * Обновляет геометрию оверлея при повороте экрана с сохранением исходного windowType.
     */
    fun onConfigurationChanged() {
        mainHandler.post {
            val view = overlayView ?: return@post
            val wm = activeWindowManager ?: return@post
            try {
                view.findViewById<View>(R.id.overlayTimerCapsule)?.let { applySafeTopMargin(it) }
                wm.updateViewLayout(view, buildOverlayLayoutParams(activeWindowType))
                LectureLogger.d(COMPONENT, "Параметры оверлея обновлены после смены ориентации.")
            } catch (e: Exception) {
                LectureLogger.w(COMPONENT, "Не удалось обновить layout оверлея: ${e.message}")
            }
        }
    }

    /**
     * Безопасно снимает защитный оверлей на главном потоке и освобождает все ссылки и таймеры удержания.
     */
    fun dismiss() {
        val action = Runnable {
            cancelEmergencyHold()
            val view = overlayView ?: return@Runnable
            val wm = activeWindowManager ?: accessibilityWindowManager
            try {
                wm.removeViewImmediate(view)
                LectureLogger.i(COMPONENT, "Защитный оверлей снят.")
            } catch (e: Exception) {
                LectureLogger.w(COMPONENT, "Ошибка при снятии оверлея (возможно, уже удалён): ${e.message}")
            } finally {
                cleanupViewReferences()
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action.run()
        } else {
            mainHandler.post(action)
        }
    }

    /**
     * Обрабатывает жесты на капсуле таймера для 3-секундного скрытого аварийного сброса.
     */
    private fun handleCapsuleTouch(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                isHoldingCapsule = true
                holdStartTimeMs = System.currentTimeMillis()
                pbEmergencyHold?.progress = 0
                pbEmergencyHold?.visibility = View.VISIBLE
                mainHandler.removeCallbacks(holdProgressRunnable)
                mainHandler.postDelayed(holdProgressRunnable, HOLD_UPDATE_INTERVAL_MS)
                LectureLogger.d(COMPONENT, "Начато удержание капсулы таймера для аварийного сброса.")
            }

            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                if (isHoldingCapsule) {
                    LectureLogger.d(COMPONENT, "Удержание капсулы прервано до истечения 3 секунд.")
                }
                cancelEmergencyHold()
            }
        }
    }

    private fun cancelEmergencyHold() {
        isHoldingCapsule = false
        mainHandler.removeCallbacks(holdProgressRunnable)
        pbEmergencyHold?.progress = 0
        pbEmergencyHold?.visibility = View.GONE
    }

    /**
     * Сдвигает капсулу таймера ниже системной строки состояния, чтобы на Android 10/11
     * с вырезами камеры капсула всегда оставалась доступной для удержания.
     */
    private fun applySafeTopMargin(capsuleView: View) {
        val params = capsuleView.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        val statusBarHeight = getStatusBarHeightPx()
        val extraPx = (12 * context.resources.displayMetrics.density).toInt()
        params.topMargin = (statusBarHeight + extraPx).coerceAtLeast(
            (36 * context.resources.displayMetrics.density).toInt()
        )
        capsuleView.layoutParams = params
    }

    @SuppressLint("InternalInsetResource", "DiscouragedApi")
    private fun getStatusBarHeightPx(): Int {
        val resId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (resId > 0) context.resources.getDimensionPixelSize(resId) else 0
    }

    /**
     * Формирует LayoutParams для полноэкранного оверлея (совместимо с Android 10–15).
     */
    private fun buildOverlayLayoutParams(windowType: Int): WindowManager.LayoutParams {
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            windowType,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    /**
     * Короткая тактильная вибрация в момент успешного аварийного сброса.
     * Вызов API 31+ (VibratorManager) изолирован в отдельном объекте для безопасной
     * верификации байткода на Android 10 и Android 11 (API 29–30).
     */
    private fun triggerHapticFeedback() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Api31VibratorHelper.vibrate(context, 80L)
            } else {
                @Suppress("DEPRECATION")
                val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                vibrator?.vibrate(
                    VibrationEffect.createOneShot(80L, VibrationEffect.DEFAULT_AMPLITUDE)
                )
            }
        } catch (e: Exception) {
            LectureLogger.d(COMPONENT, "Вибрация недоступна: ${e.message}")
        }
    }

    private fun cleanupViewReferences() {
        overlayView = null
        tvStatus = null
        tvCountdown = null
        pbEmergencyHold = null
        activeWindowManager = null
    }

    /** Изолированный хелпер для Android 12+ (API 31+), не загружаемый на Android 10/11 */
    @RequiresApi(Build.VERSION_CODES.S)
    private object Api31VibratorHelper {
        fun vibrate(context: Context, durationMs: Long) {
            val manager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            manager?.defaultVibrator?.vibrate(
                VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE)
            )
        }
    }

    companion object {
        private const val COMPONENT = "LockOverlay"

        /** Длительность удержания капсулы таймера для аварийного сброса (3 секунды) */
        const val EMERGENCY_HOLD_DURATION_MS = 3_000L

        /** Частота обновления полосы прогресса удержания */
        private const val HOLD_UPDATE_INTERVAL_MS = 40L
    }
}
