package com.lecturemode.app.util

import android.util.Log

/**
 * Централизованный логгер событий приложения «Режим лекции» для вывода в Logcat.
 * Все сообщения выводятся под единым тегом [TAG], что упрощает фильтрацию
 * жизненного цикла службы, оверлея, таймера и поиска элементов интерфейса.
 */
object LectureLogger {

    /** Единый тег для фильтрации логов в Logcat: `adb logcat -s LectureMode` */
    const val TAG: String = "LectureMode"

    /** Логирование информационных событий (запуск, переключение фаз, успешный клик) */
    fun i(component: String, message: String) {
        Log.i(TAG, "[$component] $message")
    }

    /** Логирование отладочных деталей (тики таймера, шаги обхода дерева узлов) */
    fun d(component: String, message: String) {
        Log.d(TAG, "[$component] $message")
    }

    /** Логирование предупреждений (некритичные повторные попытки, снятие оверлея в настройках) */
    fun w(component: String, message: String) {
        Log.w(TAG, "[$component] $message")
    }

    /** Логирование ошибок с опциональным исключением */
    fun e(component: String, message: String, throwable: Throwable? = null) {
        if (throwable != null) {
            Log.e(TAG, "[$component] $message", throwable)
        } else {
            Log.e(TAG, "[$component] $message")
        }
    }
}
