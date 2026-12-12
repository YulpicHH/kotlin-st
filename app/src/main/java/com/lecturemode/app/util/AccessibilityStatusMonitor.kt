package com.lecturemode.app.util

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.view.accessibility.AccessibilityManager
import com.lecturemode.app.service.LectureAccessibilityService

/**
 * Монитор статуса включения [LectureAccessibilityService] в системных настройках Android.
 *
 * Использует [ContentObserver] для отслеживания ключа [Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES]
 * в реальном времени, а также дублирующую проверку через [AccessibilityManager] для надёжности
 * на прошивках MIUI, HyperOS, Samsung OneUI и Stock Android.
 */
class AccessibilityStatusMonitor(
    context: Context,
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
        } catch (e: Exception) {
            LectureLogger.e(COMPONENT, "Не удалось зарегистрировать ContentObserver", e)
        }
        // Всегда передаём актуальное состояние, даже если ContentObserver недоступен
        onStatusChanged(isServiceEnabled(appContext))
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
         * Проверяет, включён ли [LectureAccessibilityService] в системе.
         * Использует два независимых источника (AccessibilityManager + Settings.Secure)
         * с полной защитой от SecurityException на нестандартных OEM-прошивках.
         */
        fun isServiceEnabled(context: Context): Boolean {
            val expectedComponent = ComponentName(context, LectureAccessibilityService::class.java)

            // 1. Проверка через системный AccessibilityManager (самый надёжный способ на Android 10–15)
            try {
                val manager = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
                val runningServices = manager?.getEnabledAccessibilityServiceList(
                    AccessibilityServiceInfo.FEEDBACK_ALL_MASK
                ).orEmpty()
                for (serviceInfo in runningServices) {
                    val info = serviceInfo.resolveInfo?.serviceInfo ?: continue
                    if (info.packageName == expectedComponent.packageName &&
                        info.name == expectedComponent.className
                    ) {
                        return true
                    }
                }
            } catch (e: Exception) {
                LectureLogger.w(COMPONENT, "Проверка через AccessibilityManager недоступна: ${e.message}")
            }

            // 2. Проверка через Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            return try {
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
                false
            } catch (e: Exception) {
                LectureLogger.w(COMPONENT, "Проверка через Settings.Secure недоступна: ${e.message}")
                false
            }
        }
    }
}
