package com.lecturemode.app

import android.app.Application
import com.lecturemode.app.data.LecturePreferences
import com.lecturemode.app.state.LectureStateRepository
import com.lecturemode.app.util.LectureLogger

/**
 * Класс Application, инициализирующий хранилище настроек и единый репозиторий состояния
 * один раз на весь процесс приложения (доступен и для MainActivity, и для LectureAccessibilityService).
 */
class LectureModeApp : Application() {

    override fun onCreate() {
        super.onCreate()
        val preferences = LecturePreferences(this)
        LectureStateRepository.initialize(preferences)
        LectureLogger.i("LectureModeApp", "Приложение «Режим лекции» запущено.")
    }
}
