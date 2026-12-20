package com.autobot.app

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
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
 * Ручная калибровка кнопок ленты и отправки комментария.
 */
class Calibrator(
    private val svc: AccessibilityService,
    private val windowRect: () -> Rect,
    private val onFinish: () -> Unit
) {
    private val wm = svc.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private var root: FrameLayout? = null
    private var title: TextView? = null
    private val buttons = Btn.values()
    private val results = arrayOfNulls<String>(buttons.size)
    private var step = 0
    private var finished = false

    fun start() {
        if (root != null) return
        step = 0
        results.fill(null)
        showOverlay()
    }

    fun cancel() {
        finish(false)
    }

    private fun showOverlay(sendStep: Boolean = false) {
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
            setOnClickListener {
                if (sendStep) finishSend(null) else next(null)
            }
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
                record(e.rawX, e.rawY, sendStep)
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
            if (sendStep) {
                tv.text = "Калибровка отправки комментария\nНажмите кнопку отправки"
            } else {
                showButtonStep()
            }
        } catch (e: Exception) {
            toast("Не удалось начать калибровку: ${e.message}")
            finish(false)
        }
    }

    private fun showButtonStep() {
        title?.text = "Калибровка ${step + 1}/${buttons.size}\nНажмите на кнопку: ${buttons[step].label}"
    }

    private fun record(x: Float, y: Float, sendStep: Boolean) {
        val r = windowRect()
        if (r.width() <= 0 || r.height() <= 0) return
        val fx = (x - r.left) / r.width().toDouble()
        val fy = (y - r.top) / r.height().toDouble()
        if (fx !in 0.0..1.0 || fy !in 0.0..1.0) return
        val value = String.format(Locale.US, "%.4f,%.4f", fx, fy)
        if (sendStep) finishSend(value) else next(value)
    }

    private fun next(value: String?) {
        results[step] = value
        step++
        if (step >= buttons.size) {
            Prefs(svc).calib = results.joinToString(";") { it ?: "_" }
            removeOverlay()
            toast("Кнопки сохранены. За 5 секунд откройте комментарии, поле ввода и подготовьте текст.")
            handler.postDelayed({ showOverlay(sendStep = true) }, 5000)
        } else {
            showButtonStep()
        }
    }

    private fun finishSend(value: String?) {
        Prefs(svc).calibratedSend = value ?: ""
        toast(if (value == null) "Калибровка отправки пропущена" else "Калибровка сохранена")
        finish(true)
    }

    private fun finish(save: Boolean) {
        if (finished) return
        finished = true
        handler.removeCallbacksAndMessages(null)
        if (!save) toast("Калибровка отменена")
        removeOverlay()
        onFinish()
    }

    private fun removeOverlay() {
        root?.let {
            try {
                wm.removeView(it)
            } catch (_: Exception) {
            }
        }
        root = null
        title = null
    }

    private fun toast(msg: String) {
        Toast.makeText(svc.applicationContext, msg, Toast.LENGTH_LONG).show()
    }
}
