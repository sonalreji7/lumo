package dev.sr.lumo.ml

import android.content.Context
import android.graphics.Bitmap
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.gpu.GpuDelegate
import org.tensorflow.lite.support.common.FileUtil
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.max

data class GenderResult(
    val gender: String,
    val confidence: Float,
    val age: Int
)

/**
 * TFLite inference engine for InsightFace gender/age (`models/genderage.tflite`).
 * Expects a 96x96 RGB bitmap in raw [0, 255] float range (no scaling).
 */
class GenderEngine(
    context: Context,
    useGpu: Boolean = true
) {

    private var gpuDelegate: GpuDelegate? = null
    private val interpreter: Interpreter

    private val pixelBuffer = IntArray(INPUT_SIZE * INPUT_SIZE)
    private val inputBuffer: ByteBuffer = ByteBuffer
        .allocateDirect(4 * INPUT_SIZE * INPUT_SIZE * 3)
        .order(ByteOrder.nativeOrder())
    private val outputBuffer = Array(1) { FloatArray(OUTPUT_DIM) }

    init {
        val modelBuffer = FileUtil.loadMappedFile(context, MODEL_PATH)
        interpreter = if (useGpu) {
            try {
                val delegate = GpuDelegate()
                gpuDelegate = delegate
                val gpuOptions = Interpreter.Options().apply {
                    addDelegate(delegate)
                }
                Interpreter(modelBuffer, gpuOptions)
            } catch (_: Throwable) {
                gpuDelegate?.close()
                gpuDelegate = null
                val cpuOptions = Interpreter.Options().apply {
                    setNumThreads(4)
                    setUseXNNPACK(true)
                }
                Interpreter(modelBuffer, cpuOptions)
            }
        } else {
            val cpuOptions = Interpreter.Options().apply {
                setNumThreads(4)
                setUseXNNPACK(true)
            }
            Interpreter(modelBuffer, cpuOptions)
        }
    }

    fun classify(crop96: Bitmap): GenderResult {
        require(crop96.width == INPUT_SIZE && crop96.height == INPUT_SIZE) {
            "Expected ${INPUT_SIZE}x${INPUT_SIZE} bitmap, got ${crop96.width}x${crop96.height}"
        }

        crop96.getPixels(pixelBuffer, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)
        inputBuffer.rewind()
        for (i in pixelBuffer.indices) {
            val pixel = pixelBuffer[i]
            inputBuffer.putFloat(((pixel shr 16) and 0xFF).toFloat())
            inputBuffer.putFloat(((pixel shr 8) and 0xFF).toFloat())
            inputBuffer.putFloat((pixel and 0xFF).toFloat())
        }
        inputBuffer.rewind()

        interpreter.run(inputBuffer, outputBuffer)

        val out = outputBuffer[0]
        val femaleLogit = out[0]
        val maleLogit = out[1]
        val maxLogit = max(femaleLogit, maleLogit)
        val expFemale = exp(femaleLogit - maxLogit)
        val expMale = exp(maleLogit - maxLogit)
        val sumExp = expFemale + expMale

        val probFemale = if (sumExp > 0f) expFemale / sumExp else 0.5f
        val probMale = if (sumExp > 0f) expMale / sumExp else 0.5f
        val isMale = probMale >= probFemale

        return GenderResult(
            gender = if (isMale) "M" else "F",
            confidence = if (isMale) probMale else probFemale,
            age = (out[2] * 100f).toInt().coerceAtLeast(0)
        )
    }

    fun close() {
        interpreter.close()
        gpuDelegate?.close()
        gpuDelegate = null
    }

    companion object {
        private const val MODEL_PATH = "models/genderage.tflite"
        private const val INPUT_SIZE = 96
        private const val OUTPUT_DIM = 3
    }
}
