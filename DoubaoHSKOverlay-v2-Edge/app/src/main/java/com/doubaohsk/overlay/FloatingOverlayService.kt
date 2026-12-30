package com.doubaohsk.overlay

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONObject
import kotlin.math.abs

class FloatingOverlayService : Service() {

    companion object {
        const val ACTION_START = "com.doubaohsk.overlay.START"
        const val ACTION_STOP = "com.doubaohsk.overlay.STOP"
        private const val CHANNEL_ID = "doubao_hsk_overlay_channel"
        private const val NOTIF_ID = 1001
        var isRunning: Boolean = false
            private set
    }

    private lateinit var windowManager: WindowManager
    private lateinit var overlayView: View
    private lateinit var params: WindowManager.LayoutParams

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val transcriptList = mutableListOf<TranscriptItem>()
    private lateinit var adapter: TranscriptAdapter

    private var nextId = 1L
    private var isCollapsed = false
    private var isExpandedSize = false
    private var isPromptMode = false

    private lateinit var bubbleView: View
    private lateinit var panelView: View
    private lateinit var modeTranscript: View
    private lateinit var modePrompt: View
    private lateinit var overlayWebView: WebView
    private lateinit var rvTranscript: RecyclerView
    private lateinit var tvEmptyHint: TextView
    private lateinit var suggestBox: View
    private lateinit var tvSuggestContent: TextView

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        startForeground(NOTIF_ID, buildNotification())
        setupOverlayWindow()
        observeTranscripts()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    private fun buildNotification(): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Doubao HSK Overlay",
                NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(ch)
        }
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Doubao HSK Overlay đang chạy")
            .setContentText("Chạm để mở cài đặt hoặc tắt cửa sổ nổi.")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()
    }

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    private fun setupOverlayWindow() {
        overlayView = LayoutInflater.from(this).inflate(R.layout.layout_floating_overlay, null)

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        // Start non-focusable so Doubao keeps mic/keyboard focus; toggle when WebView mode opens
        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 140
        }

        bubbleView = overlayView.findViewById(R.id.bubbleView)
        panelView = overlayView.findViewById(R.id.panelView)
        modeTranscript = overlayView.findViewById(R.id.modeTranscript)
        modePrompt = overlayView.findViewById(R.id.modePrompt)
        overlayWebView = overlayView.findViewById(R.id.overlayWebView)
        rvTranscript = overlayView.findViewById(R.id.rvTranscript)
        tvEmptyHint = overlayView.findViewById(R.id.tvEmptyHint)
        suggestBox = overlayView.findViewById(R.id.suggestBox)
        tvSuggestContent = overlayView.findViewById(R.id.tvSuggestContent)

        // Setup Transcript RecyclerView
        adapter = TranscriptAdapter(
            onSuggestReply = { requestReplySuggestions(it.hanzi) },
            onSaveWord = { saveNoteToWebView("word", it.hanzi, it.pinyin, it.vietnamese) },
            onSaveError = { saveNoteToWebView("err", it.hanzi, "", it.vietnamese) }
        )
        adapter.showPinyin = AppPrefs.isShowPinyin(this)
        adapter.showVi = AppPrefs.isShowVi(this)
        adapter.showHanzi = AppPrefs.isShowHanzi(this)

        rvTranscript.layoutManager = LinearLayoutManager(this).apply { stackFromEnd = true }
        rvTranscript.adapter = adapter

        // Setup Toggle buttons
        val btnPinyin = overlayView.findViewById<TextView>(R.id.btnTogglePinyin)
        val btnVi = overlayView.findViewById<TextView>(R.id.btnToggleVi)
        val btnHanzi = overlayView.findViewById<TextView>(R.id.btnToggleHanzi)
        fun updateChip(tv: TextView, active: Boolean) {
            tv.setBackgroundResource(if (active) R.drawable.bg_chip_active else R.drawable.bg_chip_inactive)
        }
        updateChip(btnPinyin, adapter.showPinyin)
        updateChip(btnVi, adapter.showVi)
        updateChip(btnHanzi, adapter.showHanzi)

        btnPinyin.setOnClickListener {
            adapter.showPinyin = !adapter.showPinyin
            AppPrefs.setShowPinyin(this, adapter.showPinyin)
            updateChip(btnPinyin, adapter.showPinyin)
            adapter.refreshVisibility()
        }
        btnVi.setOnClickListener {
            adapter.showVi = !adapter.showVi
            AppPrefs.setShowVi(this, adapter.showVi)
            updateChip(btnVi, adapter.showVi)
            adapter.refreshVisibility()
        }
        btnHanzi.setOnClickListener {
            adapter.showHanzi = !adapter.showHanzi
            AppPrefs.setShowHanzi(this, adapter.showHanzi)
            updateChip(btnHanzi, adapter.showHanzi)
            adapter.refreshVisibility()
        }

        overlayView.findViewById<View>(R.id.btnCloseSuggest).setOnClickListener {
            suggestBox.visibility = View.GONE
        }
        overlayView.findViewById<TextView>(R.id.btnSuggestLatest).setOnClickListener {
            val latest = transcriptList.lastOrNull()?.hanzi
            if (latest.isNullOrBlank()) {
                Toast.makeText(this, "Chưa có câu tiếng Trung nào để gợi ý", Toast.LENGTH_SHORT).show()
            } else {
                requestReplySuggestions(latest)
            }
        }
        overlayView.findViewById<TextView>(R.id.btnClearTranscript).setOnClickListener {
            transcriptList.clear()
            adapter.submitList(emptyList())
            suggestBox.visibility = View.GONE
            tvEmptyHint.visibility = View.VISIBLE
        }

        // Setup WebView (embedded assets/index.html)
        overlayWebView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT
            allowFileAccess = true
        }
        overlayWebView.webChromeClient = WebChromeClient()
        overlayWebView.webViewClient = WebViewClient()
        overlayWebView.addJavascriptInterface(WebAppInterface(this), "AndroidBridge")
        overlayWebView.loadUrl("file:///android_asset/index.html")

        // Mode switcher tabs
        val tabTranscript = overlayView.findViewById<TextView>(R.id.tabTranscript)
        val tabPrompt = overlayView.findViewById<TextView>(R.id.tabPrompt)

        fun switchMode(prompt: Boolean) {
            isPromptMode = prompt
            modeTranscript.visibility = if (prompt) View.GONE else View.VISIBLE
            modePrompt.visibility = if (prompt) View.VISIBLE else View.GONE
            tabTranscript.setBackgroundResource(if (!prompt) R.drawable.bg_chip_active else R.drawable.bg_chip_inactive)
            tabPrompt.setBackgroundResource(if (prompt) R.drawable.bg_chip_active else R.drawable.bg_chip_inactive)

            // Allow typing inside WebView when in Prompt mode
            if (prompt) {
                params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
                val keyJs = JSONObject.quote(AppPrefs.getApiKey(this))
                overlayWebView.evaluateJavascript("window.syncNativeApiKey && window.syncNativeApiKey($keyJs);", null)
            } else {
                params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            }
            windowManager.updateViewLayout(overlayView, params)
        }

        tabTranscript.setOnClickListener { switchMode(false) }
        tabPrompt.setOnClickListener { switchMode(true) }

        // Minimize / Resize / Close
        overlayView.findViewById<View>(R.id.btnMinimize).setOnClickListener { setCollapsed(true) }
        overlayView.findViewById<View>(R.id.btnClose).setOnClickListener { stopSelf() }
        overlayView.findViewById<View>(R.id.btnResize).setOnClickListener {
            isExpandedSize = !isExpandedSize
            val dm = resources.displayMetrics
            val lp = panelView.layoutParams
            if (isExpandedSize) {
                lp.width = (dm.widthPixels * 0.94f).toInt()
                lp.height = (dm.heightPixels * 0.62f).toInt()
            } else {
                lp.width = (320 * dm.density).toInt()
                lp.height = (420 * dm.density).toInt()
            }
            panelView.layoutParams = lp
            windowManager.updateViewLayout(overlayView, params)
        }

        // Restore saved custom panel size if present
        val savedW = AppPrefs.getOverlayWidth(this)
        val savedH = AppPrefs.getOverlayHeight(this)
        if (savedW > 0 && savedH > 0) {
            val dm = resources.displayMetrics
            val lp = panelView.layoutParams
            lp.width = savedW.coerceIn((220 * dm.density).toInt(), (dm.widthPixels * 0.98f).toInt())
            lp.height = savedH.coerceIn((200 * dm.density).toInt(), (dm.heightPixels * 0.88f).toInt())
            panelView.layoutParams = lp
        }

        // Dragging on panel header, bubble & bottom-right free-resize handle
        attachDrag(overlayView.findViewById(R.id.dragHandle), isBubble = false)
        attachDrag(bubbleView, isBubble = true)
        attachResize(overlayView.findViewById(R.id.resizeHandle))

        windowManager.addView(overlayView, params)
    }

    private fun setCollapsed(collapse: Boolean) {
        isCollapsed = collapse
        panelView.visibility = if (collapse) View.GONE else View.VISIBLE
        bubbleView.visibility = if (collapse) View.VISIBLE else View.GONE
        if (collapse) {
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        } else if (isPromptMode) {
            params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        }
        windowManager.updateViewLayout(overlayView, params)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDrag(target: View, isBubble: Boolean) {
        var initX = 0
        var initY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false

        target.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initX = params.x
                    initY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > 6 || abs(dy) > 6) moved = true
                    params.x = initX + dx
                    params.y = initY + dy
                    windowManager.updateViewLayout(overlayView, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (isBubble && !moved) setCollapsed(false)
                    true
                }
                else -> false
            }
        }
    }


    @SuppressLint("ClickableViewAccessibility")
    private fun attachResize(handle: View) {
        var initW = 0
        var initH = 0
        var touchX = 0f
        var touchY = 0f

        handle.setOnTouchListener { _, event ->
            val dm = resources.displayMetrics
            val minW = (220 * dm.density).toInt()
            val minH = (200 * dm.density).toInt()
            val maxW = (dm.widthPixels * 0.98f).toInt()
            val maxH = (dm.heightPixels * 0.88f).toInt()

            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initW = panelView.width.takeIf { it > 0 } ?: panelView.layoutParams.width
                    initH = panelView.height.takeIf { it > 0 } ?: panelView.layoutParams.height
                    touchX = event.rawX
                    touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val newW = (initW + (event.rawX - touchX)).toInt().coerceIn(minW, maxW)
                    val newH = (initH + (event.rawY - touchY)).toInt().coerceIn(minH, maxH)
                    val lp = panelView.layoutParams
                    lp.width = newW
                    lp.height = newH
                    panelView.layoutParams = lp
                    windowManager.updateViewLayout(overlayView, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    AppPrefs.setOverlaySize(
                        this,
                        panelView.layoutParams.width,
                        panelView.layoutParams.height
                    )
                    true
                }
                else -> false
            }
        }
    }

    private fun observeTranscripts() {
        serviceScope.launch {
            TranscriptBus.events.collect { hanzi ->
                addOrUpdateTranscript(hanzi)
            }
        }
    }

    private fun addOrUpdateTranscript(hanzi: String) {
        val last = transcriptList.lastOrNull()
        val pinyin = PinyinHelperUtil.toPinyin(hanzi)

        // If the new text simply extends the previous sentence, replace in place
        val itemId: Long
        if (last != null && hanzi.startsWith(last.hanzi) && (System.currentTimeMillis() - last.timestamp) < 5000L) {
            itemId = last.id
            transcriptList[transcriptList.lastIndex] = last.copy(
                hanzi = hanzi,
                pinyin = pinyin,
                isTranslating = adapter.showVi,
                timestamp = System.currentTimeMillis()
            )
        } else {
            itemId = nextId++
            transcriptList.add(
                TranscriptItem(
                    id = itemId,
                    hanzi = hanzi,
                    pinyin = pinyin,
                    isTranslating = adapter.showVi
                )
            )
            if (transcriptList.size > 40) transcriptList.removeAt(0)
        }

        tvEmptyHint.visibility = View.GONE
        adapter.submitList(transcriptList.toList())
        rvTranscript.scrollToPosition((adapter.itemCount - 1).coerceAtLeast(0))

        // Translate asynchronously via FREE Edge Translate (with Google GTX fallback) — zero Gemini quota!
        if (adapter.showVi) {
            serviceScope.launch {
                val vi = EdgeTranslator.translateToVietnamese(hanzi)
                val idx = transcriptList.indexOfFirst { it.id == itemId }
                if (idx >= 0) {
                    transcriptList[idx] = transcriptList[idx].copy(
                        vietnamese = vi,
                        isTranslating = false
                    )
                    adapter.submitList(transcriptList.toList())
                }
            }
        }
    }


    private fun requestReplySuggestions(chineseSentence: String) {
        suggestBox.visibility = View.VISIBLE
        tvSuggestContent.text = "⏳ Đang tạo gợi ý trả lời cho:\n$chineseSentence"
        serviceScope.launch {
            val result = GeminiAssistant.suggestReplies(this@FloatingOverlayService, chineseSentence)
            tvSuggestContent.text = result
        }
    }

    private fun saveNoteToWebView(kind: String, a: String, b: String, c: String) {
        val js = "window.addOverlayNote && window.addOverlayNote(${JSONObject.quote(kind)}, ${JSONObject.quote(a)}, ${JSONObject.quote(b)}, ${JSONObject.quote(c)});"
        overlayWebView.evaluateJavascript(js, null)
        val label = if (kind == "err") "Đã lưu vào mục Lỗi sai" else "Đã lưu vào mục Từ mới"
        Toast.makeText(this, label, Toast.LENGTH_SHORT).show()
    }

    override fun onDestroy() {
        isRunning = false
        serviceScope.cancel()
        if (::overlayView.isInitialized) {
            runCatching { windowManager.removeView(overlayView) }
        }
        if (::overlayWebView.isInitialized) {
            runCatching { overlayWebView.destroy() }
        }
        super.onDestroy()
    }
}
