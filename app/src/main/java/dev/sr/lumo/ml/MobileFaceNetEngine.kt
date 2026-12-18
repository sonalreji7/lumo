package dev.sr.lumo.ml

import android.content.Context
import android.graphics.Bitmap
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.gpu.GpuDelegate
import org.tensorflow.lite.support.common.FileUtil
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * TFLite inference engine for MobileFaceNet (`models/w600k_mbf.tflite`).
 * Expects a 112x112 RGB bitmap, normalizes to [-1, 1], and returns an L2-normalized
 * 512-dimensional embedding.
 */
class MobileFaceNetEngine(
    context: Context,
    useGpu: Boolean = true
) {

    private var gpuDelegate: GpuDelegate? = null
    private val interpreter: Interpreter
    val delegateType: String

    private val pixelBuffer = IntArray(INPUT_SIZE * INPUT_SIZE)
    private val inputBuffer: ByteBuffer = ByteBuffer
        .allocateDirect(4 * INPUT_SIZE * INPUT_SIZE * 3)
        .order(ByteOrder.nativeOrder())
    private val outputBuffer = Array(1) { FloatArray(EMBEDDING_DIM) }

    init {
        val modelBuffer = FileUtil.loadMappedFile(context, MODEL_PATH)
        var resolvedDelegate = "CPU"
        interpreter = if (useGpu) {
            try {
                val delegate = GpuDelegate()
                gpuDelegate = delegate
                val gpuOptions = Interpreter.Options().apply {
                    addDelegate(delegate)
                }
                Interpreter(modelBuffer, gpuOptions).also {
                    resolvedDelegate = "GPU"
                }
            } catch (_: Throwable) {
                gpuDelegate?.close()
                gpuDelegate = null
                createCpuInterpreter(modelBuffer)
            }
        } else {
            createCpuInterpreter(modelBuffer)
        }
        delegateType = resolvedDelegate
    }

    private fun createCpuInterpreter(modelBuffer: ByteBuffer): Interpreter {
        val cpuOptions = Interpreter.Options().apply {
            setNumThreads(4)
            setUseXNNPACK(true)
        }
        return Interpreter(modelBuffer, cpuOptions)
    }

    fun getEmbedding(aligned112: Bitmap): FloatArray {
        require(aligned112.width == INPUT_SIZE && aligned112.height == INPUT_SIZE) {
            "Expected ${INPUT_SIZE}x${INPUT_SIZE} bitmap, got ${aligned112.width}x${aligned112.height}"
        }

        aligned112.getPixels(pixelBuffer, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)
        inputBuffer.rewind()
        for (i in pixelBuffer.indices) {
            val pixel = pixelBuffer[i]
            val r = ((pixel shr 16) and 0xFF).toFloat()
            val g = ((pixel shr 8) and 0xFF).toFloat()
            val b = (pixel and 0xFF).toFloat()
            inputBuffer.putFloat((r - NORM_MEAN) / NORM_STD)
            inputBuffer.putFloat((g - NORM_MEAN) / NORM_STD)
            inputBuffer.putFloat((b - NORM_MEAN) / NORM_STD)
        }
        inputBuffer.rewind()

        interpreter.run(inputBuffer, outputBuffer)

        val raw = outputBuffer[0]
        var sumSq = 0f
        for (i in 0 until EMBEDDING_DIM) {
            val v = raw[i]
            sumSq += v * v
        }
        val norm = sqrt(sumSq)
        val normalized = FloatArray(EMBEDDING_DIM)
        if (norm > 1e-6f) {
            val invNorm = 1f / norm
            for (i in 0 until EMBEDDING_DIM) {
                normalized[i] = raw[i] * invNorm
            }
        }
        return normalized
    }

    fun close() {
        interpreter.close()
        gpuDelegate?.close()
        gpuDelegate = null
    }

    companion object {
        private const val MODEL_PATH = "models/w600k_mbf.tflite"
        private const val INPUT_SIZE = 112
        private const val EMBEDDING_DIM = 512
        private const val NORM_MEAN = 127.5f
        private const val NORM_STD = 127.5f
    }
}
