package com.lecturemode.app.util

import android.content.ComponentName
import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import com.lecturemode.app.service.LectureAccessibilityService

/**
 * Монитор статуса включения [LectureAccessibilityService] в системных настройках Android.
 *
 * Использует [ContentObserver] для отслеживания ключа [Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES]
 * в реальном времени, пока пользователь находится на экране системных настроек.
 */
class AccessibilityStatusMonitor(
    private val context: Context,
    private val onStatusChanged: (Boolean) -> Unit
) {

    private val appContext = context.applicationContext
    private var isRegistered = false

    private val contentObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            super.onChange(selfChange)
            val enabled = isServiceEnabled(appContext)
            LectureLogger.i(COMPONENT, "Обнаружено изменение статуса службы в настройках: enabled=$enabled")
            onStatusChanged(enabled)
        }
    }

    /**
     * Начинает отслеживание изменений системных настроек специальных возможностей.
     */
    fun startMonitoring() {
        if (isRegistered) return
        try {
            val uri = Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            appContext.contentResolver.registerContentObserver(uri, false, contentObserver)
            isRegistered = true
            // Сразу передаём актуальное состояние
            onStatusChanged(isServiceEnabled(appContext))
        } catch (e: Exception) {
            LectureLogger.e(COMPONENT, "Не удалось зарегистрировать ContentObserver", e)
        }
    }

    /**
     * Прекращает отслеживание изменений, чтобы избежать утечек ресурсов.
     */
    fun stopMonitoring() {
        if (!isRegistered) return
        try {
            appContext.contentResolver.unregisterContentObserver(contentObserver)
        } catch (e: Exception) {
            LectureLogger.w(COMPONENT, "Ошибка при отписке ContentObserver: ${e.message}")
        } finally {
            isRegistered = false
        }
    }

    companion object {
        private const val COMPONENT = "StatusMonitor"

        /**
         * Проверяет, включён ли [LectureAccessibilityService] в системном списке
         * активных служб специальных возможностей.
         */
        fun isServiceEnabled(context: Context): Boolean {
            val expectedComponent = ComponentName(context, LectureAccessibilityService::class.java)
            val enabledServices = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false

            val splitter = TextUtils.SimpleStringSplitter(':')
            splitter.setString(enabledServices)
            while (splitter.hasNext()) {
                val componentString = splitter.next()
                val enabledComponent = ComponentName.unflattenFromString(componentString)
                if (enabledComponent != null && enabledComponent == expectedComponent) {
                    return true
                }
            }
            return false
        }
    }
}
