package com.floatquiz.assistant.service

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import androidx.annotation.RequiresApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream
import java.lang.ref.WeakReference
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.roundToInt

class QuizAccessibilityService : AccessibilityService() {

    private val captureExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)
        _isConnected.value = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // On-demand screen extraction is triggered from the floating window to minimize battery/CPU use.
    }

    override fun onInterrupt() {
        // No continuous feedback stream to interrupt.
    }

    override fun onDestroy() {
        super.onDestroy()
        if (instanceRef?.get() === this) {
            instanceRef = null
        }
        _isConnected.value = false
        captureExecutor.shutdownNow()
    }

    fun extractCurrentScreenText(filterNoise: Boolean): ExtractionResult {
        val dm = resources.displayMetrics
        return ScreenNodeExtractor.extract(
            windows = windows,
            fallbackRootProvider = { rootInActiveWindow },
            selfPackageName = packageName,
            screenWidthPx = dm.widthPixels,
            screenHeightPx = dm.heightPixels,
            filterNoise = filterNoise
        )
    }

    /**
     * Captures a single in-memory frame via Android 11+ AccessibilityService.takeScreenshot.
     * Never writes any image to disk or gallery.
     */
    fun captureScreenAsBase64(
        maxDimension: Int = 1280,
        jpegQuality: Int = 78,
        onComplete: (Result<String>) -> Unit
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            mainHandler.post {
                onComplete(
                    Result.failure(
                        UnsupportedOperationException("无障碍内存识图需要 Android 11 及以上系统，请使用「读字解题」")
                    )
                )
            }
            return
        }

        takeScreenshotApi30(maxDimension, jpegQuality, onComplete)
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun takeScreenshotApi30(
        maxDimension: Int,
        jpegQuality: Int,
        onComplete: (Result<String>) -> Unit
    ) {
        try {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                captureExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        val result = runCatching {
                            val hardwareBuffer = screenshot.hardwareBuffer
                            val colorSpace = screenshot.colorSpace
                            val hwBitmap = try {
                                Bitmap.wrapHardwareBuffer(hardwareBuffer, colorSpace)
                            } finally {
                                hardwareBuffer.close()
                            } ?: throw IllegalStateException("无法读取屏幕帧缓冲")

                            val swBitmap = try {
                                hwBitmap.copy(Bitmap.Config.ARGB_8888, false)
                                    ?: throw IllegalStateException("屏幕帧转换失败")
                            } finally {
                                hwBitmap.recycle()
                            }

                            val scaledBitmap = scaleDownIfNeeded(swBitmap, maxDimension)
                            if (scaledBitmap !== swBitmap) {
                                swBitmap.recycle()
                            }

                            takeScreenshotApi30(maxDimension, jpegQuality, onComplete)
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun takeScreenshotApi30(
        maxDimension: Int,
        jpegQuality: Int,
        onComplete: (Result<String>) -> Unit
    ) {
        try {
                                val baos = ByteArrayOutputStream()
                                scaledBitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality, baos)
                                Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
                            } finally {
                                scaledBitmap.recycle()
                            }
                        }
                        mainHandler.post { onComplete(result) }
                    }

                    override fun onFailure(errorCode: Int) {
                        val message = when (errorCode) {
                            ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT ->
                                "操作过于频繁，请等待 1 秒后再试"
                            ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS ->
                                "无障碍取帧权限未就绪，请在系统设置中重新开关本无障碍服务"
                            ERROR_TAKE_SCREENSHOT_INVALID_DISPLAY ->
                                "当前显示屏幕无效"
                            else ->
                                "内存取帧失败（错误码：$errorCode），当前页面可能禁止画面采集，请改用「读字解题」"
                        }
                        mainHandler.post {
                            onComplete(Result.failure(IllegalStateException(message)))
                        }
                    }
                }
            )
        } catch (t: Throwable) {
            mainHandler.post { onComplete(Result.failure(t)) }
        }
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap, maxDimension: Int): Bitmap {
        val longest = max(bitmap.width, bitmap.height)
        if (longest <= maxDimension) return bitmap
        val ratio = maxDimension.toFloat() / longest.toFloat()
        val newWidth = (bitmap.width * ratio).roundToInt().coerceAtLeast(1)
        val newHeight = (bitmap.height * ratio).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, newWidth, newHeight, true)
    }

    companion object {
        @Volatile
        private var instanceRef: WeakReference<QuizAccessibilityService>? = null

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        fun currentInstance(): QuizAccessibilityService? = instanceRef?.get()
    }
}
