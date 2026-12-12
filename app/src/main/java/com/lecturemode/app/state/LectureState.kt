package com.lecturemode.app.state

import com.lecturemode.app.data.LecturePreferences
import java.util.Locale

/**
 * Доступные пресеты длительности таймера блокировки.
 */
enum class DurationPreset(val durationSeconds: Long) {
    /** Быстрый тестовый режим — 10 секунд */
    TEN_SECONDS(10L),

    /** Рабочий режим лекции — 5 минут (300 секунд) */
    FIVE_MINUTES(300L)
}

/**
 * Все возможные фазы работы «Режима лекции».
 */
enum class LecturePhase {
    /** Режим не активен, пользователь находится в обычном состоянии */
    IDLE,

    /** Пользователь перенаправлен в системные настройки для включения AccessibilityService */
    WAITING_FOR_SERVICE,

    /** Защитный оверлей активен, идёт обратный отсчёт таймера */
    LOCKED_COUNTDOWN,

    /** Таймер завершён, оверлей сохраняется, идёт запуск целевого приложения и поиск лекции */
    AUTO_LAUNCHING,

    /** Целевой элемент найден и нажат через ACTION_CLICK, лекция воспроизводится под защитой */
    PLAYING_LOCKED,

    /** Произошла ошибка; защитный оверлей автоматически снят */
    ERROR
}

/**
 * Неизменяемое состояние экрана и режима работы, наблюдаемое через StateFlow.
 */
data class LectureUiState(
    /** Включена ли служба в системных настройках Android */
    val isServiceEnabledInSettings: Boolean = false,
    /** Подключён ли экземпляр LectureAccessibilityService в данный момент */
    val isServiceConnected: Boolean = false,
    /** Текущая фаза жизненного цикла режима лекции */
    val phase: LecturePhase = LecturePhase.IDLE,
    /** Выбранная длительность таймера */
    val durationPreset: DurationPreset = DurationPreset.TEN_SECONDS,
    /** Введённое пользователем ключевое слово для поиска лекции */
    val keyword: String = "",
    /** Пакет целевого приложения (по умолчанию com.google.android.youtube) */
    val targetPackage: String = LecturePreferences.DEFAULT_TARGET_PACKAGE,
    /** Оставшееся время таймера в секундах */
    val remainingSeconds: Long = 0L,
    /** Понятное сообщение об ошибке для пользователя (если phase == ERROR) */
    val errorMessage: String? = null
) {
    /** Считаем службу готовой к мгновенному запуску, если она включена и подключена */
    val isServiceReady: Boolean
        get() = isServiceEnabledInSettings && isServiceConnected

    /** Активен ли сейчас защитный оверлей поверх экрана */
    val isOverlayActive: Boolean
        get() = phase == LecturePhase.LOCKED_COUNTDOWN ||
            phase == LecturePhase.AUTO_LAUNCHING ||
            phase == LecturePhase.PLAYING_LOCKED

    /** Выполняется ли какая-либо фаза режима (включая ожидание включения службы) */
    val isSessionRunning: Boolean
        get() = isOverlayActive || phase == LecturePhase.WAITING_FOR_SERVICE
}

/**
 * Команды управления, отправляемые из UI-слоя в AccessibilityService через репозиторий.
 */
sealed class ServiceCommand {
    /** Запустить (или перезапустить) блокировку и таймер с указанными параметрами */
    data class StartSession(
        val durationSeconds: Long,
        val keyword: String,
        val targetPackage: String
    ) : ServiceCommand()

    /** Немедленно остановить режим и снять защитный оверлей */
    data class StopSession(val reason: String) : ServiceCommand()
}

/**
 * Чистые утилитные функции форматирования времени и сопоставления текста узлов,
 * вынесенные отдельно для удобного и детерминированного модульного тестирования.
 */
object LectureRules {

    /** Стандартные подписи кнопок воспроизведения для резервного поиска */
    val FALLBACK_PLAY_KEYWORDS: List<String> = listOf(
        "Play",
        "Воспроизвести",
        "Смотреть"
    )

    /**
     * Форматирует количество секунд в читаемый формат MM:SS (например, 00:10 или 05:00).
     */
    fun formatCountdown(totalSeconds: Long): String {
        val safeSeconds = totalSeconds.coerceAtLeast(0L)
        val minutes = safeSeconds / 60L
        val seconds = safeSeconds % 60L
        return String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }

    /**
     * Проверяет, соответствует ли текстовое содержимое или contentDescription узла
     * заданному поисковому токену (без учёта регистра и лишних пробелов).
     */
    fun matchesToken(nodeText: CharSequence?, contentDesc: CharSequence?, token: String): Boolean {
        val normalizedToken = token.trim()
        if (normalizedToken.isEmpty()) return false
        val textMatch = nodeText?.toString()?.contains(normalizedToken, ignoreCase = true) == true
        val descMatch = contentDesc?.toString()?.contains(normalizedToken, ignoreCase = true) == true
        return textMatch || descMatch
    }

    /**
     * Возвращает приоритетный список поисковых токенов:
     * сначала ключевое слово пользователя (если не пустое), затем резервные кнопки воспроизведения.
     */
    fun buildSearchTargets(userKeyword: String): List<String> {
        val cleaned = userKeyword.trim()
        return if (cleaned.isNotEmpty()) {
            listOf(cleaned) + FALLBACK_PLAY_KEYWORDS
        } else {
            FALLBACK_PLAY_KEYWORDS
        }
    }
}
