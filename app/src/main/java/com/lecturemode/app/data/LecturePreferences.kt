package com.lecturemode.app.data

import android.content.Context
import android.content.SharedPreferences
import com.lecturemode.app.state.DurationPreset

/**
 * Хранилище пользовательских настроек между запусками приложения на базе SharedPreferences.
 * Сохраняет выбранную длительность таймера, ключевое слово для поиска лекции,
 * целевой пакет приложения и флаг отложенного автозапуска после включения службы в настройках.
 */
class LecturePreferences(context: Context) {

    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    /**
     * Выбранный пресет таймера: «10 сек (Тест)» или «5 минут».
     */
    var durationPreset: DurationPreset
        get() {
            val savedName = prefs.getString(KEY_DURATION_PRESET, DurationPreset.TEN_SECONDS.name)
            return DurationPreset.entries.firstOrNull { it.name == savedName }
                ?: DurationPreset.TEN_SECONDS
        }
        set(value) {
            prefs.edit().putString(KEY_DURATION_PRESET, value.name).apply()
        }

    /**
     * Ключевое слово для поиска лекции в дереве интерфейса целевого приложения.
     */
    var lectureKeyword: String
        get() = prefs.getString(KEY_LECTURE_KEYWORD, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_LECTURE_KEYWORD, value.trim()).apply()
        }

    /**
     * Имя пакета целевого приложения (по умолчанию YouTube: com.google.android.youtube).
     */
    var targetPackage: String
        get() = prefs.getString(KEY_TARGET_PACKAGE, DEFAULT_TARGET_PACKAGE)
            ?.takeIf { it.isNotBlank() }
            ?: DEFAULT_TARGET_PACKAGE
        set(value) {
            prefs.edit().putString(KEY_TARGET_PACKAGE, value.trim().ifBlank { DEFAULT_TARGET_PACKAGE }).apply()
        }

    /**
     * Флаг отложенного автозапуска.
     * Устанавливается в true, когда пользователь нажал «Запустить режим лекции»
     * при выключенной службе и был перенаправлен в системные настройки.
     * Как только служба подключается, она считывает этот флаг и мгновенно запускает режим.
     */
    var pendingAutoStart: Boolean
        get() = prefs.getBoolean(KEY_PENDING_AUTO_START, false)
        set(value) {
            prefs.edit().putBoolean(KEY_PENDING_AUTO_START, value).apply()
        }

    companion object {
        private const val PREFS_NAME = "lecture_mode_prefs"
        private const val KEY_DURATION_PRESET = "duration_preset"
        private const val KEY_LECTURE_KEYWORD = "lecture_keyword"
        private const val KEY_TARGET_PACKAGE = "target_package"
        private const val KEY_PENDING_AUTO_START = "pending_auto_start"

        /** Целевое приложение по умолчанию — официальный клиент YouTube */
        const val DEFAULT_TARGET_PACKAGE = "com.google.android.youtube"
    }
}
