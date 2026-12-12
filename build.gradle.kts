// Корневой build.gradle.kts — объявление плагинов для всех подпроектов
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
}
