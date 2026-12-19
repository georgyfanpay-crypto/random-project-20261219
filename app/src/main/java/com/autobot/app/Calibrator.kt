package com.autobot.app

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

/**
 * Ручная калибровка: поверх экрана появляется прозрачный слой, пользователь
 * по очереди нажимает на каждую кнопку, а положение сохраняется в долях окна.
 */
class Calibrator(
    private val svc: AccessibilityService,
    private val windowRect: () -> Rect,
    private val onFinish: () -> Unit
) {
    private val wm = svc.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var root: FrameLayout? = null
    private var title: TextView? = null
    private val buttons = Btn.values()
    private val results = arrayOfNulls<String>(buttons.size)
    private var step = 0

    fun start() {
        if (root != null) return
        step = 0
        results.fill(null)
        val density = svc.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val frame = FrameLayout(svc).apply { setBackgroundColor(0x44000000) }

        val panel = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xEE222222.toInt())
            setPadding(dp(16), dp(40), dp(16), dp(16))
        }
        val tv = TextView(svc).apply {
            setTextColor(Color.WHITE)
            textSize = 18f
            gravity = Gravity.CENTER
        }
        val row = LinearLayout(svc).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val skip = TextView(svc).apply {
            text = "Пропустить"
            textSize = 16f
            setTextColor(Color.YELLOW)
            setPadding(dp(20), dp(12), dp(20), dp(12))
            setOnClickListener { next(null) }
        }
        val cancel = TextView(svc).apply {
            text = "Отмена"
            textSize = 16f
            setTextColor(Color.rgb(255, 120, 120))
            setPadding(dp(20), dp(12), dp(20), dp(12))
            setOnClickListener { finish(false) }
        }
        row.addView(skip)
        row.addView(cancel)
        panel.addView(tv)
        panel.addView(row)
        frame.addView(
            panel,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
        )

        frame.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_UP && e.y > panel.height) {
                record(e.rawX, e.rawY)
            }
            true
        }

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }

        try {
            wm.addView(frame, lp)
            root = frame
            title = tv
            showStep()
        } catch (e: Exception) {
            toast("Не удалось начать калибровку: ${e.message}")
            onFinish()
        }
    }

    private fun showStep() {
        title?.text = "Калибровка ${step + 1}/${buttons.size}\nНажмите на кнопку: ${buttons[step].label}"
    }

    private fun record(x: Float, y: Float) {
        val r = windowRect()
        if (r.width() <= 0 || r.height() <= 0) return
        val fx = (x - r.left) / r.width().toDouble()
        val fy = (y - r.top) / r.height().toDouble()
        next(String.format(Locale.US, "%.4f,%.4f", fx, fy))
    }

    private fun next(value: String?) {
        results[step] = value
        step++
        if (step >= buttons.size) finish(true) else showStep()
    }

    private fun finish(save: Boolean) {
        if (save) {
            Prefs(svc).calib = results.joinToString(";") { it ?: "_" }
            toast("Калибровка сохранена")
        } else {
            toast("Калибровка отменена")
        }
        root?.let {
            try {
                wm.removeView(it)
            } catch (_: Exception) {
            }
        }
        root = null
        title = null
        onFinish()
    }

    private fun toast(msg: String) {
        Toast.makeText(svc.applicationContext, msg, Toast.LENGTH_SHORT).show()
    }
}
