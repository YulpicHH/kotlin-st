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
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ProgressBar
import android.widget.TextView
import com.lecturemode.app.R
import com.lecturemode.app.state.LectureRules
import com.lecturemode.app.util.LectureLogger

/**
 * Управляет полноэкранным защитным слоем TYPE_ACCESSIBILITY_OVERLAY.
 *
 * Возможности:
 * - Перехват всех касаний пользователя поверх любых приложений (без права SYSTEM_ALERT_WINDOW);
 * - Отображение тонкой цветной рамки 3dp по краям экрана и компактной тёмной капсулы сверху;
 * - Скрытый аварийный сброс по непрерывному удержанию (3 секунды) капсулы таймера;
 * - Безопасное добавление, обновление и удаление View при ошибках или повороте экрана.
 */
class LockOverlayManager(
    private val context: Context,
    private val onEmergencyResetTriggered: () -> Unit
) {

    private val windowManager: WindowManager =
        context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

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
     * Возвращает true при успехе или false, если WindowManager отклонил добавление окна.
     */
    @SuppressLint("InflateParams", "ClickableViewAccessibility")
    fun show(initialRemainingSeconds: Long): Boolean {
        if (overlayView != null) {
            updateCountdown(initialRemainingSeconds)
            return true
        }

        return try {
            val inflater = LayoutInflater.from(context)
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

            // Капсула таймера реализует скрытый аварийный сброс по долгому нажатию (3 секунды)
            val capsuleView: View = rootView.findViewById(R.id.overlayTimerCapsule)
            capsuleView.setOnTouchListener { _, event ->
                handleCapsuleTouch(event)
                true
            }

            val params = buildOverlayLayoutParams()
            windowManager.addView(rootView, params)
            overlayView = rootView

            updateCountdown(initialRemainingSeconds)
            LectureLogger.i(COMPONENT, "Защитный оверлей TYPE_ACCESSIBILITY_OVERLAY успешно отображён.")
            true
        } catch (e: Exception) {
            LectureLogger.e(COMPONENT, "Не удалось добавить защитный оверлей", e)
            cleanupViewReferences()
            false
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
     * Обновляет геометрию оверлея при повороте экрана или изменении конфигурации.
     */
    fun onConfigurationChanged() {
        val view = overlayView ?: return
        try {
            windowManager.updateViewLayout(view, buildOverlayLayoutParams())
            LectureLogger.d(COMPONENT, "Параметры оверлея обновлены после смены ориентации.")
        } catch (e: Exception) {
            LectureLogger.w(COMPONENT, "Не удалось обновить layout оверлея: ${e.message}")
        }
    }

    /**
     * Безопасно снимает защитный оверлей на главном потоке и освобождает все ссылки и таймеры удержания.
     */
    fun dismiss() {
        val action = Runnable {
            cancelEmergencyHold()
            val view = overlayView ?: return@Runnable
            try {
                windowManager.removeViewImmediate(view)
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
     * Формирует LayoutParams для полноэкранного TYPE_ACCESSIBILITY_OVERLAY.
     * Флаг FLAG_NOT_FOCUSABLE позволяет системе доставлять ключевые системные жесты,
     * при этом отсутствие FLAG_NOT_TOUCHABLE гарантирует полный перехват касаний.
     */
    private fun buildOverlayLayoutParams(): WindowManager.LayoutParams {
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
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
     */
    private fun triggerHapticFeedback() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val manager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                manager?.defaultVibrator?.vibrate(
                    VibrationEffect.createOneShot(80L, VibrationEffect.DEFAULT_AMPLITUDE)
                )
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
    }

    companion object {
        private const val COMPONENT = "LockOverlay"

        /** Длительность удержания капсулы таймера для аварийного сброса (3 секунды) */
        const val EMERGENCY_HOLD_DURATION_MS = 3_000L

        /** Частота обновления полосы прогресса удержания */
        private const val HOLD_UPDATE_INTERVAL_MS = 40L
    }
}
