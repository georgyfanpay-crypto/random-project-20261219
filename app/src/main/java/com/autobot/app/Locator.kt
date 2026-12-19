package com.autobot.app

import android.content.Context
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import kotlin.math.abs

/** Кнопки правой панели ленты: стандартное положение (доли окна) и слова для поиска по подписи. */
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
 * 3) привязка к ближайшей кликабельной кнопке в правой колонке;
 * 4) стандартное положение, пересчитанное под окно приложения.
 */
class Locator(private val ctx: Context) {

    fun toPx(win: Rect, fx: Double, fy: Double): Pt =
        Pt((win.left + win.width() * fx).toFloat(), (win.top + win.height() * fy).toFloat())

    private fun calibrated(b: Btn): Pair<Double, Double>? {
        val s = Prefs(ctx).calib.split(";").getOrNull(b.ordinal) ?: return null
        val xy = s.split(",")
        if (xy.size != 2) return null
        val x = xy[0].toDoubleOrNull() ?: return null
        val y = xy[1].toDoubleOrNull() ?: return null
        return Pair(x, y)
    }

    private fun rect(n: AccessibilityNodeInfo): Rect {
        val r = Rect()
        n.getBoundsInScreen(r)
        return r
    }

    private fun label(n: AccessibilityNodeInfo): String =
        ((n.text?.toString() ?: "") + " " + (n.contentDescription?.toString() ?: "")).lowercase()

    /** Правая колонка кнопок: справа и в средней/нижней части экрана. */
    private fun inStrip(r: Rect, win: Rect): Boolean {
        val w = win.width()
        val h = win.height()
        return r.centerX() >= win.left + w * 0.78 &&
            r.centerY() >= win.top + h * 0.20 &&
            r.centerY() <= win.top + h * 0.95
    }

    fun resolve(b: Btn, nodes: List<AccessibilityNodeInfo>, win: Rect): Pt {
        calibrated(b)?.let { return toPx(win, it.first, it.second) }

        val def = toPx(win, b.fx, b.fy)
        val w = win.width()
        val h = win.height()

        // 1. По подписи кнопки
        var best: Pt? = null
        var bestD = Float.MAX_VALUE
        for (n in nodes) {
            val l = label(n)
            if (l.isBlank() || b.keys.none { l.contains(it) }) continue
            val r = rect(n)
            if (r.width() < 10 || r.height() < 10 || !inStrip(r, win)) continue
            val d = abs(r.centerY() - def.y)
            if (d > h * 0.15 || d >= bestD) continue
            bestD = d
            best = Pt(r.exactCenterX(), r.exactCenterY())
        }
        if (best != null) return best

        // 2. Ближайшая кликабельная кнопка рядом со стандартным местом
        for (n in nodes) {
            if (!n.isClickable) continue
            val r = rect(n)
            if (r.width() < w * 0.04 || r.width() > w * 0.25) continue
            if (r.height() < h * 0.02 || r.height() > h * 0.12) continue
            if (!inStrip(r, win)) continue
            val dy = abs(r.centerY() - def.y)
            val dx = abs(r.centerX() - def.x)
            if (dy > h * 0.03 || dx > w * 0.08) continue
            val d = dy + dx * 0.5f
            if (d < bestD) {
                bestD = d
                best = Pt(r.exactCenterX(), r.exactCenterY())
            }
        }
        return best ?: def
    }

    /** Центр поля ввода комментария, если оно уже есть на экране. */
    fun inputCenter(nodes: List<AccessibilityNodeInfo>): Pt? {
        val f = nodes.firstOrNull { it.className?.toString() == "android.widget.EditText" } ?: return null
        val r = rect(f)
        if (r.width() < 10 || r.height() < 10) return null
        return Pt(r.exactCenterX(), r.exactCenterY())
    }

    /** Кнопка отправки: в одной строке с полем, справа от него. */
    fun findSend(nodes: List<AccessibilityNodeInfo>, field: Rect, win: Rect): Pt? {
        val keys = listOf("отправить", "send", "опубликовать")
        var best: Pt? = null
        var bestScore = -1f
        for (n in nodes) {
            if (n.className?.toString() == "android.widget.EditText") continue
            val r = rect(n)
            if (r.width() < 10 || r.height() < 10) continue
            if (r.width() > win.width() * 0.25) continue
            if (abs(r.centerY() - field.centerY()) > field.height()) continue
            if (r.centerX() <= field.centerX()) continue
            val byLabel = keys.any { label(n).contains(it) }
            val byPos = n.isClickable && r.centerX() >= win.left + win.width() * 0.82
            if (!byLabel && !byPos) continue
            val score = if (byLabel) 10000f + r.centerX() else r.centerX().toFloat()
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
        for (n in nodes) {
            if (keys.none { label(n).contains(it) }) continue
            val r = rect(n)
            if (r.width() < 10 || r.height() < 10) continue
            if (r.width() > win.width() * 0.25) continue
            if (r.centerX() < win.left + win.width() * 0.7) continue
            if (r.centerY() < win.top + win.height() * 0.15) continue
            if (r.centerY() > win.top + win.height() * 0.6) continue
            return Pt(r.exactCenterX(), r.exactCenterY())
        }
        return null
    }
}
