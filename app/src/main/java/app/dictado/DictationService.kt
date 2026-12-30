package app.dictado

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.InputMethod
import android.annotation.TargetApi
import android.os.Build
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import kotlin.math.abs
import kotlin.math.sqrt

/** Floating bubble: shown while a text field has focus; tap to dictate, tap again to stop. */
class DictationService : AccessibilityService() {

    private enum class State { IDLE, LOADING, RECORDING, FINISHING }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private lateinit var root: LinearLayout
    private lateinit var bubble: FrameLayout
    private lateinit var bubbleBg: GradientDrawable
    private lateinit var mic: ImageView
    private lateinit var wave: WaveformView
    private lateinit var pill: TextView
    private lateinit var params: WindowManager.LayoutParams
    private var shown = false

    private var state = State.IDLE
    @Volatile private var recording = false
    private var session = 0L
    private var target: AccessibilityNodeInfo? = null
    private var live: LiveText? = null

    private val hideRunnable = Runnable { setShown(false) }

    override fun onServiceConnected() {
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        buildOverlay()
        Asr.thread.execute {
            try { Asr.ensureLoaded(this) } catch (e: Throwable) { Log.e(TAG, "model load failed", e) }
        }
        refreshVisibility()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) = refreshVisibility()

    override fun onInterrupt() {}

    override fun onDestroy() {
        recording = false
        if (::root.isInitialized) setShown(false)
        super.onDestroy()
    }

    // ---------- Overlay ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    @SuppressLint("ClickableViewAccessibility")
    private fun buildOverlay() {
        bubbleBg = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(IDLE_COLOR) }
        mic = ImageView(this).apply { setImageResource(R.drawable.ic_mic) }
        wave = WaveformView(this).apply { alpha = 0f }
        bubble = FrameLayout(this).apply {
            background = bubbleBg
            elevation = dp(6).toFloat()
            addView(mic, FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER))
            addView(wave, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        pill = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 14f
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.START
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(0xDD202124.toInt()) }
            visibility = View.GONE
        }
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            setPadding(dp(8), dp(8), dp(8), dp(8))
            addView(pill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            })
            addView(bubble, LinearLayout.LayoutParams(dp(56), dp(56)).apply { gravity = Gravity.END })
        }
        pill.maxWidth = resources.displayMetrics.widthPixels * 2 / 3

        val prefs = getSharedPreferences("bubble", MODE_PRIVATE)
        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = prefs.getInt("x", 0)
            y = prefs.getInt("y", resources.displayMetrics.heightPixels / 3)
        }

        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var dragging = false
        bubble.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; startX = params.x; startY = params.y; dragging = false
                    bubble.animate().scaleX(0.9f).scaleY(0.9f).setDuration(80).start()
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (!dragging && (abs(dx) > dp(8) || abs(dy) > dp(8))) dragging = true
                    if (dragging) {
                        params.x = startX - dx.toInt()   // gravity END: x grows leftwards
                        params.y = startY + dy.toInt()
                        wm.updateViewLayout(root, params)
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    bubble.animate().scaleX(1f).scaleY(1f).setDuration(80).start()
                    if (dragging) {
                        prefs.edit().putInt("x", params.x).putInt("y", params.y).apply()
                    } else if (e.action == MotionEvent.ACTION_UP) {
                        onBubbleTap()
                    }
                }
            }
            true
        }
    }

    private fun setShown(show: Boolean) {
        // The system can remove our window on its own (e.g. on rebind), so trust the view, not a flag.
        val attached = root.isAttachedToWindow || root.parent != null
        try {
            if (show && !attached) wm.addView(root, params)
            if (!show && attached) wm.removeViewImmediate(root)
        } catch (e: Exception) {
            Log.w(TAG, "overlay ${if (show) "add" else "remove"} failed", e)
        }
        shown = show
    }

    private fun refreshVisibility() {
        if (!::root.isInitialized) return
        if (state != State.IDLE) { main.removeCallbacks(hideRunnable); setShown(true); return }
        if (focusedEditable() != null || keyboardVisible()) {
            main.removeCallbacks(hideRunnable)
            setShown(true)
        } else {
            main.removeCallbacks(hideRunnable)
            main.postDelayed(hideRunnable, 400)
        }
    }

    private fun focusedEditable(): AccessibilityNodeInfo? {
        val n = try { findFocus(AccessibilityNodeInfo.FOCUS_INPUT) } catch (_: Exception) { null }
        return n?.takeIf { it.isEditable }
    }

    private fun keyboardVisible(): Boolean =
        try { windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD } } catch (_: Exception) { false }

    /** The editor that has the keyboard, as an input method sees it. Works for terminals and custom views too. */
    private fun inputConnection() =
        if (Build.VERSION.SDK_INT < 33) null
        else inputMethod?.takeIf { it.currentInputStarted }?.currentInputConnection

    @TargetApi(33)
    override fun onCreateInputMethod(): InputMethod = object : InputMethod(this) {
        override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
            super.onStartInput(attribute, restarting)
            main.post { refreshVisibility() }
        }
        override fun onFinishInput() {
            super.onFinishInput()
            main.post { refreshVisibility() }
        }
    }

    private fun setState(s: State) {
        state = s
        bubbleBg.setColor(when (s) {
            State.IDLE -> IDLE_COLOR
            State.LOADING, State.FINISHING -> BUSY_COLOR
            State.RECORDING -> REC_COLOR
        })
        showWave(s == State.RECORDING)
        if (s == State.IDLE) {
            bubble.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
            pill.visibility = View.GONE
            pill.text = ""
            refreshVisibility()
        }
    }

    /** Cross-fades between the mic icon and the live waveform. */
    private fun showWave(on: Boolean) {
        if (on) { wave.level = 0f; wave.active = true }
        wave.animate().alpha(if (on) 1f else 0f).setDuration(180)
            .withEndAction { if (!on) wave.active = false }.start()
        mic.animate().alpha(if (on) 0f else 1f).scaleX(if (on) 0.6f else 1f).scaleY(if (on) 0.6f else 1f)
            .setDuration(180).start()
    }

    private fun showPill(text: String) {
        pill.text = text
        pill.visibility = if (text.isBlank()) View.GONE else View.VISIBLE
    }

    // ---------- Dictation ----------

    private fun onBubbleTap() {
        when (state) {
            State.IDLE -> start()
            State.RECORDING -> stop()
            else -> {}
        }
    }

    private fun start() {
        target = focusedEditable()
        live = LiveText(FieldEditor())
        if (target == null && inputConnection() == null) { showPill("Toca primero un campo de texto"); main.postDelayed({ if (state == State.IDLE) showPill("") }, 1500); return }
        setState(State.LOADING)
        if (Asr.models == 0L) showPill("Cargando modelo…")
        Asr.thread.execute {
            try {
                Asr.ensureLoaded(this)
                session = Asr.nativeSessionNew(Asr.models, Asr.LANG)
            } catch (e: Throwable) {
                Log.e(TAG, "session failed", e)
                main.post { showPill("Error: ${e.message}"); setState(State.IDLE) }
                return@execute
            }
            main.post { beginRecording() }
        }
    }

    @SuppressLint("MissingPermission")
    private fun beginRecording() {
        val rate = 16000
        val chunk = rate * maxOf(Asr.chunkMs, 100) / 1000
        val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        val rec = try {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_FLOAT, maxOf(minBuf, chunk * 4 * 4))
        } catch (e: Exception) { null }
        if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
            showPill("No hay acceso al micrófono. Abre Dictado y dale permiso.")
            rec?.release()
            closeSession()
            return
        }
        showPill("")
        setState(State.RECORDING)
        recording = true
        val s = session
        val slice = rate * 30 / 1000   // the waveform gets a level every 30 ms, not once per model chunk
        Thread({
            rec.startRecording()
            while (recording) {
                val buf = FloatArray(chunk)
                var got = 0
                while (got < chunk && recording) {
                    val r = rec.read(buf, got, minOf(slice, chunk - got), AudioRecord.READ_BLOCKING)
                    if (r <= 0) break
                    var e = 0f
                    for (i in got until got + r) e += buf[i] * buf[i]
                    wave.level = sqrt(e / r)
                    got += r
                }
                if (got == 0) break
                Asr.thread.execute { handle(Asr.nativePush(s, buf, got)) }
            }
            rec.stop(); rec.release()
            Asr.thread.execute {
                handle(Asr.nativeFinish(s), final = true)
                Asr.nativeSessionFree(s)
                main.post { setState(State.IDLE) }
            }
        }, "mic").start()
    }

    private fun stop() {
        setState(State.FINISHING)
        recording = false
    }

    private fun closeSession() {
        val s = session; session = 0
        Asr.thread.execute { Asr.nativeSessionFree(s) }
        setState(State.IDLE)
    }

    /** Called on the tinyasr thread with a JSON array of events. */
    private fun handle(json: String?, final: Boolean = false) {
        val events = if (json.isNullOrEmpty()) JSONArray() else JSONArray(json)
        val committed = StringBuilder()
        var partial: String? = null
        for (i in 0 until events.length()) {
            val ev = events.getJSONObject(i)
            when (ev.getString("type")) {
                "commit" -> committed.append(joinWords(ev.getJSONArray("words"), committed.isEmpty()))
                "partial" -> partial = (joinWords(ev.getJSONArray("open"), true) + joinWords(ev.getJSONArray("tail"), false)).trim()
            }
        }
        val c = committed.toString().trim()
        // After a commit without a new partial, nothing provisional is left. At the end, nothing at all.
        val p = if (final) "" else partial ?: if (c.isNotEmpty()) "" else return
        main.post { write(c, p) }
    }

    private fun joinWords(words: JSONArray, first: Boolean): String {
        val sb = StringBuilder()
        for (i in 0 until words.length()) {
            val w = words.getJSONObject(i)
            val t = w.getString("text")
            if (!(first && sb.isEmpty()) && !w.optBoolean("join", false)) sb.append(' ')
            sb.append(t)
        }
        return sb.toString()
    }

    // ---------- Text insertion ----------

    private fun write(committed: String, partial: String) {
        if (inputConnection() == null && editableTarget() == null) {
            // Nowhere to type: show the words above the bubble instead.
            if (state == State.RECORDING) showPill(listOf(committed, partial).filter { it.isNotEmpty() }.joinToString(" "))
            return
        }
        live?.update(committed, partial)
    }

    private fun editableTarget(): AccessibilityNodeInfo? =
        (target?.takeIf { it.refresh() } ?: focusedEditable())?.also { target = it }

    /**
     * Writes into the focused editor. Preferred: the accessibility input method (Android 13+), which types like the
     * keyboard and also works in terminals and custom views. Otherwise the focused node: ACTION_SET_TEXT, or a
     * clipboard paste when the field refuses that.
     */
    private inner class FieldEditor : LiveText.Editor {
        override fun textBeforeCursor(): CharSequence? {
            inputConnection()?.let { ic ->
                val st = ic.getSurroundingText(1, 0, 0) ?: return null
                return st.text.subSequence(0, st.selectionStart.coerceIn(0, st.text.length))
            }
            val (cur, start, _) = nodeState() ?: return null
            return cur.substring(0, start)
        }

        override fun replace(delete: Int, insert: String): Boolean {
            inputConnection()?.let { ic ->
                if (delete > 0) ic.deleteSurroundingText(delete, 0)
                if (insert.isNotEmpty()) ic.commitText(insert, 1, null)
                return true
            }
            val node = editableTarget() ?: return false
            val (cur, selStart, selEnd) = nodeState() ?: return false
            val from = (selStart - delete).coerceAtLeast(0)
            val text = cur.substring(0, from) + insert + cur.substring(selEnd)
            val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
            if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                val pos = from + insert.length
                node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, Bundle().apply {
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, pos)
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, pos)
                })
                return true
            }
            if (delete > 0) return false
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("dictado", insert))
            return node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        }

        /** Text of the focused node and its selection, with the hint text treated as empty. */
        private fun nodeState(): Triple<String, Int, Int>? {
            val node = editableTarget() ?: return null
            val cur = if (node.isShowingHintText) "" else (node.text?.toString() ?: "")
            var a = node.textSelectionStart
            var b = node.textSelectionEnd
            if (a < 0 || a > cur.length) { a = cur.length; b = cur.length }
            if (b < a) b = a.also { a = b }
            return Triple(cur, a, b.coerceAtMost(cur.length))
        }
    }

    companion object {
        private const val TAG = "Dictado"
        private const val IDLE_COLOR = 0xFF2F6FEB.toInt()
        private const val REC_COLOR = 0xFFE53935.toInt()
        private const val BUSY_COLOR = 0xFF9E9E9E.toInt()
    }
}
