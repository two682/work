package com.floatquiz.assistant.service

import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import kotlin.math.abs

data class ExtractionResult(
    val text: String,
    val blockCount: Int,
    val imageNodeCount: Int,
    val sourcePackage: String?
)

object ScreenNodeExtractor {

    private const val MAX_DEPTH = 45
    private const val MAX_NODES = 1500
    private val CLOCK_REGEX = Regex("^\\d{1,2}:\\d{2}$")
    private val BATTERY_REGEX = Regex("^\\d{1,3}%$")
    private val IGNORED_PACKAGES = setOf(
        "com.android.systemui",
        "com.android.launcher",
        "com.android.launcher3"
    )

    private data class TextBlock(
        val text: String,
        val rect: Rect
    )

    fun extract(
        windows: List<AccessibilityWindowInfo>?,
        fallbackRootProvider: () -> AccessibilityNodeInfo?,
        selfPackageName: String,
        screenWidthPx: Int,
        screenHeightPx: Int,
        filterNoise: Boolean
    ): ExtractionResult {
        val targetRoot = pickTargetRoot(windows, fallbackRootProvider, selfPackageName)
            ?: return ExtractionResult(
                text = "",
                blockCount = 0,
                imageNodeCount = 0,
                sourcePackage = null
            )

        val sourcePkg = targetRoot.packageName?.toString()
        val blocks = mutableListOf<TextBlock>()
        var visitedCount = 0
        var imageCount = 0

        val topExcludePx = if (filterNoise) (screenHeightPx * 0.045f).toInt() else 0
        val bottomExcludePx = if (filterNoise) (screenHeightPx * 0.96f).toInt() else screenHeightPx

        fun walk(node: AccessibilityNodeInfo, depth: Int) {
            if (depth > MAX_DEPTH || visitedCount >= MAX_NODES) return
            visitedCount++

            if (!node.isVisibleToUser) return

            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            val hasValidBounds = bounds.width() > 0 && bounds.height() > 0 &&
                bounds.right > 0 && bounds.left < screenWidthPx &&
                bounds.bottom > 0 && bounds.top < screenHeightPx

            if (hasValidBounds) {
                val cls = node.className?.toString().orEmpty()
                if (isLikelyContentImage(cls, bounds)) {
                    imageCount++
                }

                val rawText = node.text?.toString()?.trim().orEmpty()
                val rawDesc = node.contentDescription?.toString()?.trim().orEmpty()
                val chosen = when {
                    rawText.isNotEmpty() -> rawText
                    rawDesc.isNotEmpty() -> rawDesc
                    else -> ""
                }

                if (chosen.isNotEmpty()) {
                    val outsideSafeBand = filterNoise &&
                        (bounds.bottom <= topExcludePx || bounds.top >= bottomExcludePx)
                    if (!outsideSafeBand && (!filterNoise || !isNoiseText(chosen))) {
                        blocks.add(TextBlock(chosen, bounds))
                    }
                }
            }

            val childCount = node.childCount
            for (i in 0 until childCount) {
                if (visitedCount >= MAX_NODES) break
                val child = node.getChild(i) ?: continue
                try {
                    walk(child, depth + 1)
                } finally {
                    safeRecycle(child)
                }
            }
        }

        try {
            walk(targetRoot, 0)
        } finally {
            safeRecycle(targetRoot)
        }

        val cleanedBlocks = deduplicateOverlappingBlocks(blocks)
        val formattedText = formatReadingOrder(cleanedBlocks, lineTolerancePx = (screenHeightPx * 0.015f).toInt().coerceIn(18, 42))

        return ExtractionResult(
            text = formattedText,
            blockCount = cleanedBlocks.size,
            imageNodeCount = imageCount,
            sourcePackage = sourcePkg
        )
    }

    private fun pickTargetRoot(
        windows: List<AccessibilityWindowInfo>?,
        fallbackRootProvider: () -> AccessibilityNodeInfo?,
        selfPackageName: String
    ): AccessibilityNodeInfo? {
        if (!windows.isNullOrEmpty()) {
            var bestNode: AccessibilityNodeInfo? = null
            var bestScore = Long.MIN_VALUE

            for (window in windows) {
                if (window.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
                val root = window.root ?: continue
                val pkg = root.packageName?.toString().orEmpty()
                if (pkg == selfPackageName || pkg in IGNORED_PACKAGES) {
                    safeRecycle(root)
                    continue
                }

                val bounds = Rect()
                window.getBoundsInScreen(bounds)
                val area = bounds.width().toLong() * bounds.height().toLong()
                val score = area + (if (window.isActive) 1_000_000_000L else 0L) +
                    (if (window.isFocused) 500_000_000L else 0L)

                if (score > bestScore) {
                    bestNode?.let { safeRecycle(it) }
                    bestNode = root
                    bestScore = score
                } else {
                    safeRecycle(root)
                }
            }

            if (bestNode != null) return bestNode
        }

        val fallbackRoot = fallbackRootProvider()
        if (fallbackRoot != null) {
            val pkg = fallbackRoot.packageName?.toString().orEmpty()
            if (pkg != selfPackageName && pkg !in IGNORED_PACKAGES) {
                return fallbackRoot
            } else {
                safeRecycle(fallbackRoot)
            }
        }
        return null
    }

    private fun isLikelyContentImage(className: String, bounds: Rect): Boolean {
        val isImgClass = className.endsWith("ImageView") ||
            className.endsWith("Image") ||
            className.contains("PhotoView") ||
            className.contains("SubsamplingScaleImageView")
        return isImgClass && bounds.width() >= 120 && bounds.height() >= 70
    }

    private fun isNoiseText(text: String): Boolean {
        if (CLOCK_REGEX.matches(text) || BATTERY_REGEX.matches(text)) return true
        if (text.length == 1) {
            val ch = text[0]
            // Keep single option letters (A-F) and single digits or CJK chars
            val useful = ch in 'A'..'H' || ch in 'a'..'h' || ch.isDigit() ||
                Character.UnicodeScript.of(ch.code) == Character.UnicodeScript.HAN
            if (!useful) return true
        }
        return false
    }

    private fun deduplicateOverlappingBlocks(raw: List<TextBlock>): List<TextBlock> {
        val result = mutableListOf<TextBlock>()
        for (block in raw) {
            val duplicate = result.any { existing ->
                existing.text == block.text &&
                    abs(existing.rect.top - block.rect.top) <= 16 &&
                    abs(existing.rect.left - block.rect.left) <= 16
            }
            if (!duplicate) {
                result.add(block)
            }
        }
        return result
    }

    private fun formatReadingOrder(blocks: List<TextBlock>, lineTolerancePx: Int): String {
        if (blocks.isEmpty()) return ""

        val sorted = blocks.sortedWith(compareBy<TextBlock> { it.rect.top }.thenBy { it.rect.left })
        val lines = mutableListOf<MutableList<TextBlock>>()

        for (block in sorted) {
            val lastLine = lines.lastOrNull()
            if (lastLine != null && abs(block.rect.top - lastLine.first().rect.top) <= lineTolerancePx) {
                lastLine.add(block)
            } else {
                lines.add(mutableListOf(block))
            }
        }

        val sb = StringBuilder()
        var previousLine = ""
        for (line in lines) {
            line.sortBy { it.rect.left }
            val lineText = line.joinToString(" ") { it.text }.trim()
            if (lineText.isEmpty() || lineText == previousLine) continue
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append(lineText)
            previousLine = lineText
        }
        return sb.toString()
    }

    @Suppress("DEPRECATION")
    private fun safeRecycle(node: AccessibilityNodeInfo) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            try {
                node.recycle()
            } catch (_: Throwable) {
                // Ignore double recycle
            }
        }
    }
}
