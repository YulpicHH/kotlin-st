package com.lecturemode.app.automation

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import com.lecturemode.app.util.LectureLogger

/**
 * Отвечает за безопасный запуск целевого приложения (по умолчанию com.google.android.youtube)
 * из контекста AccessibilityService после истечения таймера.
 *
 * Учитывает особенности Android 10 / Android 11 (API 29–30):
 * - Резервный поиск стартового Intent через PackageManager.queryIntentActivities;
 * - Запуск через startActivity с резервным PendingIntent.send() для обхода ограничений
 *   фонового запуска Activity (BAL) на прошивках Android 11.
 */
class TargetAppLauncher(private val context: Context) {

    /**
     * Результат попытки запуска целевого приложения.
     */
    sealed class LaunchResult {
        data object Success : LaunchResult()
        data class Failure(val reason: String) : LaunchResult()
    }

    /**
     * Запускает приложение по имени пакета [targetPackage].
     * Не снимает защитный оверлей и возвращает структурированный результат запуска.
     */
    fun launch(targetPackage: String): LaunchResult {
        return try {
            val launchIntent = resolveLaunchIntent(targetPackage)
            if (launchIntent == null) {
                val msg = "Пакет $targetPackage не найден или не имеет стартового Activity."
                LectureLogger.e(COMPONENT, msg)
                return LaunchResult.Failure(msg)
            }

            launchIntent.addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED or
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
            )

            try {
                context.startActivity(launchIntent)
            } catch (directError: Exception) {
                LectureLogger.w(
                    COMPONENT,
                    "Прямой startActivity($targetPackage) не сработал (${directError.message}), пробуем PendingIntent."
                )
                val pendingIntent = PendingIntent.getActivity(
                    context,
                    LAUNCH_REQUEST_CODE,
                    launchIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                pendingIntent.send()
            }

            LectureLogger.i(COMPONENT, "Успешно отправлен Intent запуска приложения: $targetPackage")
            LaunchResult.Success
        } catch (e: Exception) {
            val msg = "Ошибка запуска $targetPackage: ${e.localizedMessage ?: e.javaClass.simpleName}"
            LectureLogger.e(COMPONENT, msg, e)
            LaunchResult.Failure(msg)
        }
    }

    /**
     * Ищет стартовый Intent приложения с учётом ограничений видимости пакетов Android 11+ (API 30+).
     */
    @Suppress("DEPRECATION")
    private fun resolveLaunchIntent(targetPackage: String): Intent? {
        val pm = context.packageManager

        // 1. Стандартный способ через getLaunchIntentForPackage
        pm.getLaunchIntentForPackage(targetPackage)?.let { return it }

        // 2. Резервный поиск через MAIN/LAUNCHER (помогает на части прошивок Android 11)
        val mainIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
            setPackage(targetPackage)
        }
        val activities = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(mainIntent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            pm.queryIntentActivities(mainIntent, 0)
        }
        val firstActivity = activities.firstOrNull()?.activityInfo
        if (firstActivity != null) {
            return Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                setClassName(firstActivity.packageName, firstActivity.name)
            }
        }

        // 3. Специальный fallback для YouTube, если основной launcher-компонент скрыт прошивкой
        if (targetPackage == "com.google.android.youtube") {
            val ytIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com")).apply {
                setPackage(targetPackage)
            }
            val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.resolveActivity(ytIntent, PackageManager.ResolveInfoFlags.of(0L))
            } else {
                pm.resolveActivity(ytIntent, 0)
            }
            if (resolved != null) return ytIntent
        }

        return null
    }

    companion object {
        private const val COMPONENT = "TargetLauncher"
        private const val LAUNCH_REQUEST_CODE = 1042
    }
}
