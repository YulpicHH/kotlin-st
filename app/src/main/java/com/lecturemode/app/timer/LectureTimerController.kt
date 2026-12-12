package com.lecturemode.app.timer

import com.lecturemode.app.util.LectureLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Выделенный контроллер обратного отсчёта на базе корутин.
 * Изолирует логику таймера от UI и AccessibilityService, гарантирует корректную отмену
 * при повторном запуске, аварийном сбросе или отключении службы.
 */
class LectureTimerController(
    private val scope: CoroutineScope
) {

    private var timerJob: Job? = null

    /**
     * Запускает новый обратный отсчёт на [durationSeconds] секунд.
     * Если предыдущий таймер ещё работал — он безопасно отменяется.
     *
     * @param durationSeconds полная длительность таймера в секундах
     * @param onTick вызывается на каждой секунде с оставшимся временем
     * @param onFinish вызывается один раз при достижении 0 секунд
     */
    fun start(
        durationSeconds: Long,
        onTick: (remainingSeconds: Long) -> Unit,
        onFinish: () -> Unit
    ) {
        cancel()
        val safeDuration = durationSeconds.coerceAtLeast(1L)
        LectureLogger.i(COMPONENT, "Старт таймера на $safeDuration сек.")

        timerJob = scope.launch {
            var remaining = safeDuration
            onTick(remaining)

            while (remaining > 0L && isActive) {
                delay(1_000L)
                remaining -= 1L
                onTick(remaining)
                LectureLogger.d(COMPONENT, "Тик таймера: осталось $remaining сек.")
            }

            if (isActive) {
                LectureLogger.i(COMPONENT, "Таймер завершён (00:00).")
                onFinish()
            }
        }
    }

    /**
     * Останавливает текущий таймер без вызова onFinish.
     */
    fun cancel() {
        if (timerJob?.isActive == true) {
            LectureLogger.d(COMPONENT, "Отмена активного таймера.")
        }
        timerJob?.cancel()
        timerJob = null
    }

    /** Возвращает true, если обратный отсчёт активен в данный момент */
    fun isRunning(): Boolean = timerJob?.isActive == true

    companion object {
        private const val COMPONENT = "TimerController"
    }
}
