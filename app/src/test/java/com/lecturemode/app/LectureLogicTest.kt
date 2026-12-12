package com.lecturemode.app

import com.lecturemode.app.state.DurationPreset
import com.lecturemode.app.state.LectureRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Модульные тесты чистой бизнес-логики приложения «Режим лекции»:
 * форматирование таймера, приоритет поисковых токенов и сопоставление текста узлов.
 */
class LectureLogicTest {

    @Test
    fun formatCountdown_formatsZeroTenAndFiveMinutesCorrectly() {
        assertEquals("00:00", LectureRules.formatCountdown(0L))
        assertEquals("00:00", LectureRules.formatCountdown(-5L))
        assertEquals("00:10", LectureRules.formatCountdown(DurationPreset.TEN_SECONDS.durationSeconds))
        assertEquals("05:00", LectureRules.formatCountdown(DurationPreset.FIVE_MINUTES.durationSeconds))
        assertEquals("01:05", LectureRules.formatCountdown(65L))
    }

    @Test
    fun buildSearchTargets_prioritizesUserKeywordBeforeFallbackButtons() {
        val withKeyword = LectureRules.buildSearchTargets("  Квантовая физика  ")
        assertEquals(
            listOf("Квантовая физика", "Play", "Воспроизвести", "Смотреть"),
            withKeyword
        )

        val emptyKeyword = LectureRules.buildSearchTargets("   ")
        assertEquals(
            listOf("Play", "Воспроизвести", "Смотреть"),
            emptyKeyword
        )
    }

    @Test
    fun matchesToken_matchesTextOrContentDescriptionCaseInsensitively() {
        assertTrue(LectureRules.matchesToken("Лекция 1: Квантовая физика", null, "квантовая"))
        assertTrue(LectureRules.matchesToken(null, "Воспроизвести видео", "воспроизвести"))
        assertTrue(LectureRules.matchesToken("Play video", null, "PLAY"))
        assertFalse(LectureRules.matchesToken("Настройки канала", "Меню", "Смотреть"))
        assertFalse(LectureRules.matchesToken("Любой текст", null, "   "))
    }
}
