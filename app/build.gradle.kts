// Конфигурация модуля приложения :app (Gradle Kotlin DSL)
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.lecturemode.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.lecturemode.app"
        // Минимальная поддерживаемая версия — Android 10 (API 29)
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            isDebuggable = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    // Включаем ViewBinding для типобезопасной работы с XML-разметками (без Jetpack Compose)
    buildFeatures {
        viewBinding = true
    }
}

dependencies {
    // Базовые библиотеки AndroidX и Material Design 3 (без лишних сторонних зависимостей)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.kotlinx.coroutines.android)

    // Модульное тестирование логики состояния и поиска элементов
    testImplementation(libs.junit)
}
