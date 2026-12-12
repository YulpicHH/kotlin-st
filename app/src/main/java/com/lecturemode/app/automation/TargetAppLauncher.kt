package com.lecturemode.app.automation

import android.content.Context
import android.content.Intent
import com.lecturemode.app.util.LectureLogger

/**
 * Отвечает за безопасный запуск целевого приложения (по умолчанию com.google.android.youtube)
 * из контекста AccessibilityService после истечения таймера.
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
            val launchIntent: Intent? = context.packageManager.getLaunchIntentForPackage(targetPackage)
            if (launchIntent == null) {
                val msg = "Пакет $targetPackage не найден или не имеет стартового Activity."
                LectureLogger.e(COMPONENT, msg)
                return LaunchResult.Failure(msg)
            }

            launchIntent.addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
            )
            context.startActivity(launchIntent)
            LectureLogger.i(COMPONENT, "Успешно отправлен Intent запуска приложения: $targetPackage")
            LaunchResult.Success
        } catch (e: Exception) {
            val msg = "Ошибка запуска $targetPackage: ${e.localizedMessage ?: e.javaClass.simpleName}"
            LectureLogger.e(COMPONENT, msg, e)
            LaunchResult.Failure(msg)
        }
    }

    companion object {
        private const val COMPONENT = "TargetLauncher"
    }
}
