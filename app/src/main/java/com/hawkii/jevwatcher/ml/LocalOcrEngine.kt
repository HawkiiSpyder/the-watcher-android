package com.hawkii.jevwatcher.ml

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

data class LocalOcrResult(
    val text: String,
    val latencyMs: Long,
)

/**
 * 100% Offline On-Device OCR using bundled Google ML Kit Latin recognizer.
 */
class LocalOcrEngine : AutoCloseable {

    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    suspend fun recognize(bitmap: Bitmap): LocalOcrResult {
        val t0 = System.nanoTime()
        val input = InputImage.fromBitmap(bitmap, 0)
        return suspendCancellableCoroutine { cont ->
            recognizer.process(input)
                .addOnSuccessListener { visionText ->
                    val ms = (System.nanoTime() - t0) / 1_000_000L
                    if (cont.isActive) {
                        cont.resume(LocalOcrResult(visionText.text.trim(), ms))
                    }
                }
                .addOnFailureListener {
                    val ms = (System.nanoTime() - t0) / 1_000_000L
                    if (cont.isActive) {
                        cont.resume(LocalOcrResult("", ms))
                    }
                }
        }
    }

    override fun close() {
        recognizer.close()
    }
}

