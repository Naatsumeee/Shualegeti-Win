package com.examhelper.shua.data.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtLoggingLevel
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.Closeable
import java.nio.FloatBuffer
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Pure-JVM PP-OCRv5 pipeline: PP-DocLayout-S layout, DB text detection,
 * optional 180-degree orientation classification and CRNN recognition.
 *
 * The three OCR networks expect BGR CHW float tensors (plane 0 = blue),
 * matching the verified C++ reference. The layout model expects RGB.
 */
class OnnxRapidOcrEngine(
    concurrency: Int = RapidOcrConcurrency.DEFAULT
) : OcrProvider, Closeable {

    private val level = RapidOcrConcurrency.clamp(concurrency)
    override val concurrency: Int = level
    override val displayLanes: Int = level

    private val env = OrtEnvironment.getEnvironment()
    private val permit = Semaphore(level)
    private val initLock = Any()
    private val detLock = Any()
    private val angleLock = Any()
    private val recLock = Any()
    private val layoutInitLock = Any()

    @Volatile
    private var closed = false
    private var sessions: Sessions? = null
    private var layoutEngine: OnnxLayoutEngine? = null
    private var layoutInitTried = false

    val layoutEngineAvailable: Boolean
        get() = getOrCreateLayoutEngine() != null

    override suspend fun recognize(image: BufferedImage, detectOrientation: Boolean): OcrPageResult {
        require(image.width > 0 && image.height > 0) { "无效的图像尺寸" }
        val active = getOrCreateSessions()
        return permit.withPermit {
            withContext(Dispatchers.Default) {
                val source = toRgbImage(image)
                val rawLayout = analyzeLayoutInternal(source)
                val boxes = detectTextBoxes(active, source)
                if (boxes.isEmpty()) {
                    return@withContext OcrPageResult("", emptyList(), rawLayout)
                }

                val crops = boxes.map { crop(source, it) }
                val rotateAll = if (detectOrientation) {
                    val angles = crops.map { classifyAngle(active, it) }
                    val sum = angles.sum()
                    sum.toDouble() >= crops.size / 2.0
                } else {
                    false
                }

                val blocks = ArrayList<OcrBlock>(boxes.size)
                for (i in boxes.indices) {
                    val line = if (rotateAll) rotate180(crops[i]) else crops[i]
                    val text = recognizeLine(active, line)
                    if (text.isNotBlank()) blocks += OcrBlock(text, boxes[i])
                }

                val layout = LayoutAnalyzer.withGutters(
                    rawLayout,
                    blocks.map { it.box },
                    source.width
                )
                val text = ReadingOrder.rebuildReadingOrder(blocks, source.width, layout)
                OcrPageResult(text = text, blocks = blocks, layout = layout)
            }
        }
    }

    override suspend fun analyzeLayout(image: BufferedImage): PageLayout =
        withContext(Dispatchers.Default) {
            if (image.width <= 0 || image.height <= 0) PageLayout.NONE
            else analyzeLayoutInternal(image)
        }

    private fun analyzeLayoutInternal(image: BufferedImage): PageLayout {
        val engine = getOrCreateLayoutEngine() ?: return PageLayout.NONE
        return LayoutAnalyzer.analyze(engine, image)
    }

    private fun getOrCreateLayoutEngine(): OnnxLayoutEngine? {
        layoutEngine?.let { return it }
        synchronized(layoutInitLock) {
            layoutEngine?.let { return it }
            if (closed || layoutInitTried) return null
            layoutInitTried = true
            layoutEngine = runCatching { OnnxLayoutEngine() }.getOrNull()
            return layoutEngine
        }
    }

    private fun getOrCreateSessions(): Sessions {
        sessions?.let { return it }
        synchronized(initLock) {
            sessions?.let { return it }
            check(!closed) { "OnnxRapidOcrEngine 已释放" }

            val threads = Runtime.getRuntime().availableProcessors().coerceIn(1, 2)
            var det: OrtSession? = null
            var angle: OrtSession? = null
            var rec: OrtSession? = null
            try {
                det = createSession(DET_MODEL, threads)
                angle = createSession(ANGLE_MODEL, 1)
                rec = createSession(REC_MODEL, threads)
                val created = Sessions(
                    det = det,
                    angle = angle,
                    rec = rec,
                    keys = loadKeys(),
                    detInput = det.inputNames.first(),
                    detOutput = det.outputNames.first(),
                    angleInput = angle.inputNames.first(),
                    angleOutput = angle.outputNames.first(),
                    recInput = rec.inputNames.first(),
                    recOutput = rec.outputNames.first()
                )
                sessions = created
                return created
            } catch (t: Throwable) {
                runCatching { rec?.close() }
                runCatching { angle?.close() }
                runCatching { det?.close() }
                throw t
            }
        }
    }

    private fun createSession(resource: String, threads: Int): OrtSession {
        val options = OrtSession.SessionOptions()
        return try {
            options.setIntraOpNumThreads(threads)
            options.setInterOpNumThreads(1)
            options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            options.setSessionLogLevel(OrtLoggingLevel.ORT_LOGGING_LEVEL_ERROR)
            env.createSession(loadModelResource(resource), options)
        } finally {
            options.close()
        }
    }

    private fun loadKeys(): List<String> {
        val raw = loadModelResource(KEYS_RESOURCE).toString(Charsets.UTF_8)
        val keys = ArrayList<String>(18385)
        keys += "#"
        for (line in raw.split('\n')) {
            val key = line.trimEnd('\r')
            if (key.isNotEmpty()) keys += key
        }
        keys += " "
        return keys
    }

    private fun detectTextBoxes(active: Sessions, image: BufferedImage): List<Box> {
        val paddedW = image.width + DET_PADDING * 2
        val paddedH = image.height + DET_PADDING * 2
        val maxSide = max(paddedW, paddedH)
        val scale = if (maxSide > DET_MAX_SIDE) DET_MAX_SIDE.toFloat() / maxSide else 1f

        var dstW = max(1, (paddedW * scale).toInt())
        var dstH = max(1, (paddedH * scale).toInt())
        if (dstW % 32 != 0) dstW = max(32, (dstW / 32) * 32)
        if (dstH % 32 != 0) dstH = max(32, (dstH / 32) * 32)
        val ratioW = dstW.toFloat() / paddedW
        val ratioH = dstH.toFloat() / paddedH

        val padded = BufferedImage(paddedW, paddedH, BufferedImage.TYPE_INT_RGB)
        val graphics = padded.createGraphics()
        try {
            graphics.color = Color.WHITE
            graphics.fillRect(0, 0, paddedW, paddedH)
            graphics.drawImage(image, DET_PADDING, DET_PADDING, null)
        } finally {
            graphics.dispose()
        }

        val resized = resizeRgb(padded, dstW, dstH)
        val input = toBgrChw(resized, DB_LUT_B, DB_LUT_G, DB_LUT_R)
        val tensor = OnnxTensor.createTensor(
            env,
            FloatBuffer.wrap(input),
            longArrayOf(1, 3, dstH.toLong(), dstW.toLong())
        )
        val output = try {
            synchronized(detLock) {
                check(!closed) { "OnnxRapidOcrEngine 已释放" }
                active.det.run(mapOf(active.detInput to tensor), setOf(active.detOutput)).use { result ->
                    val outTensor = result.get(active.detOutput).orElse(null) as? OnnxTensor
                    if (outTensor == null) null else readDbOutput(outTensor)
                }
            }
        } finally {
            tensor.close()
        }
        return if (output == null) {
            emptyList()
        } else {
            findTextBoxes(
                prob = output.data,
                outH = output.height,
                outW = output.width,
                ratioW = ratioW,
                ratioH = ratioH,
                srcW = image.width,
                srcH = image.height
            )
        }
    }

    private fun readDbOutput(tensor: OnnxTensor): DbOutput? {
        val shape = (tensor.info as? TensorInfo)?.shape ?: return null
        if (shape.size < 4) return null
        val outH = shape[2].toInt()
        val outW = shape[3].toInt()
        if (outH <= 0 || outW <= 0) return null
        val buffer = tensor.floatBuffer
        val data = FloatArray(buffer.remaining())
        buffer.get(data)
        if (data.size < outH * outW) return null
        return DbOutput(data, outH, outW)
    }

    private fun findTextBoxes(
        prob: FloatArray,
        outH: Int,
        outW: Int,
        ratioW: Float,
        ratioH: Float,
        srcW: Int,
        srcH: Int
    ): List<Box> {
        val area = outH * outW
        val binary = BooleanArray(area)
        for (i in 0 until min(area, prob.size)) {
            if (prob[i] >= DET_BOX_THRESH) binary[i] = true
        }

        val dilated = BooleanArray(area)
        for (y in 0 until outH) {
            val row = y * outW
            for (x in 0 until outW) {
                val idx = row + x
                if (!binary[idx]) continue
                dilated[idx] = true
                if (x + 1 < outW) dilated[idx + 1] = true
                if (y + 1 < outH) {
                    dilated[idx + outW] = true
                    if (x + 1 < outW) dilated[idx + outW + 1] = true
                }
            }
        }

        val visited = BooleanArray(area)
        val queue = IntArray(area)
        val boxes = mutableListOf<Box>()

        for (start in 0 until area) {
            if (!dilated[start] || visited[start]) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            visited[start] = true
            var minX = outW
            var maxX = -1
            var minY = outH
            var maxY = -1
            var pixelCount = 0

            while (head < tail) {
                val idx = queue[head++]
                val y = idx / outW
                val x = idx - y * outW
                pixelCount++
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y

                val y0 = max(0, y - 1)
                val y1 = min(outH - 1, y + 1)
                val x0 = max(0, x - 1)
                val x1 = min(outW - 1, x + 1)
                for (ny in y0..y1) {
                    val nrow = ny * outW
                    for (nx in x0..x1) {
                        val nidx = nrow + nx
                        if (dilated[nidx] && !visited[nidx]) {
                            visited[nidx] = true
                            queue[tail++] = nidx
                        }
                    }
                }
            }

            val boxW = (maxX - minX + 1).toFloat()
            val boxH = (maxY - minY + 1).toFloat()
            if (pixelCount < 2 || max(boxW, boxH) < DET_MIN_BOX_SIDE) continue

            var scoreSum = 0f
            var scoreCount = 0
            for (y in minY..maxY) {
                val row = y * outW
                for (x in minX..maxX) {
                    scoreSum += prob[row + x]
                    scoreCount++
                }
            }
            val boxScore = if (scoreCount > 0) scoreSum / scoreCount else 0f
            if (boxScore < DET_BOX_SCORE_THRESH) continue

            val perimeter = 2f * (boxW + boxH)
            val expand = if (perimeter > 0f) boxW * boxH * DET_UNCLIP_RATIO / perimeter else 0f
            val leftP = minX - expand
            val topP = minY - expand
            val rightP = maxX + 1 + expand
            val bottomP = maxY + 1 + expand
            if (max(rightP - leftP, bottomP - topP) < DET_MIN_BOX_SIDE + 2f) continue

            val left = floor(leftP / ratioW - DET_PADDING).toInt().coerceIn(0, srcW - 1)
            val top = floor(topP / ratioH - DET_PADDING).toInt().coerceIn(0, srcH - 1)
            val right = ceil(rightP / ratioW - DET_PADDING).toInt().coerceIn(left + 1, srcW)
            val bottom = ceil(bottomP / ratioH - DET_PADDING).toInt().coerceIn(top + 1, srcH)
            if (right - left < 2 || bottom - top < 2) continue

            boxes += Box(left, top, right, bottom)
        }
        return boxes.sortedWith(compareBy({ it.top }, { it.left }))
    }

    private fun classifyAngle(active: Sessions, crop: BufferedImage): Int {
        val inputImage = adjustTargetImage(crop, ANGLE_WIDTH, ANGLE_HEIGHT)
        val input = toBgrChw(inputImage, NORM_LUT, NORM_LUT, NORM_LUT)
        val tensor = OnnxTensor.createTensor(
            env,
            FloatBuffer.wrap(input),
            longArrayOf(1, 3, ANGLE_HEIGHT.toLong(), ANGLE_WIDTH.toLong())
        )
        return try {
            synchronized(angleLock) {
                check(!closed) { "OnnxRapidOcrEngine 已释放" }
                active.angle.run(mapOf(active.angleInput to tensor), setOf(active.angleOutput)).use { result ->
                    val outTensor = result.get(active.angleOutput).orElse(null) as? OnnxTensor
                        ?: return@synchronized 0
                    val buffer = outTensor.floatBuffer
                    if (!buffer.hasRemaining()) return@synchronized 0
                    var maxIndex = 0
                    var maxValue = buffer.get(0)
                    for (i in 1 until buffer.remaining()) {
                        val value = buffer.get(i)
                        if (value > maxValue) {
                            maxValue = value
                            maxIndex = i
                        }
                    }
                    if (maxIndex in 0..1) maxIndex else 0
                }
            }
        } finally {
            tensor.close()
        }
    }

    private fun recognizeLine(active: Sessions, crop: BufferedImage): String {
        val dstHeight = REC_HEIGHT
        val dstWidth = max(1, (crop.width * dstHeight.toFloat() / crop.height.coerceAtLeast(1)).toInt())
            .coerceAtMost(MAX_REC_WIDTH)
        val resized = resizeRgb(crop, dstWidth, dstHeight)
        val input = toBgrChw(resized, NORM_LUT, NORM_LUT, NORM_LUT)
        val tensor = OnnxTensor.createTensor(
            env,
            FloatBuffer.wrap(input),
            longArrayOf(1, 3, dstHeight.toLong(), dstWidth.toLong())
        )
        val output = try {
            synchronized(recLock) {
                check(!closed) { "OnnxRapidOcrEngine 已释放" }
                active.rec.run(mapOf(active.recInput to tensor), setOf(active.recOutput)).use { result ->
                    val outTensor = result.get(active.recOutput).orElse(null) as? OnnxTensor
                        ?: return@synchronized null
                    val shape = (outTensor.info as? TensorInfo)?.shape ?: return@synchronized null
                    val buffer = outTensor.floatBuffer
                    val data = FloatArray(buffer.remaining())
                    buffer.get(data)
                    val classCount = if (shape.isNotEmpty()) shape.last().toInt() else 0
                    if (classCount <= 0) return@synchronized null
                    val timeSteps = if (shape.size >= 2) {
                        shape[shape.size - 2].toInt()
                    } else {
                        data.size / classCount
                    }
                    RecOutput(data, timeSteps, classCount)
                }
            }
        } finally {
            tensor.close()
        }
        return if (output == null) "" else ctcDecode(output, active.keys)
    }

    private fun ctcDecode(output: RecOutput, keys: List<String>): String {
        val builder = StringBuilder()
        val classes = output.classCount
        val steps = min(output.timeSteps, output.data.size / classes)
        var lastIndex = 0
        for (t in 0 until steps) {
            val start = t * classes
            var maxIndex = 0
            var maxValue = output.data[start]
            for (c in 1 until classes) {
                val value = output.data[start + c]
                if (value > maxValue) {
                    maxValue = value
                    maxIndex = c
                }
            }
            if (maxIndex > 0 && maxIndex < keys.size && !(t > 0 && maxIndex == lastIndex)) {
                builder.append(keys[maxIndex])
            }
            lastIndex = maxIndex
        }
        return builder.toString()
    }

    private fun adjustTargetImage(crop: BufferedImage, dstWidth: Int, dstHeight: Int): BufferedImage {
        val scale = dstHeight.toFloat() / crop.height.coerceAtLeast(1)
        val angleWidth = max(1, (crop.width * scale).toInt())
        val resized = resizeRgb(crop, angleWidth, dstHeight)
        val fitted = BufferedImage(dstWidth, dstHeight, BufferedImage.TYPE_INT_RGB)
        val graphics = fitted.createGraphics()
        try {
            graphics.color = Color.WHITE
            graphics.fillRect(0, 0, dstWidth, dstHeight)
            val copyWidth = min(angleWidth, dstWidth)
            graphics.drawImage(resized, 0, 0, copyWidth, dstHeight, 0, 0, copyWidth, dstHeight, null)
        } finally {
            graphics.dispose()
        }
        return fitted
    }

    private fun crop(image: BufferedImage, box: Box): BufferedImage {
        val left = box.left.coerceIn(0, image.width - 1)
        val top = box.top.coerceIn(0, image.height - 1)
        val right = box.right.coerceIn(left + 1, image.width)
        val bottom = box.bottom.coerceIn(top + 1, image.height)
        return image.getSubimage(left, top, right - left, bottom - top)
    }

    private fun rotate180(image: BufferedImage): BufferedImage {
        val width = image.width
        val height = image.height
        val pixels = IntArray(width * height)
        image.getRGB(0, 0, width, height, pixels, 0, width)
        val reversed = IntArray(pixels.size)
        for (i in pixels.indices) reversed[i] = pixels[pixels.size - 1 - i]
        val out = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        out.setRGB(0, 0, width, height, reversed, 0, width)
        return out
    }

    private fun toRgbImage(image: BufferedImage): BufferedImage {
        if (image.type == BufferedImage.TYPE_INT_RGB) return image
        val out = BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_RGB)
        val graphics = out.createGraphics()
        try {
            graphics.color = Color.WHITE
            graphics.fillRect(0, 0, image.width, image.height)
            graphics.drawImage(image, 0, 0, null)
        } finally {
            graphics.dispose()
        }
        return out
    }

    private fun resizeRgb(src: BufferedImage, dstWidth: Int, dstHeight: Int): BufferedImage {
        val width = dstWidth.coerceAtLeast(1)
        val height = dstHeight.coerceAtLeast(1)
        if (src.width == width && src.height == height && src.type == BufferedImage.TYPE_INT_RGB) {
            return src
        }
        val out = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val graphics = out.createGraphics()
        try {
            graphics.color = Color.WHITE
            graphics.fillRect(0, 0, width, height)
            graphics.setRenderingHint(
                RenderingHints.KEY_INTERPOLATION,
                RenderingHints.VALUE_INTERPOLATION_BILINEAR
            )
            graphics.setRenderingHint(
                RenderingHints.KEY_RENDERING,
                RenderingHints.VALUE_RENDER_QUALITY
            )
            graphics.drawImage(src, 0, 0, width, height, null)
        } finally {
            graphics.dispose()
        }
        return out
    }

    private fun toBgrChw(
        image: BufferedImage,
        lutB: FloatArray,
        lutG: FloatArray,
        lutR: FloatArray
    ): FloatArray {
        val width = image.width
        val height = image.height
        val plane = width * height
        val out = FloatArray(plane * 3)
        val pixels = IntArray(plane)
        image.getRGB(0, 0, width, height, pixels, 0, width)
        for (i in pixels.indices) {
            val pixel = pixels[i]
            out[i] = lutB[pixel and 0xFF]
            out[plane + i] = lutG[(pixel ushr 8) and 0xFF]
            out[2 * plane + i] = lutR[(pixel ushr 16) and 0xFF]
        }
        return out
    }

    override fun close() {
        var activeSessions: Sessions? = null
        var activeLayout: OnnxLayoutEngine? = null
        synchronized(initLock) {
            if (closed) return
            closed = true
            activeSessions = sessions
            sessions = null
        }
        synchronized(layoutInitLock) {
            activeLayout = layoutEngine
            layoutEngine = null
        }
        runCatching { activeSessions?.close() }
        runCatching { activeLayout?.close() }
    }

    private data class DbOutput(val data: FloatArray, val height: Int, val width: Int)
    private data class RecOutput(val data: FloatArray, val timeSteps: Int, val classCount: Int)

    private class Sessions(
        val det: OrtSession,
        val angle: OrtSession,
        val rec: OrtSession,
        val keys: List<String>,
        val detInput: String,
        val detOutput: String,
        val angleInput: String,
        val angleOutput: String,
        val recInput: String,
        val recOutput: String
    ) : Closeable {
        override fun close() {
            runCatching { rec.close() }
            runCatching { angle.close() }
            runCatching { det.close() }
        }
    }

    companion object {
        private const val DET_MODEL = "models/ch_PP-OCRv5_det_mobile.onnx"
        private const val REC_MODEL = "models/ch_PP-OCRv5_rec_mobile.onnx"
        private const val ANGLE_MODEL = "models/ch_ppocr_mobile_v2.0_cls_infer.onnx"
        private const val KEYS_RESOURCE = "models/ppocrv5_dict.txt"

        private const val DET_PADDING = 50
        private const val DET_MAX_SIDE = 1920
        private const val DET_BOX_THRESH = 0.2f
        private const val DET_BOX_SCORE_THRESH = 0.5f
        private const val DET_UNCLIP_RATIO = 1.8f
        private const val DET_MIN_BOX_SIDE = 3f

        private const val ANGLE_WIDTH = 192
        private const val ANGLE_HEIGHT = 48
        private const val REC_HEIGHT = 48
        private const val MAX_REC_WIDTH = 3200

        // BGR channel means/norms for DB (plane 0 = blue, matching the C++ reference).
        private val DB_LUT_B = FloatArray(256) {
            (it - 0.485f * 255f) / (0.229f * 255f)
        }
        private val DB_LUT_G = FloatArray(256) {
            (it - 0.456f * 255f) / (0.224f * 255f)
        }
        private val DB_LUT_R = FloatArray(256) {
            (it - 0.406f * 255f) / (0.225f * 255f)
        }
        private val NORM_LUT = FloatArray(256) {
            (it - 127.5f) / 127.5f
        }
    }
}
