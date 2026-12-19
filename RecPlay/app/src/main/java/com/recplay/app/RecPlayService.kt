package com.recplay.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Records taps / scrolls / typing from the accessibility event stream (the screen is NOT covered,
 * so your swipes reach the app normally and nothing freezes), and plays them back with
 * accessibility actions and gestures.
 */
class RecPlayService : AccessibilityService() {

    enum class Mode { IDLE, RECORDING, PLAYING }

    companion object {
        @Volatile
        var instance: RecPlayService? = null
    }

    private class PendingScroll(
        val startAt: Long,
        var lastAt: Long,
        var dx: Int,
        var dy: Int,
        val cx: Int,
        val cy: Int,
        val pkg: String
    )

    private val main = Handler(Looper.getMainLooper())

    @Volatile
    private var mode = Mode.IDLE

    // ---- floating panel ----
    private var wm: WindowManager? = null
    private var panel: LinearLayout? = null
    private var statusView: TextView? = null
    private var btnRec: TextView? = null
    private var btnStop: TextView? = null
    private var btnPlay: TextView? = null
    private var btnHide: TextView? = null

    // ---- recording state ----
    private val rec = ArrayList<Step>()
    private var lastEnd = 0L
    private var scroll: PendingScroll? = null
    private val lastScrollPos = HashMap<String, IntArray>()
    private var lastTextStep: Step? = null
    private var lastTextKey = ""
    private var imePkgs: Set<String> = emptySet()

    // ---- playback state ----
    @Volatile
    private var cancel = false
    private var player: Thread? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        showPanel()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        cancel = true
        player?.interrupt()
        removePanel()
        instance = null
        return super.onUnbind(intent)
    }

    override fun onInterrupt() {
        cancel = true
    }

    // =====================================================================================
    // Floating panel
    // =====================================================================================

    fun showPanel() {
        if (panel != null) return
        val manager = wm ?: return
        val dp = resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()

        val root = LinearLayout(this)
        root.orientation = LinearLayout.HORIZONTAL
        root.gravity = Gravity.CENTER_VERTICAL
        root.setPadding(px(8), px(6), px(8), px(6))
        val bg = GradientDrawable()
        bg.setColor(Color.argb(235, 32, 33, 36))
        bg.cornerRadius = px(20).toFloat()
        root.background = bg

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        lp.x = px(8)
        lp.y = px(90)

        // status text doubles as the drag handle
        val status = TextView(this)
        status.text = "Ready"
        status.setTextColor(Color.WHITE)
        status.textSize = 13f
        status.maxWidth = px(150)
        status.maxLines = 1
        status.ellipsize = TextUtils.TruncateAt.END
        status.setPadding(px(6), px(6), px(10), px(6))
        status.setOnTouchListener(object : View.OnTouchListener {
            var ox = 0
            var oy = 0
            var tx = 0f
            var ty = 0f
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> {
                        ox = lp.x; oy = lp.y; tx = e.rawX; ty = e.rawY
                    }
                    MotionEvent.ACTION_MOVE -> {
                        lp.x = ox + (e.rawX - tx).toInt()
                        lp.y = oy + (e.rawY - ty).toInt()
                        try {
                            manager.updateViewLayout(root, lp)
                        } catch (_: Exception) {
                        }
                    }
                }
                return true
            }
        })
        root.addView(status)

        fun chip(label: String, color: Int, onClick: () -> Unit): TextView {
            val t = TextView(this)
            t.text = label
            t.setTextColor(Color.WHITE)
            t.textSize = 13f
            t.typeface = Typeface.DEFAULT_BOLD
            t.gravity = Gravity.CENTER
            t.setPadding(px(12), px(8), px(12), px(8))
            val b = GradientDrawable()
            b.setColor(color)
            b.cornerRadius = px(16).toFloat()
            t.background = b
            t.setOnClickListener { onClick() }
            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            params.leftMargin = px(4)
            root.addView(t, params)
            return t
        }

        btnRec = chip("REC", Color.rgb(198, 40, 40)) { startRecording() }
        btnStop = chip("STOP", Color.rgb(230, 126, 34)) { onStopPressed() }
        btnPlay = chip("PLAY", Color.rgb(46, 125, 50)) { startPlayback() }
        btnHide = chip("X", Color.rgb(96, 96, 96)) { removePanel() }

        try {
            manager.addView(root, lp)
            panel = root
            statusView = status
            refreshButtons()
        } catch (e: Exception) {
            panel = null
        }
    }

    fun removePanel() {
        val p = panel ?: return
        try {
            wm?.removeView(p)
        } catch (_: Exception) {
        }
        panel = null
        statusView = null
    }

    private fun refreshButtons() {
        val idle = mode == Mode.IDLE
        btnRec?.visibility = if (idle) View.VISIBLE else View.GONE
        btnPlay?.visibility = if (idle) View.VISIBLE else View.GONE
        btnHide?.visibility = if (idle) View.VISIBLE else View.GONE
        btnStop?.visibility = if (idle) View.GONE else View.VISIBLE
    }

    private fun updateUi(msg: String) {
        main.post {
            statusView?.text = msg
            refreshButtons()
        }
    }

    private fun onStopPressed() {
        when (mode) {
            Mode.RECORDING -> stopRecording()
            Mode.PLAYING -> {
                cancel = true
                player?.interrupt()
                updateUi("Stopped")
            }
            Mode.IDLE -> {}
        }
    }

    // =====================================================================================
    // Recording
    // =====================================================================================

    private fun startRecording() {
        if (mode != Mode.IDLE) return
        rec.clear()
        lastScrollPos.clear()
        scroll = null
        lastTextStep = null
        lastTextKey = ""
        // keyboard apps: their key taps must not be recorded (typing is captured as text instead)
        imePkgs = try {
            val imm = getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
            imm.enabledInputMethodList.map { it.packageName }.toSet()
        } catch (e: Exception) {
            emptySet()
        }
        lastEnd = SystemClock.uptimeMillis()
        mode = Mode.RECORDING
        updateUi("Recording...")
    }

    private fun stopRecording() {
        flushScroll()
        mode = Mode.IDLE
        if (rec.isEmpty()) {
            updateUi("Nothing recorded")
            return
        }
        val name = "Macro " + SimpleDateFormat("yyyy-MM-dd HH-mm-ss", Locale.US).format(Date())
        MacroStore.save(this, name, rec)
        Prefs.setSelected(this, MacroStore.cleanName(name))
        updateUi("Saved " + rec.size + " steps")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || mode != Mode.RECORDING) return
        // ignore our own panel and app, and the keyboard
        val evPkg = event.packageName?.toString()
        if (evPkg == packageName) return
        if (evPkg != null && evPkg in imePkgs) return
        val now = SystemClock.uptimeMillis()
        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_CLICKED -> onClicked(event, now)
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> onScrolled(event, now)
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> onTextChanged(event, now)
        }
    }

    private fun addStep(step: Step, startAt: Long, endAt: Long) {
        var d = max(0L, startAt - lastEnd)
        if (rec.isEmpty()) d = min(d, 1500L)
        step.delayMs = d
        lastEnd = max(lastEnd, endAt)
        rec.add(step)
        lastTextStep = if (step.type == "text") step else null
    }

    private fun onClicked(e: AccessibilityEvent, now: Long) {
        flushScroll()
        val n = e.source ?: return
        val r = Rect()
        n.getBoundsInScreen(r)
        var text = n.text?.toString().orEmpty()
        val desc = n.contentDescription?.toString().orEmpty()
        if (text.isBlank() && desc.isBlank()) text = firstLabel(n, 3)
        val step = Step(
            type = "click",
            delayMs = 0,
            pkg = e.packageName?.toString().orEmpty(),
            text = text.take(200),
            desc = desc.take(200),
            viewId = n.viewIdResourceName.orEmpty(),
            x = r.centerX(),
            y = r.centerY()
        )
        addStep(step, now, now)
        updateUi("Rec: " + rec.size + " steps")
    }

    private fun firstLabel(n: AccessibilityNodeInfo, depth: Int): String {
        if (depth < 0) return ""
        for (i in 0 until n.childCount) {
            val c = n.getChild(i) ?: continue
            val t = c.text?.toString()?.takeIf { it.isNotBlank() }
                ?: c.contentDescription?.toString()?.takeIf { it.isNotBlank() }
            if (t != null) return t
            val deeper = firstLabel(c, depth - 1)
            if (deeper.isNotEmpty()) return deeper
        }
        return ""
    }

    private fun onScrolled(e: AccessibilityEvent, now: Long) {
        // a new swipe starts after a pause
        scroll?.let { if (now - it.lastAt > 350) flushScroll() }

        var ddx = 0
        var ddy = 0
        if (Build.VERSION.SDK_INT >= 28) {
            ddx = e.scrollDeltaX
            ddy = e.scrollDeltaY
        }
        val key = "" + e.packageName + "|" + e.className + "|" + e.windowId
        if (ddx == 0 && ddy == 0) {
            val prev = lastScrollPos[key]
            if (prev != null) {
                ddx = e.scrollX - prev[0]
                ddy = e.scrollY - prev[1]
            }
        }
        lastScrollPos[key] = intArrayOf(e.scrollX, e.scrollY)
        if (ddx == 0 && ddy == 0) return

        val dm = resources.displayMetrics
        var cx = dm.widthPixels / 2
        var cy = dm.heightPixels / 2
        e.source?.let { n ->
            val r = Rect()
            n.getBoundsInScreen(r)
            if (!r.isEmpty) {
                cx = r.centerX()
                cy = r.centerY()
            }
        }

        val p = scroll
        if (p == null) {
            scroll = PendingScroll(now, now, ddx, ddy, cx, cy, e.packageName?.toString().orEmpty())
        } else {
            p.dx += ddx
            p.dy += ddy
            p.lastAt = now
        }
    }

    private fun flushScroll() {
        val p = scroll ?: return
        scroll = null
        if (abs(p.dx) < 10 && abs(p.dy) < 10) return
        val step = Step(type = "scroll", delayMs = 0, pkg = p.pkg, x = p.cx, y = p.cy, dx = p.dx, dy = p.dy)
        addStep(step, p.startAt, p.lastAt)
        updateUi("Rec: " + rec.size + " steps")
    }

    private fun onTextChanged(e: AccessibilityEvent, now: Long) {
        flushScroll()
        if (e.isPassword) return
        val n = e.source ?: return
        if (n.isPassword) return
        val r = Rect()
        n.getBoundsInScreen(r)
        val value = if (e.text.isNotEmpty()) e.text.joinToString("") else n.text?.toString().orEmpty()
        val key = "" + n.viewIdResourceName + "|" + r.centerX() + "|" + r.centerY()

        val last = lastTextStep
        if (last != null && lastTextKey == key && rec.lastOrNull() === last) {
            last.value = value
            lastEnd = now
            return
        }
        val step = Step(
            type = "text",
            delayMs = 0,
            pkg = e.packageName?.toString().orEmpty(),
            viewId = n.viewIdResourceName.orEmpty(),
            x = r.centerX(),
            y = r.centerY(),
            value = value
        )
        addStep(step, now, now)
        lastTextKey = key
        updateUi("Rec: " + rec.size + " steps")
    }

    // =====================================================================================
    // Playback
    // =====================================================================================

    private fun startPlayback() {
        if (mode != Mode.IDLE) return
        val name = Prefs.selected(this)
        val steps = if (name != null) MacroStore.load(this, name) else null
        if (steps == null || steps.isEmpty()) {
            updateUi("No macro")
            return
        }
        val cfg = Prefs.cfg(this)
        cancel = false
        mode = Mode.PLAYING
        updateUi("Playing...")
        val t = Thread {
            try {
                runPlayback(steps, cfg)
            } catch (e: Throwable) {
                updateUi("Error: " + (e.message ?: e.javaClass.simpleName))
            } finally {
                main.post {
                    mode = Mode.IDLE
                    refreshButtons()
                }
            }
        }
        player = t
        t.start()
    }

    private fun runPlayback(steps: List<Step>, cfg: Cfg) {
        for (loop in 1..cfg.loops) {
            for ((i, s) in steps.withIndex()) {
                if (cancel) return
                updateUi("Loop " + loop + "/" + cfg.loops + " step " + (i + 1) + "/" + steps.size)
                sleepC((s.delayMs * cfg.delayMult).toLong())
                if (cancel) return
                val ok = when (s.type) {
                    "click" -> doClick(s, cfg)
                    "scroll" -> doScroll(s, cfg)
                    "text" -> doText(s, cfg)
                    else -> true
                }
                if (cancel) return
                if (!ok && !cfg.continueOnFail) {
                    val what = if (s.label.isNotBlank()) s.label else s.type
                    updateUi("Failed step " + (i + 1) + ": " + what.take(20))
                    return
                }
            }
            if (loop < cfg.loops) sleepC(1500)
        }
        updateUi("Done")
    }

    private fun sleepC(ms: Long) {
        var left = ms
        while (left > 0 && !cancel) {
            val slice = min(left, 100L)
            try {
                Thread.sleep(slice)
            } catch (e: InterruptedException) {
                cancel = true
                return
            }
            left -= slice
        }
    }

    // ---- click ----

    private fun doClick(s: Step, cfg: Cfg): Boolean {
        val deadline = SystemClock.uptimeMillis() + cfg.timeoutMs
        val identifiable = s.label.isNotBlank() || s.viewId.isNotBlank()
        while (!cancel) {
            val node = findTarget(s)
            if (node != null) {
                if (clickNode(node)) return true
            } else if (!identifiable) {
                // nothing to look up: tap the recorded spot
                return tap(s.x, s.y)
            }
            if (SystemClock.uptimeMillis() > deadline) break
            sleepC(400)
        }
        return false
    }

    private fun clickNode(n: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = n
        var depth = 0
        while (cur != null && depth < 8) {
            if (cur.isClickable && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            cur = cur.parent
            depth++
        }
        val r = Rect()
        n.getBoundsInScreen(r)
        return if (!r.isEmpty) tap(r.centerX(), r.centerY()) else false
    }

    private fun dist2(ax: Int, ay: Int, bx: Int, by: Int): Long {
        val dx = (ax - bx).toLong()
        val dy = (ay - by).toLong()
        return dx * dx + dy * dy
    }

    private fun findTarget(s: Step): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        if (s.pkg.isNotBlank() && root.packageName?.toString() != s.pkg) return null

        val label = s.label
        val cands = ArrayList<AccessibilityNodeInfo>()
        if (s.viewId.isNotBlank()) {
            root.findAccessibilityNodeInfosByViewId(s.viewId)?.let { cands.addAll(it) }
        }
        if (cands.isEmpty() && label.isNotBlank()) {
            root.findAccessibilityNodeInfosByText(label)?.let { cands.addAll(it) }
        }
        if (cands.isEmpty()) return null

        val visible = cands.filter { it.isVisibleToUser }
        val pool = if (visible.isNotEmpty()) visible else cands

        fun exact(n: AccessibilityNodeInfo): Boolean =
            label.isNotBlank() &&
                (n.text?.toString() == label || n.contentDescription?.toString() == label)

        fun d(n: AccessibilityNodeInfo): Long {
            val r = Rect()
            n.getBoundsInScreen(r)
            return dist2(r.centerX(), r.centerY(), s.x, s.y)
        }

        return pool.minWithOrNull(
            compareBy<AccessibilityNodeInfo>({ if (exact(it)) 0 else 1 }, { d(it) })
        )
    }

    // ---- scroll ----

    private fun doScroll(s: Step, cfg: Cfg): Boolean {
        val dm = resources.displayMetrics
        val w = dm.widthPixels
        val h = dm.heightPixels
        val vx = s.dx * cfg.scrollScale
        val vy = s.dy * cfg.scrollScale
        val len = hypot(vx, vy)
        if (len < 10f) return true

        val maxSeg = 0.7f * h
        val parts = max(1, ceil(len / maxSeg).toInt())
        val sx = vx / parts
        val sy = vy / parts
        val segLen = len / parts

        val cx = s.x.coerceIn(w / 6, w * 5 / 6).toFloat()
        val cy = s.y.coerceIn(h / 4, h * 3 / 4).toFloat()

        for (i in 0 until parts) {
            if (cancel) return true
            // finger moves opposite to the content movement
            val x0 = (cx + sx / 2).coerceIn(10f, (w - 10).toFloat())
            val y0 = (cy + sy / 2).coerceIn(10f, (h - 10).toFloat())
            val x1 = (cx - sx / 2).coerceIn(10f, (w - 10).toFloat())
            val y1 = (cy - sy / 2).coerceIn(10f, (h - 10).toFloat())
            val path = Path()
            path.moveTo(x0, y0)
            path.lineTo(x1, y1)
            val dur = (segLen * 0.8f).toLong().coerceIn(300L, 1100L)
            if (!gesture(path, dur)) return false
            sleepC(350)
        }
        return true
    }

    // ---- text ----

    private fun doText(s: Step, cfg: Cfg): Boolean {
        val deadline = SystemClock.uptimeMillis() + cfg.timeoutMs
        while (!cancel) {
            val node = findEditable(s)
            if (node != null) {
                node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                val args = Bundle()
                args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, s.value)
                if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return true
            }
            if (SystemClock.uptimeMillis() > deadline) break
            sleepC(400)
        }
        return false
    }

    private fun findEditable(s: Step): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        if (s.pkg.isNotBlank() && root.packageName?.toString() != s.pkg) return null
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (focused != null && focused.isEditable) return focused
        val list = ArrayList<AccessibilityNodeInfo>()
        collectEditable(root, list, IntArray(1))
        if (list.isEmpty()) return null
        return list.minByOrNull {
            val r = Rect()
            it.getBoundsInScreen(r)
            dist2(r.centerX(), r.centerY(), s.x, s.y)
        }
    }

    private fun collectEditable(n: AccessibilityNodeInfo, out: MutableList<AccessibilityNodeInfo>, count: IntArray) {
        if (count[0]++ > 4000) return
        if (n.isEditable && n.isVisibleToUser) out.add(n)
        for (i in 0 until n.childCount) {
            val c = n.getChild(i) ?: continue
            collectEditable(c, out, count)
        }
    }

    // ---- gestures ----

    private fun tap(x: Int, y: Int): Boolean {
        val p = Path()
        p.moveTo(x.toFloat(), y.toFloat())
        return gesture(p, 60)
    }

    private fun gesture(path: Path, durMs: Long): Boolean {
        val latch = CountDownLatch(1)
        val ok = AtomicBoolean(false)
        val cb = object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                ok.set(true)
                latch.countDown()
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                latch.countDown()
            }
        }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, durMs))
            .build()
        if (!dispatchGesture(g, cb, main)) return false
        try {
            latch.await(durMs + 3000, TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            cancel = true
        }
        return ok.get()
    }
}
