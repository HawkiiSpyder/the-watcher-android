package com.hawkii.jevwatcher.ml

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import com.hawkii.jevwatcher.guard.VisualDetection
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.min

data class NudeNetInferenceResult(
    val detections: List<VisualDetection>,
    val latencyMs: Long,
    val inputShape: String = "1x3x320x320",
    val modelName: String = "320n.onnx",
)

/**
 * 100% Local On-Device NudeNet 320n.onnx detector via ONNX Runtime Mobile.
 * Matches nudenet/nudenet.py preprocessing & YOLOv8 + NMS postprocessing.
 */
class NudeNetDetector(context: Context) : AutoCloseable {

    companion object {
        const val MODEL_ASSET_NAME = "320n.onnx"
        const val INPUT_SIZE = 320
        const val SCORE_THRESHOLD = 0.25f
        const val NMS_IOU_THRESHOLD = 0.45f

        val LABELS = arrayOf(
            "FEMALE_GENITALIA_COVERED",
            "FACE_FEMALE",
            "BUTTOCKS_EXPOSED",
            "FEMALE_BREAST_EXPOSED",
            "FEMALE_GENITALIA_EXPOSED",
            "MALE_BREAST_EXPOSED",
            "ANUS_EXPOSED",
            "FEET_EXPOSED",
            "BELLY_COVERED",
            "FEET_COVERED",
            "ARMPITS_COVERED",
            "ARMPITS_EXPOSED",
            "FACE_MALE",
            "BELLY_EXPOSED",
            "MALE_GENITALIA_EXPOSED",
            "ANUS_COVERED",
            "FEMALE_BREAST_COVERED",
            "BUTTOCKS_COVERED",
        )
    }

    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val session: OrtSession
    private val inputName: String

    init {
        val modelFile = ensureModelExtracted(context)
        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(2)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        session = env.createSession(modelFile.absolutePath, opts)
        inputName = session.inputNames.iterator().next()
    }

    private fun ensureModelExtracted(context: Context): File {
        val outFile = File(context.filesDir, MODEL_ASSET_NAME)
        if (!outFile.exists() || outFile.length() < 1_000_000L) {
            context.assets.open(MODEL_ASSET_NAME).use { input ->
                outFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
        }
        return outFile
    }

    fun detect(bitmap: Bitmap): NudeNetInferenceResult {
        val t0 = System.nanoTime()
        val origW = bitmap.width
        val origH = bitmap.height
        val maxSize = max(origW, origH)
        val xPad = maxSize - origW
        val yPad = maxSize - origH

        // Pad to square (bottom/right black) and resize to 320x320
        val padded = Bitmap.createBitmap(INPUT_SIZE, INPUT_SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(padded)
        canvas.drawColor(Color.BLACK)
        val dstW = max(1, (origW.toFloat() * INPUT_SIZE / maxSize).toInt())
        val dstH = max(1, (origH.toFloat() * INPUT_SIZE / maxSize).toInt())
        canvas.drawBitmap(bitmap, Rect(0, 0, origW, origH), Rect(0, 0, dstW, dstH), null)

        val pixels = IntArray(INPUT_SIZE * INPUT_SIZE)
        padded.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)
        padded.recycle()

        // NCHW RGB [0.0, 1.0]
        val planeSize = INPUT_SIZE * INPUT_SIZE
        val floatData = FloatArray(3 * planeSize)
        for (i in 0 until planeSize) {
            val px = pixels[i]
            floatData[i] = ((px shr 16) and 0xFF) / 255.0f
            floatData[planeSize + i] = ((px shr 8) and 0xFF) / 255.0f
            floatData[2 * planeSize + i] = (px and 0xFF) / 255.0f
        }

        val shape = longArrayOf(1L, 3L, INPUT_SIZE.toLong(), INPUT_SIZE.toLong())
        val tensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(floatData), shape)

        val detections = mutableListOf<VisualDetection>()
        tensor.use { inputTensor ->
            session.run(mapOf(inputName to inputTensor)).use { result ->
                @Suppress("UNCHECKED_CAST")
                val raw = result[0].value as Array<Array<FloatArray>>
                // raw shape: [1][22][N] where 22 = 4 bbox + 18 classes
                val channels = raw[0]
                val numCols = channels[0].size
                val candidates = mutableListOf<VisualDetection>()

                val scaleX = (origW + xPad).toFloat() / INPUT_SIZE
                val scaleY = (origH + yPad).toFloat() / INPUT_SIZE

                for (col in 0 until numCols) {
                    var bestScore = 0f
                    var bestClass = -1
                    for (c in LABELS.indices) {
                        val s = channels[4 + c][col]
                        if (s > bestScore) {
                            bestScore = s
                            bestClass = c
                        }
                    }
                    if (bestScore >= SCORE_THRESHOLD && bestClass >= 0) {
                        val cx = channels[0][col]
                        val cy = channels[1][col]
                        val bw = channels[2][col]
                        val bh = channels[3][col]

                        val x = ((cx - bw / 2f) * scaleX).coerceIn(0f, origW.toFloat())
                        val y = ((cy - bh / 2f) * scaleY).coerceIn(0f, origH.toFloat())
                        val w = (bw * scaleX).coerceAtMost(origW - x).coerceAtLeast(0f)
                        val h = (bh * scaleY).coerceAtMost(origH - y).coerceAtLeast(0f)

                        candidates.add(
                            VisualDetection(
                                label = LABELS[bestClass],
                                score = bestScore,
                                x = x.toInt(),
                                y = y.toInt(),
                                width = w.toInt(),
                                height = h.toInt(),
                            )
                        )
                    }
                }
                detections.addAll(applyNms(candidates, NMS_IOU_THRESHOLD))
            }
        }

        val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
        return NudeNetInferenceResult(
            detections = detections,
            latencyMs = elapsedMs,
        )
    }

    private fun applyNms(boxes: List<VisualDetection>, iouThreshold: Float): List<VisualDetection> {
        if (boxes.size <= 1) return boxes
        val sorted = boxes.sortedByDescending { it.score }
        val kept = mutableListOf<VisualDetection>()
        val suppressed = BooleanArray(sorted.size)

        for (i in sorted.indices) {
            if (suppressed[i]) continue
            val a = sorted[i]
            kept.add(a)
            for (j in (i + 1) until sorted.size) {
                if (suppressed[j]) continue
                if (iou(a, sorted[j]) > iouThreshold) {
                    suppressed[j] = true
                }
            }
        }
        return kept
    }

    private fun iou(a: VisualDetection, b: VisualDetection): Float {
        val x1 = max(a.x, b.x)
        val y1 = max(a.y, b.y)
        val x2 = min(a.x + a.width, b.x + b.width)
        val y2 = min(a.y + a.height, b.y + b.height)
        val inter = max(0, x2 - x1) * max(0, y2 - y1)
        if (inter <= 0) return 0f
        val union = (a.width * a.height) + (b.width * b.height) - inter
        return if (union <= 0) 0f else inter.toFloat() / union.toFloat()
    }

    override fun close() {
        session.close()
    }
}

