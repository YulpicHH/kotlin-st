package com.lecturemode.app.automation

import android.view.accessibility.AccessibilityNodeInfo
import com.lecturemode.app.state.LectureRules
import com.lecturemode.app.util.LectureLogger
import java.util.ArrayDeque

/**
 * Поисковик целевого элемента лекции в иерархии [AccessibilityNodeInfo].
 *
 * Гарантии безопасности и производительности:
 * - Ограниченная глубина обхода дерева ([MAX_TREE_DEPTH]) и лимит узлов ([MAX_VISITED_NODES]);
 * - Полное отсутствие рекурсивных бесконечных циклов (используется итеративный BFS);
 * - Сначала ищет по пользовательскому ключевому слову, затем по резервным кнопкам
 *   ["Play", "Воспроизвести", "Смотреть"];
 * - Поднимается к ближайшему кликабельному родителю (не более [MAX_PARENT_HOPS] шагов)
 *   и выполняет [AccessibilityNodeInfo.ACTION_CLICK].
 */
class LectureNodeFinder {

    /**
     * Результат одного прохода поиска и нажатия по дереву интерфейса.
     */
    sealed class SearchResult {
        data class Clicked(val matchedToken: String, val label: String) : SearchResult()
        data object NotFound : SearchResult()
    }

    /**
     * Выполняет один ограниченный проход по [rootNode] и пытается нажать найденный элемент.
     *
     * @param rootNode корневой узел активного окна (rootInActiveWindow)
     * @param userKeyword введённое пользователем ключевое слово (может быть пустым)
     * @param expectedPackage имя пакета целевого приложения (для отсечения чужих окон)
     */
    fun findAndClick(
        rootNode: AccessibilityNodeInfo?,
        userKeyword: String,
        expectedPackage: String
    ): SearchResult {
        if (rootNode == null) {
            LectureLogger.d(COMPONENT, "rootInActiveWindow == null, пропускаем проход.")
            return SearchResult.NotFound
        }

        val rootPackage = rootNode.packageName?.toString().orEmpty()
        if (expectedPackage.isNotBlank() && rootPackage.isNotBlank() && rootPackage != expectedPackage) {
            LectureLogger.d(
                COMPONENT,
                "Активное окно принадлежит '$rootPackage', ожидаем '$expectedPackage'."
            )
            return SearchResult.NotFound
        }

        // Формируем приоритетный список токенов: сначала ключевое слово, затем Play/Воспроизвести/Смотреть
        val searchTargets = LectureRules.buildSearchTargets(userKeyword)
        for (token in searchTargets) {
            val matchedNode = findNodeByToken(rootNode, token)
            if (matchedNode != null) {
                val label = (matchedNode.text ?: matchedNode.contentDescription ?: token).toString()
                val clicked = performClickWithParentFallback(matchedNode)
                if (clicked) {
                    LectureLogger.i(
                        COMPONENT,
                        "Успешный ACTION_CLICK по элементу '$label' (совпадение по '$token')."
                    )
                    return SearchResult.Clicked(matchedToken = token, label = label)
                } else {
                    LectureLogger.w(
                        COMPONENT,
                        "Узел '$label' найден, но ACTION_CLICK вернул false."
                    )
                }
            }
        }

        return SearchResult.NotFound
    }

    /**
     * Итеративный обход в ширину (BFS) со строгим ограничением глубины и количества узлов.
     * Исключает зависания и переполнение стека на сложных экранах YouTube.
     */
    private fun findNodeByToken(
        root: AccessibilityNodeInfo,
        token: String
    ): AccessibilityNodeInfo? {
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        queue.add(root to 0)
        var visited = 0

        while (queue.isNotEmpty() && visited < MAX_VISITED_NODES) {
            val (node, depth) = queue.removeFirst()
            visited++

            if (node.isVisibleToUser &&
                LectureRules.matchesToken(node.text, node.contentDescription, token)
            ) {
                return node
            }

            if (depth >= MAX_TREE_DEPTH) continue

            val childCount = node.childCount
            for (i in 0 until childCount) {
                if (visited + queue.size >= MAX_VISITED_NODES) break
                val child = node.getChild(i) ?: continue
                queue.add(child to (depth + 1))
            }
        }

        return null
    }

    /**
     * Выполняет ACTION_CLICK по самому узлу или поднимается вверх по иерархии
     * до ближайшего кликабельного контейнера (ограничено [MAX_PARENT_HOPS]).
     */
    private fun performClickWithParentFallback(startNode: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = startNode
        var hops = 0

        while (current != null && hops <= MAX_PARENT_HOPS) {
            if (current.isEnabled && current.isClickable) {
                val success = current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                if (success) return true
            }
            current = current.parent
            hops++
        }

        // Последняя попытка нажать напрямую исходный узел (если он принимает ACTION_CLICK без флага isClickable)
        return startNode.isEnabled && startNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    companion object {
        private const val COMPONENT = "NodeFinder"

        /** Максимальная глубина обхода дерева View */
        private const val MAX_TREE_DEPTH = 25

        /** Максимальное число узлов за один проход поиска */
        private const val MAX_VISITED_NODES = 600

        /** Максимальное число шагов вверх к кликабельному родителю */
        private const val MAX_PARENT_HOPS = 8
    }
}
