package com.examhelper.shua.data.ocr

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtLoggingLevel
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.Closeable
import java.nio.FloatBuffer
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.min

class OnnxLayoutEngine(
    private val modelResource: String = "models/pp_doclayout_s.onnx",
    private val threadCount: Int = Runtime.getRuntime().availableProcessors().coerceIn(1, 2)
) : Closeable {

    private val lock = Any()
    @Volatile
    private var session: OrtSession? = null
    @Volatile
    private var closed = false
    private var imageInputName: String = "image"
    private var scaleInputName: String = "scale_factor"
    private var detOutputName: String = "fetch_name_0"
    private var countOutputName: String? = null

    fun analyze(image: BufferedImage): PageLayout = LayoutAnalyzer.analyze(this, image)

    fun detect(image: BufferedImage, scoreThresh: Float = SCORE_THRESH): List<LayoutRegion> {
        require(image.width > 0 && image.height > 0) { "无效的图像尺寸" }
        val activeSession = getOrCreateSession()
        val srcW = image.width
        val srcH = image.height

        val scale = min(INPUT_SIZE.toFloat() / srcW, INPUT_SIZE.toFloat() / srcH)
        val newW = (srcW * scale).toInt().coerceAtLeast(1)
        val newH = (srcH * scale).toInt().coerceAtLeast(1)
        val canvas = BufferedImage(INPUT_SIZE, INPUT_SIZE, BufferedImage.TYPE_INT_RGB)
        canvas.createGraphics().let { graphics ->
            try {
                graphics.color = Color.WHITE
                graphics.fillRect(0, 0, INPUT_SIZE, INPUT_SIZE)
                graphics.setRenderingHint(
                    RenderingHints.KEY_INTERPOLATION,
                    RenderingHints.VALUE_INTERPOLATION_BILINEAR
                )
                graphics.drawImage(image, 0, 0, newW, newH, null)
            } finally {
                graphics.dispose()
            }
        }

        val plane = INPUT_SIZE * INPUT_SIZE
        val input = FloatArray(3 * plane)
        val pixels = IntArray(plane)
        canvas.getRGB(0, 0, INPUT_SIZE, INPUT_SIZE, pixels, 0, INPUT_SIZE)
        for (index in pixels.indices) {
            val pixel = pixels[index]
            input[index] = LUT_R[(pixel ushr 16) and 0xFF]
            input[plane + index] = LUT_G[(pixel ushr 8) and 0xFF]
            input[2 * plane + index] = LUT_B[pixel and 0xFF]
        }

        val env = OrtEnvironment.getEnvironment()
        val imageTensor = OnnxTensor.createTensor(
            env,
            FloatBuffer.wrap(input),
            longArrayOf(1, 3, INPUT_SIZE.toLong(), INPUT_SIZE.toLong())
        )
        val scaleTensor = OnnxTensor.createTensor(
            env,
            FloatBuffer.wrap(floatArrayOf(scale, scale)),
            longArrayOf(1, 2)
        )
        try {
            val inputs = mapOf(
                imageInputName to imageTensor,
                scaleInputName to scaleTensor
            )
            val requestedOutputs = buildSet {
                add(detOutputName)
                countOutputName?.let { add(it) }
            }
            return synchronized(lock) {
                check(!closed) { "OnnxLayoutEngine 已释放" }
                val result = activeSession.run(inputs, requestedOutputs)
                try {
                    parseDetections(result, srcW, srcH, scoreThresh)
                } finally {
                    result.close()
                }
            }
        } finally {
            imageTensor.close()
            scaleTensor.close()
        }
    }

    private fun getOrCreateSession(): OrtSession {
        session?.let { return it }
        synchronized(lock) {
            session?.let { return it }
            check(!closed) { "OnnxLayoutEngine 已释放" }
            val env = OrtEnvironment.getEnvironment()
            val options = OrtSession.SessionOptions()
            val created = try {
                options.setIntraOpNumThreads(threadCount)
                options.setInterOpNumThreads(1)
                options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                options.setSessionLogLevel(OrtLoggingLevel.ORT_LOGGING_LEVEL_ERROR)
                env.createSession(loadModelResource(modelResource), options)
            } finally {
                options.close()
            }

            val inputNames = created.inputNames.toList()
            scaleInputName = inputNames.firstOrNull { it.contains("scale", ignoreCase = true) }
                ?: inputNames.getOrNull(1)
                ?: error("版面模型缺少 scale_factor 输入")
            imageInputName = inputNames.firstOrNull { it != scaleInputName }
                ?: inputNames.firstOrNull()
                ?: error("版面模型缺少 image 输入")

            val outputInfos = created.outputInfo
            detOutputName = outputInfos.entries.firstOrNull { (_, node) ->
                val shape = (node.info as? TensorInfo)?.shape
                shape != null && shape.size >= 2 && shape.last() == 6L
            }?.key ?: created.outputNames.firstOrNull()
                ?: error("版面模型没有输出")
            countOutputName = created.outputNames.firstOrNull { it != detOutputName }

            session = created
            return created
        }
    }

    private fun parseDetections(
        result: OrtSession.Result,
        srcW: Int,
        srcH: Int,
        scoreThresh: Float
    ): List<LayoutRegion> {
        val detTensor = result.get(detOutputName).orElse(null) as? OnnxTensor ?: return emptyList()
        val detInfo = detTensor.info as? TensorInfo ?: return emptyList()
        val shape = detInfo.shape
        val buffer = detTensor.floatBuffer
        val data = FloatArray(buffer.remaining())
        buffer.get(data)
        val columns = if (shape.size >= 2) shape.last().toInt() else 6
        if (columns < 6) return emptyList()
        var rows = if (shape.size == 2) shape[0].toInt() else data.size / columns
        rows = rows.coerceAtMost(data.size / columns)

        val countName = countOutputName
        if (countName != null) {
            val countTensor = result.get(countName).orElse(null) as? OnnxTensor
            val count = countTensor?.let(::readScalarInt) ?: -1
            if (count in 1 until rows) rows = count
        }

        val candidates = mutableListOf<RawDetection>()
        for (row in 0 until rows) {
            val base = row * columns
            val score = data[base + 1]
            if (score < scoreThresh) continue
            val labelId = data[base].toInt()
            val x1 = data[base + 2].coerceIn(0f, srcW.toFloat())
            val y1 = data[base + 3].coerceIn(0f, srcH.toFloat())
            val x2 = data[base + 4].coerceIn(0f, srcW.toFloat())
            val y2 = data[base + 5].coerceIn(0f, srcH.toFloat())
            if (x2 - x1 < 2f || y2 - y1 < 2f) continue
            candidates += RawDetection(labelId, LABELS.getOrElse(labelId) { "text" }, score, x1, y1, x2, y2)
        }

        candidates.sortByDescending { it.score }
        val kept = mutableListOf<RawDetection>()
        for (candidate in candidates) {
            val duplicate = kept.any {
                it.labelId == candidate.labelId && iou(it, candidate) > 0.5f
            }
            if (!duplicate) kept += candidate
        }

        return kept.map { detection ->
            LayoutRegion(
                type = detection.label,
                box = Box(
                    left = floor(detection.x1).toInt().coerceIn(0, srcW),
                    top = floor(detection.y1).toInt().coerceIn(0, srcH),
                    right = ceil(detection.x2).toInt().coerceIn(0, srcW),
                    bottom = ceil(detection.y2).toInt().coerceIn(0, srcH)
                ),
                score = detection.score
            )
        }
    }

    private fun readScalarInt(tensor: OnnxTensor): Int {
        val info = tensor.info as? TensorInfo ?: return -1
        return when (info.type) {
            OnnxJavaType.INT32 -> tensor.intBuffer.let { if (it.hasRemaining()) it.get(0) else -1 }
            OnnxJavaType.INT64 -> tensor.longBuffer.let { if (it.hasRemaining()) it.get(0).toInt() else -1 }
            OnnxJavaType.FLOAT -> tensor.floatBuffer.let { if (it.hasRemaining()) it.get(0).toInt() else -1 }
            else -> -1
        }
    }

    private fun iou(first: RawDetection, second: RawDetection): Float {
        val x1 = maxOf(first.x1, second.x1)
        val y1 = maxOf(first.y1, second.y1)
        val x2 = minOf(first.x2, second.x2)
        val y2 = minOf(first.y2, second.y2)
        val width = (x2 - x1).coerceAtLeast(0f)
        val height = (y2 - y1).coerceAtLeast(0f)
        val intersection = width * height
        if (intersection <= 0f) return 0f
        val firstArea = (first.x2 - first.x1) * (first.y2 - first.y1)
        val secondArea = (second.x2 - second.x1) * (second.y2 - second.y1)
        val union = firstArea + secondArea - intersection
        return if (union > 0f) intersection / union else 0f
    }

    override fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            val current = session
            session = null
            runCatching { current?.close() }
        }
    }

    private data class RawDetection(
        val labelId: Int,
        val label: String,
        val score: Float,
        val x1: Float,
        val y1: Float,
        val x2: Float,
        val y2: Float
    )

    companion object {
        private const val INPUT_SIZE = 480
        private const val SCORE_THRESH = 0.3f
        private val MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
        private val STD = floatArrayOf(0.229f, 0.224f, 0.225f)
        private val LUT_R = FloatArray(256) { ((it / 255f) - MEAN[0]) / STD[0] }
        private val LUT_G = FloatArray(256) { ((it / 255f) - MEAN[1]) / STD[1] }
        private val LUT_B = FloatArray(256) { ((it / 255f) - MEAN[2]) / STD[2] }

        val LABELS = listOf(
            "paragraph_title", "image", "text", "number", "abstract", "content",
            "figure_title", "formula", "table", "table_title", "reference", "doc_title",
            "footnote", "header", "algorithm", "footer", "seal", "chart_title",
            "chart", "formula_number", "header_image", "footer_image", "aside_text"
        )
    }
}
