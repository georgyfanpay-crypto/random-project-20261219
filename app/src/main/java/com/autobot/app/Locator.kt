package com.autobot.app

import android.content.Context
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import kotlin.math.abs
import kotlin.math.max

/** Кнопки ленты: стандартные положения (доли окна) и слова для поиска по подписи. */
enum class Btn(val fx: Double, val fy: Double, val keys: List<String>, val label: String) {
    PLUS(0.9213, 0.5425, listOf("подписаться", "follow"), "«+» подписка (у аватарки)"),
    HEART(0.9213, 0.5950, listOf("нравится", "лайк", "like"), "❤ лайк"),
    COMMENT(0.9213, 0.6592, listOf("комментар", "comment"), "💬 комментарии"),
    SAVE(0.9213, 0.7217, listOf("избранн", "сохран", "favorite", "save", "bookmark"), "🔖 избранное"),
    SHARE(0.9213, 0.7833, listOf("поделиться", "share"), "↪ поделиться")
}

class Pt(val x: Float, val y: Float)

/**
 * Определяет, куда нажимать. Порядок:
 * 1) ручная калибровка пользователя;
 * 2) поиск кнопки на экране по подписи;
 * 3) поиск вертикальной группы кнопок;
 * 4) стандартное положение с учётом ориентации окна.
 */
class Locator(private val ctx: Context) {

    fun toPx(win: Rect, fx: Double, fy: Double): Pt =
        Pt((win.left + win.width() * fx).toFloat(), (win.top + win.height() * fy).toFloat())

    private fun fallbackPoint(b: Btn, win: Rect): Pt {
        if (win.width() > win.height() * 1.15) {
            val ys = listOf(0.18, 0.34, 0.50, 0.66, 0.82)
            return toPx(win, 0.91, ys[b.ordinal])
        }
        return toPx(win, b.fx, b.fy)
    }

    private fun calibrated(b: Btn): Pair<Double, Double>? {
        val s = Prefs(ctx).calib.split(";").getOrNull(b.ordinal) ?: return null
        val xy = s.split(",")
        if (xy.size != 2) return null
        val x = xy[0].toDoubleOrNull() ?: return null
        val y = xy[1].toDoubleOrNull() ?: return null
        return Pair(x, y)
    }

    fun calibratedSend(win: Rect): Pt? {
        val xy = Prefs(ctx).calibratedSend.split(",")
        if (xy.size != 2) return null
        val x = xy[0].toDoubleOrNull() ?: return null
        val y = xy[1].toDoubleOrNull() ?: return null
        if (x !in 0.0..1.0 || y !in 0.0..1.0) return null
        return toPx(win, x, y)
    }

    /** Видимая кнопка плюса подписки. Резервная точка не считается найденным крестиком:
     *  это позволяет не нажимать в пустоту и не подписываться без явного плюса.
     */
    fun findSubscriptionCross(nodes: List<AccessibilityNodeInfo>, win: Rect): Pt? {
        var best: Pt? = null
        var bestScore = Float.NEGATIVE_INFINITY
        for (n in nodes) {
            val r = usableRect(n, win) ?: continue
            if (r.width() > win.width() * 0.20 || r.height() > win.height() * 0.20) continue
            val l = label(n)
            if (l.contains("отписаться") || l.contains("отмена подпис")) continue
            val exactPlus = l.trim() == "+"
            val subscriptionLabel = l.contains("подписаться") ||
                l.contains("подпис") ||
                l.contains("follow")
            if (!exactPlus && !subscriptionLabel) continue

            val score = (if (subscriptionLabel) 1000f else 0f) +
                (if (n.isClickable) 500f else 0f) -
                abs(r.centerX() - win.left - win.width() * 0.92f) / win.width().coerceAtLeast(1) * 100f -
                abs(r.centerY() - win.top - win.height() * 0.54f) / win.height().coerceAtLeast(1) * 50f
            if (score > bestScore) {
                bestScore = score
                best = Pt(r.exactCenterX(), r.exactCenterY())
            }
        }
        return best
    }

    private fun rect(n: AccessibilityNodeInfo): Rect {
        val r = Rect()
        n.getBoundsInScreen(r)
        return r
    }

    private fun usableRect(n: AccessibilityNodeInfo, win: Rect): Rect? {
        if (!n.isVisibleToUser) return null
        val r = rect(n)
        if (!r.intersect(win) || r.width() < 10 || r.height() < 10) return null
        return r
    }

    private fun label(n: AccessibilityNodeInfo): String =
        ((n.text?.toString() ?: "") + " " + (n.contentDescription?.toString() ?: "")).lowercase()

    private fun semanticRailX(nodes: List<AccessibilityNodeInfo>, win: Rect): Float? {
        val anchors = nodes.mapNotNull { n ->
            val matchedButtons = Btn.values().filter { b -> b.keys.any { label(n).contains(it) } }
            val r = usableRect(n, win) ?: return@mapNotNull null
            if (matchedButtons.isEmpty() || r.width() > win.width() * 0.45 ||
                r.height() > win.height() * 0.35
            ) {
                null
            } else {
                matchedButtons.map { it.ordinal to r.centerX() }
            }
        }.flatten()
        if (anchors.map { it.first }.distinct().size < 2) return null
        return anchors.map { it.second }.sorted()[anchors.size / 2].toFloat()
    }

    private fun structuralRail(nodes: List<AccessibilityNodeInfo>, win: Rect): List<Rect>? {
        val candidates = nodes.mapNotNull { n ->
            if (!n.isClickable) return@mapNotNull null
            val r = usableRect(n, win) ?: return@mapNotNull null
            if (r.width() > win.width() * 0.20 || r.height() > win.height() * 0.17 ||
                r.centerX() < win.left + win.width() * 0.55
            ) {
                null
            } else {
                r
            }
        }.sortedBy { it.centerX() }

        val columns = mutableListOf<MutableList<Rect>>()
        for (r in candidates) {
            val column = columns.firstOrNull { items ->
                abs(items.map { it.centerX() }.average() - r.centerX()) < win.width() * 0.10
            } ?: mutableListOf<Rect>().also { columns.add(it) }
            if (column.none {
                    abs(it.centerX() - r.centerX()) < win.width() * 0.025 &&
                        abs(it.centerY() - r.centerY()) < win.height() * 0.025
                }
            ) {
                column.add(r)
            }
        }

        return columns
            .filter { it.size == Btn.values().size }
            .filter { it.maxOf { r -> r.centerY() } - it.minOf { r -> r.centerY() } > win.height() * 0.25 }
            .maxByOrNull { it.map { r -> r.centerX() }.average() }
            ?.sortedBy { it.centerY() }
    }

    fun resolve(b: Btn, nodes: List<AccessibilityNodeInfo>, win: Rect): Pt {
        calibrated(b)?.let { return toPx(win, it.first, it.second) }

        val def = fallbackPoint(b, win)
        val w = win.width().coerceAtLeast(1)
        val railX = semanticRailX(nodes, win)
        var best: Pt? = null
        var bestScore = Float.NEGATIVE_INFINITY
        for (n in nodes) {
            val l = label(n)
            if (l.isBlank() || b.keys.none { l.contains(it) }) continue
            val r = usableRect(n, win) ?: continue
            if (r.width() > win.width() * 0.45 || r.height() > win.height() * 0.35) continue
            val railScore = railX?.let { 300f - abs(r.centerX() - it) / w * 200f } ?: 0f
            val score = (if (n.isClickable) 500f else 0f) + railScore -
                abs(r.centerX() - def.x) / w * 100f -
                abs(r.centerY() - def.y) / win.height().coerceAtLeast(1) * 50f
            if (score > bestScore) {
                bestScore = score
                best = Pt(r.exactCenterX(), r.exactCenterY())
            }
        }
        if (best != null) return best

        structuralRail(nodes, win)?.getOrNull(b.ordinal)?.let {
            return Pt(it.exactCenterX(), it.exactCenterY())
        }
        return def
    }

    /** Центр наиболее вероятного поля комментария. */
    fun inputCenter(nodes: List<AccessibilityNodeInfo>, win: Rect): Pt? {
        val inputs = nodes.mapNotNull { n ->
            if (n.className?.toString() != "android.widget.EditText") return@mapNotNull null
            val r = usableRect(n, win) ?: return@mapNotNull null
            n to r
        }
        val best = inputs.maxByOrNull { (node, r) ->
            val text = label(node)
            val commentField = listOf("коммент", "comment", "ответ", "reply").any { text.contains(it) }
            (if (commentField) 1000f else 0f) +
                (r.centerY() - win.top).toFloat() / win.height().coerceAtLeast(1) * 100f
        } ?: return null
        return Pt(best.second.exactCenterX(), best.second.exactCenterY())
    }

    fun fallbackInput(win: Rect): Pt =
        if (win.width() > win.height() * 1.15) toPx(win, 0.55, 0.92) else toPx(win, 0.50, 0.931)

    fun fallbackSend(field: Rect, win: Rect): Pt {
        val x = minOf(field.right - field.height() * 0.25f, win.right - win.width() * 0.025f)
            .coerceAtLeast(field.left.toFloat())
        return Pt(x, field.exactCenterY())
    }

    fun fallbackClose(win: Rect): Pt =
        if (win.width() > win.height() * 1.15) toPx(win, 0.96, 0.08) else toPx(win, 0.9398, 0.3458)

    fun fallbackRepost(win: Rect): Pt =
        if (win.width() > win.height() * 1.15) toPx(win, 0.50, 0.72) else toPx(win, 0.101, 0.766)

    fun findLabeled(nodes: List<AccessibilityNodeInfo>, keys: List<String>, win: Rect): Pt? {
        val best = nodes.mapNotNull { n ->
            if (keys.none { label(n).contains(it) }) return@mapNotNull null
            val r = usableRect(n, win) ?: return@mapNotNull null
            if (r.width() > win.width() * 0.45 || r.height() > win.height() * 0.35) return@mapNotNull null
            val score = (if (n.isClickable) 1000 else 0) -
                abs(r.centerX() - win.exactCenterX()) / win.width().coerceAtLeast(1) * 100
            score to r
        }.maxByOrNull { it.first } ?: return null
        return Pt(best.second.exactCenterX(), best.second.exactCenterY())
    }

    /** Кнопка отправки ищется рядом с полем, независимо от расположения панели. */
    fun findSend(nodes: List<AccessibilityNodeInfo>, field: Rect, win: Rect): Pt? {
        val keys = listOf("отправить", "send", "опубликовать", "комментировать")
        var best: Pt? = null
        var bestScore = Float.NEGATIVE_INFINITY
        val maxDx = max(field.width() * 1.5f, win.width() * 0.25f)
        val maxDy = max(field.height() * 1.5f, win.height() * 0.18f)
        for (n in nodes) {
            if (n.className?.toString() == "android.widget.EditText") continue
            val r = usableRect(n, win) ?: continue
            if (r.width() > win.width() * 0.35 || r.height() > win.height() * 0.25) continue
            val dx = abs(r.centerX() - field.centerX()).toFloat()
            val dy = abs(r.centerY() - field.centerY()).toFloat()
            if (dx > maxDx || dy > maxDy) continue
            val byLabel = keys.any { label(n).contains(it) }
            val byPos = n.isClickable && r.centerX() >= field.centerX() - field.width() * 0.1
            if (!byLabel && !byPos) continue
            val score = (if (byLabel) 10000f else 0f) +
                (if (n.isClickable) 1000f else 0f) -
                dx / win.width().coerceAtLeast(1) * 200f -
                dy / win.height().coerceAtLeast(1) * 200f
            if (score > bestScore) {
                bestScore = score
                best = Pt(r.exactCenterX(), r.exactCenterY())
            }
        }
        return best
    }

    /** Крестик закрытия шторки комментариев. */
    fun findClose(nodes: List<AccessibilityNodeInfo>, win: Rect): Pt? {
        val keys = listOf("закрыть", "close")
        return findLabeled(nodes, keys, win)
    }
}
