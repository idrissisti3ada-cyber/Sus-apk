package com.example.ocr

import android.graphics.Bitmap
import android.graphics.RectF
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.tasks.await
import kotlin.math.roundToInt

class ScreenOcrEngine {
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    suspend fun scanBitmapForCodes(
        fullBitmap: Bitmap,
        watchRegionNormalized: RectF?
    ): List<String> {
        val targetBitmap = cropToRegionIfNeeded(fullBitmap, watchRegionNormalized)
        val shouldRecycleCrop = targetBitmap !== fullBitmap
        return try {
            val image = InputImage.fromBitmap(targetBitmap, 0)
            val visionText = recognizer.process(image).await()
            val combined = buildString {
                for (block in visionText.textBlocks) {
                    for (line in block.lines) {
                        append(line.text)
                        append('\n')
                    }
                }
            }
            CodeExtractor.extractTwelveCharCodes(combined)
        } finally {
            if (shouldRecycleCrop && !targetBitmap.isRecycled) {
                targetBitmap.recycle()
            }
        }
    }

    private fun cropToRegionIfNeeded(fullBitmap: Bitmap, region: RectF?): Bitmap {
        if (region == null) return fullBitmap
        val w = fullBitmap.width
        val h = fullBitmap.height
        if (w <= 0 || h <= 0) return fullBitmap

        val left = (region.left.coerceIn(0f, 1f) * w).roundToInt().coerceIn(0, w - 1)
        val top = (region.top.coerceIn(0f, 1f) * h).roundToInt().coerceIn(0, h - 1)
        val right = (region.right.coerceIn(0f, 1f) * w).roundToInt().coerceIn(left + 1, w)
        val bottom = (region.bottom.coerceIn(0f, 1f) * h).roundToInt().coerceIn(top + 1, h)

        val cropW = (right - left).coerceAtLeast(1)
        val cropH = (bottom - top).coerceAtLeast(1)
        if (cropW >= w && cropH >= h) return fullBitmap

        return Bitmap.createBitmap(fullBitmap, left, top, cropW, cropH)
    }

    fun close() {
        recognizer.close()
    }
}
