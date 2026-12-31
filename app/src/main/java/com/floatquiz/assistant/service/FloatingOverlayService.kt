package com.floatquiz.assistant.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.floatquiz.assistant.R
import com.floatquiz.assistant.data.ConfigRepository
import com.floatquiz.assistant.databinding.OverlayBubbleBinding
import com.floatquiz.assistant.databinding.OverlayPanelBinding
import com.floatquiz.assistant.network.AiApiClient
import com.floatquiz.assistant.network.StreamChunk
import com.floatquiz.assistant.ui.MainActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.min

class FloatingOverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var configRepository: ConfigRepository
    private val apiClient = AiApiClient()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var bubbleBinding: OverlayBubbleBinding? = null
    private var panelBinding: OverlayPanelBinding? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var panelParams: WindowManager.LayoutParams? = null

    private var isExpanded = false
    private var activeSolveJob: Job? = null
    private var lastSolveMode: SolveMode = SolveMode.TEXT
    private var lastAnswerText: String = ""

    private enum class SolveMode { TEXT, VISION }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        configRepository = ConfigRepository(this)

        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "请先授予悬浮窗权限", Toast.LENGTH_SHORT).show()
            stopSelf()
            return
        }

        startForegroundSafely()
        initOverlayViews()
        _isRunning.value = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_REFRESH_CONFIG -> {
                applyOverlayAlpha()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        activeSolveJob?.cancel()
        serviceScope.cancel()
        removeViewSafely(bubbleBinding?.root)
        removeViewSafely(panelBinding?.root)
        bubbleBinding = null
        panelBinding = null
        _isRunning.value = false
    }

    private fun startForegroundSafely() {
        val channelId = CHANNEL_ID
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            channelId,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        )
        nm.createNotificationChannel(channel)

        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, FloatingOverlayService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification: Notification = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(R.drawable.ic_stat_quiz)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(getString(R.string.notification_text))
            .setOngoing(true)
            .setContentIntent(contentPendingIntent)
            .addAction(0, "关闭悬浮窗", stopPendingIntent)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun initOverlayViews() {
        val themedContext = ContextThemeWrapper(this, R.style.Theme_FloatQuizAssistant)
        val inflater = LayoutInflater.from(themedContext)
        val dm = resources.displayMetrics

        // 1. Floating Bubble
        val bubble = OverlayBubbleBinding.inflate(inflater)
        val bParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dm.widthPixels - dpToPx(64)
            y = (dm.heightPixels * 0.35f).toInt()
        }

        setupDragAndClick(
            dragView = bubble.root,
            params = bParams,
            snapToEdge = true,
            onClick = {
                expandPanel(autoSolveIfIdle = true)
            }
        )

        // 2. Expanded Panel
        val panel = OverlayPanelBinding.inflate(inflater)
        val panelWidth = min(dpToPx(332), dm.widthPixels - dpToPx(24))
        val pParams = WindowManager.LayoutParams(
            panelWidth,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (dm.widthPixels - panelWidth) / 2
            y = dpToPx(64)
        }

        setupDragAndClick(
            dragView = panel.headerDragArea,
            params = pParams,
            snapToEdge = false,
            onClick = null,
            viewToUpdate = panel.root
        )

        panel.btnCollapse.setOnClickListener { collapsePanel() }
        panel.btnCloseOverlay.setOnClickListener { stopSelf() }
        panel.btnSolveText.setOnClickListener { solveWithText() }
        panel.btnSolveVision.setOnClickListener { solveWithVision() }
        panel.btnToggleSource.setOnClickListener {
            val visible = panel.sourcePreviewContainer.visibility == View.VISIBLE
            panel.sourcePreviewContainer.visibility = if (visible) View.GONE else View.VISIBLE
        }
        panel.btnStopStream.setOnClickListener {
            activeSolveJob?.cancel()
            panel.btnStopStream.visibility = View.GONE
            panel.tvStatus.text = "已停止生成"
        }
        panel.btnRetry.setOnClickListener {
            when (lastSolveMode) {
                SolveMode.TEXT -> solveWithText()
                SolveMode.VISION -> solveWithVision()
            }
        }
        panel.btnCopyAnswer.setOnClickListener {
            val textToCopy = panel.tvAnswer.text?.toString().orEmpty()
            if (textToCopy.isBlank()) return@setOnClickListener
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("AI解答", textToCopy))
            Toast.makeText(this, "已复制答案", Toast.LENGTH_SHORT).show()
        }

        bubbleBinding = bubble
        panelBinding = panel
        bubbleParams = bParams
        panelParams = pParams

        panel.root.visibility = View.GONE
        applyOverlayAlpha()

        windowManager.addView(bubble.root, bParams)
        windowManager.addView(panel.root, pParams)
    }

    private fun applyOverlayAlpha() {
        val alpha = configRepository.load().overlayAlpha
        panelBinding?.root?.alpha = alpha
    }

    private fun expandPanel(autoSolveIfIdle: Boolean) {
        isExpanded = true
        bubbleBinding?.root?.visibility = View.GONE
        panelBinding?.root?.visibility = View.VISIBLE

        if (autoSolveIfIdle && activeSolveJob?.isActive != true && lastAnswerText.isBlank()) {
            solveWithText()
        }
    }

    private fun collapsePanel() {
        isExpanded = false
        panelBinding?.root?.visibility = View.GONE
        bubbleBinding?.root?.visibility = View.VISIBLE
    }

    private fun solveWithText() {
        val panel = panelBinding ?: return
        val accessibility = QuizAccessibilityService.currentInstance()
        if (accessibility == null) {
            panel.tvStatus.text = "无障碍服务未开启"
            panel.tvAnswer.text = "请先返回主界面开启「无障碍读屏服务」，然后再点击「读字解题」。"
            return
        }

        val config = configRepository.load()
        lastSolveMode = SolveMode.TEXT
        activeSolveJob?.cancel()

        val extracted = accessibility.extractCurrentScreenText(filterNoise = config.filterNoise)
        panel.tvSourcePreview.text = extracted.text.ifBlank { "（未提取到文字内容）" }

        if (extracted.text.isBlank()) {
            panel.tvStatus.text = "当前页面未读取到文字"
            panel.tvAnswer.text = buildString {
                append("无障碍控件树未读取到有效文字。\n")
                append("常见原因：题目是纯图片、Canvas 自绘或游戏引擎渲染。\n\n")
                append("建议点击上方「识图解题」按钮（Android 11+ 无障碍内存取帧），直接调用视觉模型识别。")
            }
            return
        }

        val hintSuffix = if (extracted.imageNodeCount > 0) {
            " · 检测到 ${extracted.imageNodeCount} 处图片，若不全可点「识图」"
        } else {
            ""
        }
        panel.tvStatus.text = "已读屏 ${extracted.text.length} 字$hintSuffix"
        panel.tvAnswer.text = "正在请求 ${config.textModel} ..."
        panel.btnStopStream.visibility = View.VISIBLE
        lastAnswerText = ""

        activeSolveJob = serviceScope.launch {
            collectStreamToPanel(
                panel = panel,
                flow = apiClient.solveFromText(config, extracted.text),
                successStatus = "完成（${config.textModel} · 读字模式）"
            )
        }
    }

    private fun solveWithVision() {
        val panel = panelBinding ?: return
        val accessibility = QuizAccessibilityService.currentInstance()
        if (accessibility == null) {
            panel.tvStatus.text = "无障碍服务未开启"
            panel.tvAnswer.text = "请先返回主界面开启「无障碍读屏服务」，然后再点击「识图解题」。"
            return
        }

        val config = configRepository.load()
        val visionModel = config.effectiveVisionModel()
        lastSolveMode = SolveMode.VISION
        activeSolveJob?.cancel()

        panel.tvStatus.text = "正在无感提取当前画面帧..."
        panel.tvAnswer.text = "正在内存取帧（不存相册），稍候自动调用 $visionModel ..."
        panel.btnStopStream.visibility = View.VISIBLE
        lastAnswerText = ""

        activeSolveJob = serviceScope.launch {
            // Grab auxiliary text hint before hiding panel
            val hintResult = accessibility.extractCurrentScreenText(filterNoise = config.filterNoise)
            panel.tvSourcePreview.text = hintResult.text.ifBlank { "（识图模式：以屏幕画面为主）" }

            val captureResult = try {
                // Hide floating panel briefly so it does not cover the question in the captured frame
                panel.root.visibility = View.INVISIBLE
                delay(150)
                captureFrameSuspend(accessibility)
            } finally {
                if (isExpanded) {
                    panel.root.visibility = View.VISIBLE
                }
            }

            val base64 = captureResult.getOrElse { err ->
                panel.btnStopStream.visibility = View.GONE
                panel.tvStatus.text = "取帧失败"
                panel.tvAnswer.text = err.message ?: "无法获取当前屏幕画面"
                return@launch
            }

            panel.tvStatus.text = "已取帧（内存 JPEG ${base64.length / 1024} KB）· 正在调用 $visionModel..."
            collectStreamToPanel(
                panel = panel,
                flow = apiClient.solveFromImage(
                    config = config,
                    jpegBase64 = base64,
                    extractedTextHint = hintResult.text
                ),
                successStatus = "完成（$visionModel · 识图模式）"
            )
        }
    }

    private suspend fun captureFrameSuspend(accessibility: QuizAccessibilityService): Result<String> {
        return suspendCancellableCoroutine { cont ->
            accessibility.captureScreenAsBase64 { result ->
                if (cont.isActive) {
                    cont.resume(result)
                }
            }
        }
    }

    private suspend fun collectStreamToPanel(
        panel: OverlayPanelBinding,
        flow: kotlinx.coroutines.flow.Flow<StreamChunk>,
        successStatus: String
    ) {
        val reasoningBuilder = StringBuilder()
        val contentBuilder = StringBuilder()

        try {
            flow.collect { chunk ->
                when (chunk) {
                    is StreamChunk.Reasoning -> reasoningBuilder.append(chunk.delta)
                    is StreamChunk.Content -> contentBuilder.append(chunk.delta)
                }
                val combined = buildDisplayText(reasoningBuilder, contentBuilder)
                lastAnswerText = combined
                panel.tvAnswer.text = combined
                panel.answerScrollView.post {
                    panel.answerScrollView.fullScroll(View.FOCUS_DOWN)
                }
            }

            val finalText = buildDisplayText(reasoningBuilder, contentBuilder)
            if (finalText.isBlank()) {
                panel.tvAnswer.text = "模型返回了空内容，请检查模型名称或稍后重试。"
                panel.tvStatus.text = "返回为空"
            } else {
                lastAnswerText = finalText
                panel.tvAnswer.text = finalText
                panel.tvStatus.text = successStatus
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            panel.tvStatus.text = "调用失败"
            panel.tvAnswer.text = "请求出错：\n${t.message ?: t.javaClass.simpleName}"
        } finally {
            panel.btnStopStream.visibility = View.GONE
        }
    }

    private fun buildDisplayText(reasoning: StringBuilder, content: StringBuilder): String {
        if (reasoning.isEmpty()) return content.toString()
        if (content.isEmpty()) return "【思考过程】\n$reasoning"
        return "$content\n\n──────────\n【思考过程】\n$reasoning"
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupDragAndClick(
        dragView: View,
        params: WindowManager.LayoutParams,
        snapToEdge: Boolean,
        onClick: (() -> Unit)?,
        viewToUpdate: View = dragView
    ) {
        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false
        val clickSlop = dpToPx(8)

        dragView.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > clickSlop || abs(dy) > clickSlop) {
                        moved = true
                    }
                    val dm = resources.displayMetrics
                    params.x = (initialX + dx).coerceIn(0, (dm.widthPixels - viewToUpdate.width).coerceAtLeast(0))
                    params.y = (initialY + dy).coerceIn(0, (dm.heightPixels - viewToUpdate.height).coerceAtLeast(0))
                    updateViewLayoutSafely(viewToUpdate, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        onClick?.invoke()
                    } else if (snapToEdge) {
                        val dm = resources.displayMetrics
                        val mid = dm.widthPixels / 2
                        params.x = if (params.x + viewToUpdate.width / 2 < mid) {
                            dpToPx(8)
                        } else {
                            (dm.widthPixels - viewToUpdate.width - dpToPx(8)).coerceAtLeast(0)
                        }
                        updateViewLayoutSafely(viewToUpdate, params)
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun updateViewLayoutSafely(view: View, params: WindowManager.LayoutParams) {
        if (view.isAttachedToWindow) {
            try {
                windowManager.updateViewLayout(view, params)
            } catch (_: Throwable) {
                // Ignore if view is being detached
            }
        }
    }

    private fun removeViewSafely(view: View?) {
        if (view != null && view.isAttachedToWindow) {
            try {
                windowManager.removeView(view)
            } catch (_: Throwable) {
                // Ignore
            }
        }
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }

    companion object {
        const val ACTION_START = "com.floatquiz.assistant.ACTION_START"
        const val ACTION_STOP = "com.floatquiz.assistant.ACTION_STOP"
        const val ACTION_REFRESH_CONFIG = "com.floatquiz.assistant.ACTION_REFRESH_CONFIG"

        private const val CHANNEL_ID = "float_quiz_overlay_channel"
        private const val NOTIFICATION_ID = 1001

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        fun start(context: Context) {
            val intent = Intent(context, FloatingOverlayService::class.java).apply {
                action = ACTION_START
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, FloatingOverlayService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }

        fun refreshConfig(context: Context) {
            if (!_isRunning.value) return
            val intent = Intent(context, FloatingOverlayService::class.java).apply {
                action = ACTION_REFRESH_CONFIG
            }
            context.startService(intent)
        }
    }
}
