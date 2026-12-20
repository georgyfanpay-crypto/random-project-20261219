package com.autobot.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.*
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.random.Random

class BotService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: BotService? = null
        val isRunning: Boolean get() = instance?.running == true

        // Относительные координаты (от экрана 1080x2400)
        private val PLUS = Btn.PLUS
        private val HEART = Btn.HEART
        private val COMMENT = Btn.COMMENT
        private val SAVE = Btn.SAVE
        private val SHARE = Btn.SHARE

        private const val CHANNEL_ID = "autobot_run"
        private const val NOTIF_ID = 1
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private val ui = Handler(Looper.getMainLooper())
    private var overlay: TextView? = null
    private var overlayLp: WindowManager.LayoutParams? = null
    private var wakeLock: PowerManager.WakeLock? = null

    @Volatile
    private var running = false
    private var W = 1080
    private var H = 2400
    private var lastCommentIdx = -1
    private var lockedPkg = ""
    private val locator by lazy { Locator(this) }
    private var calibrator: Calibrator? = null
    private var calibrationStart: Runnable? = null
    private var lastWin: Rect? = null

    // ===== Жизненный цикл =====

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        updateSize()
        addOverlay()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        stopBot()
        calibrationStart?.let(ui::removeCallbacks)
        calibrationStart = null
        calibrator?.cancel()
        calibrator = null
        removeOverlay()
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        calibrationStart?.let(ui::removeCallbacks)
        calibrationStart = null
        calibrator?.cancel()
        calibrator = null
        scope.cancel()
        leaveBackgroundMode()
        instance = null
        super.onDestroy()
    }

    // ===== Управление =====

    fun startBot(startDelay: Long = 2000) {
        if (running) return
        running = true
        enterBackgroundMode()
        refreshOverlay()
        job = scope.launch {
            try {
                delay(startDelay)
                runLoop()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast("Ошибка: ${e.message}")
            } finally {
                running = false
                leaveBackgroundMode()
                refreshOverlay()
            }
        }
    }

    fun stopBot() {
        job?.cancel()
        job = null
        running = false
        leaveBackgroundMode()
        refreshOverlay()
    }

    // ===== Калибровка =====

    fun startCalibration() {
        if (calibrationStart != null || calibrator != null) {
            toast("Калибровка уже выполняется")
            return
        }
        stopBot()
        toast("Откройте ленту — калибровка начнётся через 5 секунд")
        val start = Runnable {
            calibrationStart = null
            updateSize()
            windowRect()
            val c = Calibrator(this, { windowRect() }, { calibrator = null })
            calibrator = c
            c.start()
        }
        calibrationStart = start
        ui.postDelayed(start, 5000)
    }

    // ===== Фоновый режим: wake lock + foreground-уведомление =====

    private fun enterBackgroundMode() {
        try {
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "autobot:run")
                    .apply { setReferenceCounted(false) }
            }
            wakeLock?.acquire(24L * 3600 * 1000)
        } catch (_: Exception) {
        }

        ui.post {
            try {
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                if (Build.VERSION.SDK_INT >= 26) {
                    nm.createNotificationChannel(
                        NotificationChannel(CHANNEL_ID, "AutoBot", NotificationManager.IMPORTANCE_LOW)
                    )
                }
                val pi = PendingIntent.getActivity(
                    this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
                )
                val n = NotificationCompat.Builder(this, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.ic_media_play)
                    .setContentTitle("AutoBot работает")
                    .setContentText("Нажмите, чтобы открыть настройки")
                    .setContentIntent(pi)
                    .setOngoing(true)
                    .build()
                if (Build.VERSION.SDK_INT >= 34) {
                    startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
                } else {
                    startForeground(NOTIF_ID, n)
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun leaveBackgroundMode() {
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) {
        }
        ui.post {
            try {
                stopForeground(Service.STOP_FOREGROUND_REMOVE)
            } catch (_: Exception) {
            }
        }
    }

    // ===== Плавающая кнопка =====

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun addOverlay() {
        if (overlay != null) return
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val size = dp(52)

        val tv = TextView(this).apply {
            text = "▶"
            textSize = 20f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xCC2E7D32.toInt())
            }
        }

        val lp = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(8)
            y = (H * 0.12).toInt()
        }

        var startX = 0
        var startY = 0
        var downX = 0f
        var downY = 0f
        var moved = false

        tv.setOnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = lp.x; startY = lp.y
                    downX = e.rawX; downY = e.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val mx = (e.rawX - downX).toInt()
                    val my = (e.rawY - downY).toInt()
                    if (abs(mx) > 12 || abs(my) > 12) moved = true
                    if (moved) {
                        lp.x = startX + mx
                        lp.y = startY + my
                        wm.updateViewLayout(v, lp)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        if (running) stopBot() else startBot(1500)
                    }
                    true
                }
                else -> false
            }
        }

        try {
            wm.addView(tv, lp)
            overlay = tv
            overlayLp = lp
        } catch (e: Exception) {
            toast("Не удалось показать кнопку: ${e.message}")
        }
    }

    private fun removeOverlay() {
        val v = overlay ?: return
        try {
            (getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(v)
        } catch (_: Exception) {
        }
        overlay = null
        overlayLp = null
    }

    private fun refreshOverlay() {
        ui.post {
            val v = overlay ?: return@post
            v.text = if (running) "■" else "▶"
            (v.background as? GradientDrawable)
                ?.setColor(if (running) 0xCCC62828.toInt() else 0xCC2E7D32.toInt())

            // Пока бот работает — экран не гаснет (аналог device.keepScreenOn)
            val lp = overlayLp
            if (lp != null) {
                lp.flags = if (running) {
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                } else {
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                }
                try {
                    (getSystemService(Context.WINDOW_SERVICE) as WindowManager).updateViewLayout(v, lp)
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun toast(msg: String) {
        ui.post { Toast.makeText(applicationContext, msg, Toast.LENGTH_SHORT).show() }
    }

    // ===== Экран и жесты =====

    private fun updateSize() {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.maximumWindowMetrics.bounds
            W = b.width(); H = b.height()
        } else {
            val m = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(m)
            W = m.widthPixels; H = m.heightPixels
        }
    }

    private suspend fun gesture(path: Path, duration: Long): Boolean = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine<Boolean> { cont ->
            val g = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, duration))
                .build()
            val ok = dispatchGesture(g, object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(false)
                }
            }, null)
            if (!ok && cont.isActive) cont.resume(false)
        }
    }

    private suspend fun click(x: Float, y: Float, wait: Long = 700): Boolean {
        if (x < 0 || y < 0 || x > W || y > H) return false
        val p = Path().apply { moveTo(x, y) }
        gesture(p, 60)
        delay(wait)
        return true
    }

    /** Окно приложения (без системных панелей); запоминаем последнее нормальное значение. */
    private fun windowRect(): Rect {
        val root = rootInActiveWindow
        if (root != null) {
            val r = Rect()
            root.getBoundsInScreen(r)
            if (r.width() >= W * 0.2 && r.height() >= H * 0.2) {
                lastWin = Rect(r)
                return r
            }
        }
        return lastWin ?: Rect(0, 0, W, H)
    }

    private suspend fun tap(p: Pair<Double, Double>, wait: Long = 700): Boolean {
        val pt = locator.toPx(windowRect(), p.first, p.second)
        return click(pt.x, pt.y, wait)
    }

    private suspend fun tap(b: Btn, wait: Long = 700): Boolean {
        val pt = locator.resolve(b, nodes(), windowRect())
        return click(pt.x, pt.y, wait)
    }

    private suspend fun swipeNext() {
        val win = windowRect()
        val cx = win.exactCenterX()
        val p = Path().apply {
            moveTo(cx, win.top + win.height() * 0.75f)
            lineTo(cx, win.top + win.height() * 0.25f)
        }
        gesture(p, 300)
        delay(rnd(1500, 2000))
    }

    private suspend fun goBack(wait: Long) {
        performGlobalAction(GLOBAL_ACTION_BACK)
        delay(wait)
        // Если «Назад» вывел нас из приложения — возвращаемся
        val cur = rootInActiveWindow?.packageName?.toString()
        if (lockedPkg.isNotEmpty() && cur != null && cur != lockedPkg && !isIgnoredPkg(cur)) {
            returnToApp()
        }
    }

    private fun isIgnoredPkg(p: String) = p == packageName || p == "com.android.systemui"

    private suspend fun returnToApp(): Boolean {
        if (lockedPkg.isEmpty()) return false
        val intent = packageManager.getLaunchIntentForPackage(lockedPkg) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val ok = try {
            startActivity(intent)
            true
        } catch (e: Exception) {
            false
        }
        if (ok) {
            toast("Возврат в приложение")
            delay(2000)
        }
        return ok
    }

    private fun rnd(a: Long, b: Long) = Random.nextLong(a, b + 1)

    // ===== Поиск элементов =====

    private fun nodes(): List<AccessibilityNodeInfo> {
        val root = rootInActiveWindow ?: return emptyList()
        val out = ArrayList<AccessibilityNodeInfo>()
        val q = ArrayDeque<AccessibilityNodeInfo>()
        q.add(root)
        while (q.isNotEmpty() && out.size < 3000) {
            val n = q.removeFirst()
            if (n !== root && !n.isVisibleToUser) continue
            out.add(n)
            for (k in 0 until n.childCount) {
                n.getChild(k)?.let { q.add(it) }
            }
        }
        return out
    }

    private fun txt(n: AccessibilityNodeInfo) = n.text?.toString() ?: ""

    private fun bounds(n: AccessibilityNodeInfo): Rect {
        val r = Rect()
        n.getBoundsInScreen(r)
        return r
    }

    private suspend fun waitNode(timeout: Long, pred: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        val end = System.currentTimeMillis() + timeout
        do {
            nodes().firstOrNull(pred)?.let { return it }
            delay(150)
        } while (System.currentTimeMillis() < end)
        return null
    }

    private fun inTargetApp(pkg: String): Boolean {
        val cur = rootInActiveWindow?.packageName?.toString() ?: return false
        if (isIgnoredPkg(cur)) return false
        val want = if (lockedPkg.isNotEmpty()) lockedPkg else pkg
        return want.isBlank() || cur == want
    }

    // ===== Состояния экрана =====

    private fun isProfileOpen(): Boolean {
        val texts = nodes().map { txt(it) }
        if (texts.any { it.contains("Редактировать профиль") }) return true
        // На самой ленте есть вкладка «Подписки», поэтому нужны оба признака
        val hasFollowers = texts.any { it.contains("Подписчики") }
        val hasFollowing = texts.any { it.contains("Подписки") }
        return hasFollowers && hasFollowing
    }

    private suspend fun ensureNotProfile(): Boolean {
        if (isProfileOpen()) {
            goBack(800)
            return true
        }
        return false
    }

    private fun isCommentPanelOpen(): Boolean {
        val list = nodes()
        if (list.any { it.className?.toString() == "android.widget.EditText" }) return true
        if (list.any { txt(it) == "Ответить" }) return true
        if (list.any { txt(it).contains("Посмотреть ответы") }) return true
        if (list.any {
                val t = txt(it).lowercase()
                t.contains("отправить") || t.contains("опубликовать") || t.contains("комментировать")
            }) return true
        val re = Regex("\\d+\\s*комментари")
        val win = windowRect()
        for (n in list) {
            if (re.containsMatchIn(txt(n))) {
                val cy = bounds(n).centerY()
                if (cy > win.top + win.height() * 0.25 && cy < win.top + win.height() * 0.65) return true
            }
        }
        return false
    }

    private suspend fun closeCommentPanelIfOpen() {
        if (!isCommentPanelOpen()) return
        for (attempt in 0 until 3) {
            if (!isCommentPanelOpen()) return
            val win = windowRect()

            val closePt = locator.findClose(nodes(), win) ?: locator.fallbackClose(win)
            click(closePt.x, closePt.y, 500)
            delay(350)

            if (!isCommentPanelOpen()) return

            goBack(600)
            if (!isCommentPanelOpen()) return

            // На планшете стандартный крестик иногда не закрывает панель.
            // Дважды нажимаем вне шторки в верхней левой области окна.
            val outsideX = win.left + win.width() * 0.08f
            val outsideY = win.top + win.height() * 0.12f
            click(outsideX, outsideY, 180)
            click(outsideX, outsideY, 450)
        }
    }

    private suspend fun closeSharePanelIfOpen() {
        val open = nodes().any {
            val t = txt(it)
            t.contains("Скопировать ссылку") || t.contains("Отправить друзьям") || t.contains("В друзья")
        }
        if (open) goBack(700)
    }

    // ===== Действия =====

    private suspend fun like() {
        tap(HEART, 700)
    }

    private suspend fun follow(): Boolean {
        val win = windowRect()
        val cross = locator.findSubscriptionCross(nodes(), win)
        if (cross == null) return false

        click(cross.x, cross.y, 800)
        if (ensureNotProfile()) return false
        return true
    }

    private suspend fun repostOnly() {
        tap(SHARE, 1000)

        var repostPt: Pt? = null
        val win = windowRect()
        for (t in 0 until 15) {
            repostPt = locator.findLabeled(nodes(), listOf("репост", "repost"), win)
            if (repostPt != null) break
            delay(200)
        }

        val point = repostPt ?: locator.fallbackRepost(windowRect())
        click(point.x, point.y, 1000)

        delay(600)
        closeSharePanelIfOpen()
    }

    private suspend fun enterCommentText(field: AccessibilityNodeInfo, text: String) {
        field.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        delay(300)
        field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        delay(350)

        field.refresh()
        val cur = field.text?.toString() ?: ""
        if (!cur.contains(text)) {
            withContext(Dispatchers.Main) {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("c", text))
            }
            delay(200)
            field.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            delay(400)
        }
    }

    private fun pickRandomComment(pool: List<String>): String {
        var idx: Int
        do {
            idx = Random.nextInt(pool.size)
        } while (pool.size > 1 && idx == lastCommentIdx)
        lastCommentIdx = idx
        return pool[idx]
    }

    private suspend fun sendRandomComment(cfg: Prefs): Boolean {
        val text = pickRandomComment(cfg.commentPool())

        // 1. Открываем шторку
        tap(COMMENT, 1000)

        var opened = false
        for (t in 0 until 15) {
            if (isCommentPanelOpen()) { opened = true; break }
            delay(200)
        }
        if (!opened) {
            toast("Шторка комментов не открылась")
            return false
        }

        // 2. Фокус на поле ввода (ищем поле на экране, иначе — запасная точка)
        val inputPt = locator.inputCenter(nodes(), windowRect()) ?: locator.fallbackInput(windowRect())
        click(inputPt.x, inputPt.y, 800)

        var field = waitNode(2000) { it.className?.toString() == "android.widget.EditText" }
        if (field == null) {
            val fallback = locator.fallbackInput(windowRect())
            click(fallback.x, fallback.y, 700)
            field = waitNode(1500) { it.className?.toString() == "android.widget.EditText" }
        }
        if (field == null) {
            toast("Поле ввода не найдено")
            closeCommentPanelIfOpen()
            return false
        }

        // 3. Текст
        enterCommentText(field, text)
        delay(500)

        // 4. Отправка: сначала координата калибровки, затем подпись/позиция рядом с полем.
        field.refresh()
        val fb = bounds(field)
        val win = windowRect()
        val sendPt = locator.calibratedSend(win) ?: locator.findSend(nodes(), fb, win)
            ?: locator.fallbackSend(fb, win)
        click(sendPt.x, sendPt.y, 900)

        // 5. Закрываем шторку
        delay(300)
        closeCommentPanelIfOpen()

        toast("Отправлено: $text")
        return true
    }

    // ===== Главный цикл =====

    private suspend fun runLoop() {
        toast("Бот запущен")
        var i = 0
        var outOfAppSince = 0L
        lockedPkg = Prefs(this).targetPackage.trim()
        while (currentCoroutineContext().isActive) {
            updateSize()
            val cfg = Prefs(this)

            delay(rnd(1400, 2000))

            if (!inTargetApp(cfg.targetPackage)) {
                if (outOfAppSince == 0L) outOfAppSince = System.currentTimeMillis()
                val cur = rootInActiveWindow?.packageName?.toString()
                if (cur != null && !isIgnoredPkg(cur) &&
                    System.currentTimeMillis() - outOfAppSince > 3000
                ) {
                    if (returnToApp()) outOfAppSince = 0L
                }
                delay(1000)
                continue
            }
            outOfAppSince = 0L
            if (lockedPkg.isEmpty()) {
                lockedPkg = cfg.targetPackage.trim()
                    .ifEmpty { rootInActiveWindow?.packageName?.toString() ?: "" }
                if (lockedPkg.isNotEmpty()) toast("Приложение: $lockedPkg")
            }
            i++

            try {
                iteration(i, cfg)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                delay(1000)
            }
        }
    }

    private suspend fun iteration(i: Int, cfg: Prefs) {
        ensureNotProfile()
        closeCommentPanelIfOpen()
        closeSharePanelIfOpen()

        // Каждое N-е видео — только свайп
        if (i % cfg.skipEvery == 0) {
            swipeNext()
            return
        }

        if (i % cfg.likeEvery == 0) {
            like()
            follow()
        } else {
            if (i % 4 == 1) tap(SAVE, 800) else repostOnly()
        }

        if (Random.nextInt(1, 101) <= cfg.commentChance) {
            sendRandomComment(cfg)
        }

        ensureNotProfile()
        closeCommentPanelIfOpen()
        closeSharePanelIfOpen()

        swipeNext()
    }
}
