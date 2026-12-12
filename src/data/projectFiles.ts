import workflowYaml from '../../.github/workflows/android-build.yml?raw';
import manifestXml from '../../app/src/main/AndroidManifest.xml?raw';
import serviceConfigXml from '../../app/src/main/res/xml/accessibility_service_config.xml?raw';
import appBuildGradle from '../../app/build.gradle.kts?raw';
import libsVersionsToml from '../../gradle/libs.versions.toml?raw';
import mainActivityKt from '../../app/src/main/java/com/lecturemode/app/ui/MainActivity.kt?raw';
import mainViewModelKt from '../../app/src/main/java/com/lecturemode/app/ui/MainViewModel.kt?raw';
import accessibilityServiceKt from '../../app/src/main/java/com/lecturemode/app/service/LectureAccessibilityService.kt?raw';
import lockOverlayManagerKt from '../../app/src/main/java/com/lecturemode/app/overlay/LockOverlayManager.kt?raw';
import timerControllerKt from '../../app/src/main/java/com/lecturemode/app/timer/LectureTimerController.kt?raw';
import nodeFinderKt from '../../app/src/main/java/com/lecturemode/app/automation/LectureNodeFinder.kt?raw';
import targetLauncherKt from '../../app/src/main/java/com/lecturemode/app/automation/TargetAppLauncher.kt?raw';
import statusMonitorKt from '../../app/src/main/java/com/lecturemode/app/util/AccessibilityStatusMonitor.kt?raw';
import stateRepoKt from '../../app/src/main/java/com/lecturemode/app/state/LectureStateRepository.kt?raw';
import stateKt from '../../app/src/main/java/com/lecturemode/app/state/LectureState.kt?raw';
import prefsKt from '../../app/src/main/java/com/lecturemode/app/data/LecturePreferences.kt?raw';
import loggerKt from '../../app/src/main/java/com/lecturemode/app/util/LectureLogger.kt?raw';
import appClassKt from '../../app/src/main/java/com/lecturemode/app/LectureModeApp.kt?raw';
import unitTestKt from '../../app/src/test/java/com/lecturemode/app/LectureLogicTest.kt?raw';
import activityMainXml from '../../app/src/main/res/layout/activity_main.xml?raw';
import overlayLockXml from '../../app/src/main/res/layout/overlay_lecture_lock.xml?raw';
import readmeMd from '../../README.md?raw';

export interface ProjectFileEntry {
  id: string;
  path: string;
  group: 'CI / Gradle' | 'Kotlin' | 'XML и манифест' | 'Тесты и документация';
  summary: string;
  content: string;
}

export const PROJECT_FILES: ProjectFileEntry[] = [
  {
    id: 'workflow',
    path: '.github/workflows/android-build.yml',
    group: 'CI / Gradle',
    summary: 'Автоматическая сборка APK и прогон unit-тестов на GitHub Actions',
    content: workflowYaml,
  },
  {
    id: 'app-gradle',
    path: 'app/build.gradle.kts',
    group: 'CI / Gradle',
    summary: 'Gradle Kotlin DSL, minSdk 29, targetSdk 35, ViewBinding',
    content: appBuildGradle,
  },
  {
    id: 'libs-toml',
    path: 'gradle/libs.versions.toml',
    group: 'CI / Gradle',
    summary: 'Каталог версий AGP 8.7.3, Kotlin 2.0.21, Material 3',
    content: libsVersionsToml,
  },
  {
    id: 'service',
    path: 'app/src/main/java/com/lecturemode/app/service/LectureAccessibilityService.kt',
    group: 'Kotlin',
    summary: 'AccessibilityService: автостарт, оверлей, таймер, защита настроек',
    content: accessibilityServiceKt,
  },
  {
    id: 'overlay',
    path: 'app/src/main/java/com/lecturemode/app/overlay/LockOverlayManager.kt',
    group: 'Kotlin',
    summary: 'TYPE_ACCESSIBILITY_OVERLAY, рамка 3dp, аварийный сброс за 3 сек',
    content: lockOverlayManagerKt,
  },
  {
    id: 'main-activity',
    path: 'app/src/main/java/com/lecturemode/app/ui/MainActivity.kt',
    group: 'Kotlin',
    summary: 'Главный XML-экран, ViewBinding, переход в Accessibility Settings',
    content: mainActivityKt,
  },
  {
    id: 'main-viewmodel',
    path: 'app/src/main/java/com/lecturemode/app/ui/MainViewModel.kt',
    group: 'Kotlin',
    summary: 'ViewModel с сохранением состояния при повороте экрана',
    content: mainViewModelKt,
  },
  {
    id: 'node-finder',
    path: 'app/src/main/java/com/lecturemode/app/automation/LectureNodeFinder.kt',
    group: 'Kotlin',
    summary: 'Ограниченный BFS-поиск узлов в rootInActiveWindow и ACTION_CLICK',
    content: nodeFinderKt,
  },
  {
    id: 'launcher',
    path: 'app/src/main/java/com/lecturemode/app/automation/TargetAppLauncher.kt',
    group: 'Kotlin',
    summary: 'Безопасный запуск TARGET_PACKAGE (com.google.android.youtube)',
    content: targetLauncherKt,
  },
  {
    id: 'timer',
    path: 'app/src/main/java/com/lecturemode/app/timer/LectureTimerController.kt',
    group: 'Kotlin',
    summary: 'Выделенный контроллер обратного отсчёта на корутинах',
    content: timerControllerKt,
  },
  {
    id: 'status-monitor',
    path: 'app/src/main/java/com/lecturemode/app/util/AccessibilityStatusMonitor.kt',
    group: 'Kotlin',
    summary: 'ContentObserver статуса службы в системных настройках Android',
    content: statusMonitorKt,
  },
  {
    id: 'state-repo',
    path: 'app/src/main/java/com/lecturemode/app/state/LectureStateRepository.kt',
    group: 'Kotlin',
    summary: 'Реактивный StateFlow/SharedFlow между Activity и Service',
    content: stateRepoKt,
  },
  {
    id: 'state-models',
    path: 'app/src/main/java/com/lecturemode/app/state/LectureState.kt',
    group: 'Kotlin',
    summary: 'Модели фаз, команд и чистые правила LectureRules',
    content: stateKt,
  },
  {
    id: 'prefs',
    path: 'app/src/main/java/com/lecturemode/app/data/LecturePreferences.kt',
    group: 'Kotlin',
    summary: 'Сохранение настроек в SharedPreferences между запусками',
    content: prefsKt,
  },
  {
    id: 'logger',
    path: 'app/src/main/java/com/lecturemode/app/util/LectureLogger.kt',
    group: 'Kotlin',
    summary: 'Логирование событий в Logcat под тегом LectureMode',
    content: loggerKt,
  },
  {
    id: 'app-class',
    path: 'app/src/main/java/com/lecturemode/app/LectureModeApp.kt',
    group: 'Kotlin',
    summary: 'Точка входа Application',
    content: appClassKt,
  },
  {
    id: 'manifest',
    path: 'app/src/main/AndroidManifest.xml',
    group: 'XML и манифест',
    summary: 'Объявление MainActivity, LectureAccessibilityService и <queries>',
    content: manifestXml,
  },
  {
    id: 'service-xml',
    path: 'app/src/main/res/xml/accessibility_service_config.xml',
    group: 'XML и манифест',
    summary: 'Конфигурация AccessibilityService (canRetrieveWindowContent)',
    content: serviceConfigXml,
  },
  {
    id: 'layout-main',
    path: 'app/src/main/res/layout/activity_main.xml',
    group: 'XML и манифест',
    summary: 'Разметка главного экрана Material Design 3',
    content: activityMainXml,
  },
  {
    id: 'layout-overlay',
    path: 'app/src/main/res/layout/overlay_lecture_lock.xml',
    group: 'XML и манифест',
    summary: 'Разметка защитного оверлея (рамка 3dp + капсула таймера)',
    content: overlayLockXml,
  },
  {
    id: 'unit-test',
    path: 'app/src/test/java/com/lecturemode/app/LectureLogicTest.kt',
    group: 'Тесты и документация',
    summary: 'JUnit-тесты форматирования таймера и поиска элементов',
    content: unitTestKt,
  },
  {
    id: 'readme',
    path: 'README.md',
    group: 'Тесты и документация',
    summary: 'Полная инструкция на русском языке и ограничения',
    content: readmeMd,
  },
];
