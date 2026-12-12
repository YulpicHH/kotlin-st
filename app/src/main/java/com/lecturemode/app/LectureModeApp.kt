package com.lecturemode.app

import android.app.Application
import android.content.Context
import com.lecturemode.app.data.LecturePreferences
import com.lecturemode.app.state.LectureStateRepository
import com.lecturemode.app.util.LectureLogger

/**
 * Класс Application, инициализирующий хранилище настроек, единый репозиторий состояния
 * и безопасный перехватчик необработанных исключений для диагностики сбоев.
 */
class LectureModeApp : Application() {

    override fun onCreate() {
        super.onCreate()
        installCrashLogger()

        try {
            val preferences = LecturePreferences(this)
            LectureStateRepository.initialize(preferences)
            LectureLogger.i(COMPONENT, "Приложение «Режим лекции» запущено.")
        } catch (e: Exception) {
            LectureLogger.e(COMPONENT, "Ошибка инициализации LectureModeApp", e)
        }
    }

    /**
     * Сохраняет текст последнего необработанного исключения в SharedPreferences,
     * чтобы при следующем запуске пользователь увидел понятную диагностику, а не тихое закрытие.
     */
    private fun installCrashLogger() {
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                LectureLogger.e(COMPONENT, "Необработанная ошибка в потоке ${thread.name}", throwable)
                val summary = "${throwable.javaClass.simpleName}: ${throwable.message ?: "без описания"}"
                getSharedPreferences(CRASH_PREFS, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_LAST_CRASH, summary)
                    .commit()
            } catch (_: Exception) {
                // Игнорируем вторичные ошибки при записи лога сбоя
            } finally {
                previousHandler?.uncaughtException(thread, throwable)
            }
        }
    }

    companion object {
        private const val COMPONENT = "LectureModeApp"
        private const val CRASH_PREFS = "lecture_mode_crash_diag"
        private const val KEY_LAST_CRASH = "last_crash_summary"

        /** Считывает и очищает сообщение о последнем аварийном завершении, если оно было */
        fun consumeLastCrashSummary(context: Context): String? {
            return try {
                val prefs = context.applicationContext.getSharedPreferences(CRASH_PREFS, Context.MODE_PRIVATE)
                val summary = prefs.getString(KEY_LAST_CRASH, null)
                if (!summary.isNullOrBlank()) {
                    prefs.edit().remove(KEY_LAST_CRASH).apply()
                }
                summary
            } catch (_: Exception) {
                null
            }
        }
    }
}
