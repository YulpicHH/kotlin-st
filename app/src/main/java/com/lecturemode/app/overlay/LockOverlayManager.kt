package com.lecturemode.app.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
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
 * Полная совместимость с Android 10–15 (API 29–35):
 * - Мгновенный перехват 100% касаний, свайпов, мультитача и системных клавиш (Back / Recents / Menu);
 * - Полноэкранный иммерсивный режим (скрытие панели навигации и строки состояния);
 * - Блокировка боковых жестов «Назад» через setSystemGestureExclusionRects;
 * - Скрытый аварийный сброс по непрерывному удержанию (3 секунды) верхней капсулы.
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
    private var activeFocusable: Boolean = true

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
     * Показывает полноэкранный защитный оверлей, полностью блокирующий касания и системные кнопки.
     */
    @SuppressLint("InflateParams", "ClickableViewAccessibility")
    fun show(initialRemainingSeconds: Long): Boolean {
        if (overlayView != null) {
            updateCountdown(initialRemainingSeconds)
            return true
        }

        return try {
            val themedContext = ContextThemeWrapper(context, R.style.Theme_LectureMode)
            val inflater = LayoutInflater.from(themedContext)
            val contentView = inflater.inflate(R.layout.overlay_lecture_lock, null)

            tvStatus = contentView.findViewById(R.id.tvOverlayStatus)
            tvCountdown = contentView.findViewById(R.id.tvOverlayCountdown)
            pbEmergencyHold = contentView.findViewById(R.id.pbEmergencyHold)

            val capsuleView: View = contentView.findViewById(R.id.overlayTimerCapsule)
            applySafeTopMargin(capsuleView)

            // Обёртка-блокировщик поглощает все касания (кроме скрытого 3-сек удержания капсулы)
            // и все аппаратные/навигационные клавиши (Back, Recents, Menu и т.д.).
            val blockerContainer = TouchAndKeyBlockerLayout(
                context = themedContext,
                capsuleView = capsuleView,
                onCapsuleTouch = { event -> handleCapsuleTouch(event) }
            ).apply {
                addView(
                    contentView,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                )
            }

            attachOverlayView(blockerContainer)
            overlayView = blockerContainer
            applyImmersiveFullscreen(blockerContainer)
            blockerContainer.requestFocus()

            updateCountdown(initialRemainingSeconds)
            LectureLogger.i(
                COMPONENT,
                "Защитный оверлей отображён (type=$activeWindowType, focusable=$activeFocusable, sdk=${Build.VERSION.SDK_INT})."
            )
            true
        } catch (e: Exception) {
            LectureLogger.e(COMPONENT, "Не удалось добавить защитный оверлей", e)
            cleanupViewReferences()
            false
        }
    }

    /**
     * Прикрепляет View к WindowManager с многоуровневым fallback для Android 10–15 и OEM-прошивок:
     * 1) TYPE_ACCESSIBILITY_OVERLAY (focusable — блокирует касания, Back и системные кнопки);
     * 2) TYPE_ACCESSIBILITY_OVERLAY (FLAG_NOT_FOCUSABLE — если прошивка запрещает focusable overlay);
     * 3) TYPE_APPLICATION_OVERLAY через applicationContext (если есть разрешение SYSTEM_ALERT_WINDOW).
     */
    private fun attachOverlayView(rootView: View) {
        val primaryType = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        try {
            accessibilityWindowManager.addView(
                rootView,
                buildOverlayLayoutParams(primaryType, focusable = true)
            )
            activeWindowManager = accessibilityWindowManager
            activeWindowType = primaryType
            activeFocusable = true
            return
        } catch (focusableError: Exception) {
            LectureLogger.w(
                COMPONENT,
                "Focusable TYPE_ACCESSIBILITY_OVERLAY отклонён (${focusableError.message}), пробуем без фокуса."
            )
        }

        try {
            accessibilityWindowManager.addView(
                rootView,
                buildOverlayLayoutParams(primaryType, focusable = false)
            )
            activeWindowManager = accessibilityWindowManager
            activeWindowType = primaryType
            activeFocusable = false
            return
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
                appWindowManager.addView(
                    rootView,
                    buildOverlayLayoutParams(fallbackType, focusable = true)
                )
                activeWindowManager = appWindowManager
                activeWindowType = fallbackType
                activeFocusable = true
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
     * Переключает капсулу в состояние поиска и автозапуска (оверлей остаётся активным).
     */
    fun showSearchingState() {
        mainHandler.post {
            tvStatus?.setText(R.string.overlay_state_searching)
            tvCountdown?.text = "00:00"
        }
    }

    /**
     * Переключает капсулу в состояние активного воспроизведения под защитой.
     */
    fun showPlayingState() {
        mainHandler.post {
            tvStatus?.setText(R.string.overlay_state_playing)
            tvCountdown?.visibility = View.GONE
        }
    }

    /**
     * Обновляет геометрию оверлея при повороте экрана с сохранением исходного windowType и focusable.
     */
    fun onConfigurationChanged() {
        mainHandler.post {
            val view = overlayView ?: return@post
            val wm = activeWindowManager ?: return@post
            try {
                view.findViewById<View>(R.id.overlayTimerCapsule)?.let { applySafeTopMargin(it) }
                wm.updateViewLayout(view, buildOverlayLayoutParams(activeWindowType, activeFocusable))
                applyImmersiveFullscreen(view)
                LectureLogger.d(COMPONENT, "Параметры оверлея обновлены после смены ориентации.")
            } catch (e: Exception) {
                LectureLogger.w(COMPONENT, "Не удалось обновить layout оверлея: ${e.message}")
            }
        }
    }

    /**
     * Повторно применяет иммерсивный режим (скрывает системные панели после попытки свайпа).
     */
    fun reinforceLock() {
        mainHandler.post {
            val view = overlayView ?: return@post
            applyImmersiveFullscreen(view)
            view.requestFocus()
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
                LectureLogger.d(COMPONENT, "Начато удержание капсулы для аварийного сброса.")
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
     * Включает полноэкранный иммерсивный режим (скрывает панель навигации и строку состояния),
     * чтобы исключить нажатия на системные кнопки «Назад», «Домой» и «Вкладки» (Recents).
     */
    @Suppress("DEPRECATION")
    private fun applyImmersiveFullscreen(view: View) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Api30ImmersiveHelper.hideSystemBars(view)
            } else {
                view.systemUiVisibility = (
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        or View.SYSTEM_UI_FLAG_FULLSCREEN
                        or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    )
            }
        } catch (e: Exception) {
            LectureLogger.d(COMPONENT, "Не удалось применить иммерсивный режим к оверлею: ${e.message}")
        }
    }

    /**
     * Формирует LayoutParams для полноэкранного оверлея (совместимо с Android 10–15).
     */
    @Suppress("DEPRECATION")
    private fun buildOverlayLayoutParams(windowType: Int, focusable: Boolean): WindowManager.LayoutParams {
        var flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_FULLSCREEN or
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON

        if (!focusable) {
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        }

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

    /**
     * Полноэкранный контейнер-перехватчик:
     * - Поглощает 100% касаний, свайпов и мультитача по всему экрану;
     * - Пропускает только скрытое 3-секундное удержание на верхней капсуле;
     * - Перехватывает и блокирует все системные и навигационные клавиши (Back / Recents / Menu);
     * - Подавляет боковые жесты «Назад» через setSystemGestureExclusionRects (Android 10+).
     */
    private class TouchAndKeyBlockerLayout(
        context: Context,
        private val capsuleView: View,
        private val onCapsuleTouch: (MotionEvent) -> Unit
    ) : FrameLayout(context) {

        private val capsuleHitRect = Rect()
        private var trackingCapsuleGesture = false

        init {
            isClickable = true
            isFocusable = true
            isFocusableInTouchMode = true
            keepScreenOn = true
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            super.onLayout(changed, left, top, right, bottom)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && width > 0 && height > 0) {
                // Исключаем зоны бокового свайпа «Назад» по краям экрана (до 200dp согласно лимиту Android)
                val edgeWidth = (48 * resources.displayMetrics.density).toInt()
                val bandHeight = (200 * resources.displayMetrics.density).toInt().coerceAtMost(height)
                val topBand = ((height - bandHeight) / 2).coerceAtLeast(0)
                systemGestureExclusionRects = listOf(
                    Rect(0, topBand, edgeWidth, topBand + bandHeight),
                    Rect((width - edgeWidth).coerceAtLeast(0), topBand, width, topBand + bandHeight)
                )
            }
        }

        override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
            if (ev == null) return true
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    capsuleView.getGlobalVisibleRect(capsuleHitRect)
                    val insideCapsule = capsuleHitRect.contains(ev.rawX.toInt(), ev.rawY.toInt())
                    trackingCapsuleGesture = insideCapsule
                    if (insideCapsule) {
                        onCapsuleTouch(ev)
                    } else {
                        LectureLogger.d(
                            COMPONENT,
                            "Заблокировано касание на оверлее (x=${ev.rawX.toInt()}, y=${ev.rawY.toInt()})"
                        )
                    }
                }

                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL -> {
                    if (trackingCapsuleGesture) {
                        onCapsuleTouch(ev)
                        trackingCapsuleGesture = false
                    }
                }

                MotionEvent.ACTION_MOVE -> {
                    if (trackingCapsuleGesture) {
                        capsuleView.getGlobalVisibleRect(capsuleHitRect)
                        if (!capsuleHitRect.contains(ev.rawX.toInt(), ev.rawY.toInt())) {
                            // Палец ушёл за пределы капсулы — отменяем аварийное удержание
                            val cancelEvent = MotionEvent.obtain(ev).apply {
                                action = MotionEvent.ACTION_CANCEL
                            }
                            onCapsuleTouch(cancelEvent)
                            cancelEvent.recycle()
                            trackingCapsuleGesture = false
                        }
                    }
                }
            }
            // Всегда возвращаем true — ни одно касание не проходит ниже оверлея
            return true
        }

        override fun dispatchKeyEvent(event: KeyEvent?): Boolean {
            LectureLogger.d(COMPONENT, "Заблокирована клавиша на оверлее: keyCode=${event?.keyCode}")
            return true
        }

        override fun dispatchKeyEventPreIme(event: KeyEvent?): Boolean {
            return true
        }
    }

    /** Изолированный хелпер иммерсивного режима для Android 11+ (API 30+) */
    @RequiresApi(Build.VERSION_CODES.R)
    private object Api30ImmersiveHelper {
        fun hideSystemBars(view: View) {
            val controller = view.windowInsetsController ?: return
            controller.systemBarsBehavior =
                WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
        }
    }

    /** Изолированный хелпер вибрации для Android 12+ (API 31+), не загружаемый на Android 10/11 */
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
