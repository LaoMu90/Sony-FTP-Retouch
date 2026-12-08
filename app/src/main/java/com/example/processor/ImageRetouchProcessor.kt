package com.example.processor

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import androidx.exifinterface.media.ExifInterface
import com.example.model.RetouchSettings
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceContour
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import org.opencv.photo.Photo
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class RetouchResult(
    val outputFile: File,
    val facesDetected: Int,
    val usedOpenCv: Boolean,
    val elapsedMs: Long,
)

/**
 * Bộ xử lý Retouch ảnh chạy 100% On-device dành cho Sony A7 IV:
 * 1. Đọc ảnh an toàn bộ nhớ (giới hạn cạnh dài tối đa 4096px) + chuẩn hóa hướng EXIF.
 * 2. Cân bằng trắng tự động (Auto White Balance) trong không gian màu CIE LAB giữ màu da tự nhiên.
 * 3. Tách vùng da mặt chính xác bằng ML Kit Face Contours (loại trừ mắt, lông mày, môi, lỗ mũi)
 *    kết hợp mặt nạ sắc độ da YCrCb để tự động bỏ qua tóc che mặt.
 * 4. Nhặt mụn/khuyết điểm nhỏ (OpenCV Inpaint Telea) + Làm mịn da giữ chi tiết lỗ chân lông
 *    (Bilateral Filter kết hợp Frequency Separation đơn giản hóa).
 * 5. Xuất JPG chất lượng cao (95%) và sao chép đầy đủ EXIF cơ bản của máy ảnh Sony A7 IV.
 */
class ImageRetouchProcessor {

    private val openCvReady = AtomicBoolean(false)

    private val faceDetector: FaceDetector by lazy {
        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setContourMode(FaceDetectorOptions.CONTOUR_MODE_ALL)
            .setMinFaceSize(0.06f)
            .build()
        FaceDetection.getClient(options)
    }

    private fun ensureOpenCvInitialized(): Boolean {
        if (openCvReady.get()) return true
        val initialized = runCatching { OpenCVLoader.initLocal() }.getOrDefault(false)
        if (initialized) {
            openCvReady.set(true)
        }
        return initialized
    }

    suspend fun processImage(
        sourceFile: File,
        outputDir: File,
        settings: RetouchSettings,
        onStageUpdate: (String) -> Unit = {},
    ): RetouchResult = withContext(Dispatchers.Default) {
        val startTime = System.currentTimeMillis()
        if (!sourceFile.exists() || sourceFile.length() <= 0L) {
            throw IllegalArgumentException("File nguồn không tồn tại hoặc rỗng: ${sourceFile.name}")
        }
        if (!outputDir.exists()) outputDir.mkdirs()

        val outputFile = File(outputDir, "retouched_${sourceFile.nameWithoutExtension}.jpg")

        onStageUpdate("Đọc ảnh & chuẩn hóa EXIF")
        val sourceBitmap = decodeOrientedBitmap(sourceFile, MAX_WORKING_DIMENSION)
            ?: throw IllegalStateException("Không thể giải mã file ảnh JPG: ${sourceFile.name}")

        var workingBitmap: Bitmap? = null
        try {
            // Detect faces via ML Kit on upright RGB bitmap
            onStageUpdate("Nhận diện khuôn mặt (ML Kit)")
            val faces = detectFacesSafe(sourceBitmap)

            val hasOpenCv = ensureOpenCvInitialized()
            workingBitmap = if (hasOpenCv) {
                processWithOpenCv(
                    source = sourceBitmap,
                    faces = faces,
                    settings = settings,
                    onStageUpdate = onStageUpdate,
                )
            } else {
                processWithAndroidFallback(
                    source = sourceBitmap,
                    settings = settings,
                    onStageUpdate = onStageUpdate,
                )
            }

            onStageUpdate("Xuất JPG 95% & giữ EXIF")
            FileOutputStream(outputFile).use { fos ->
                val ok = workingBitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, fos)
                if (!ok) {
                    throw IllegalStateException("Không thể nén file JPG đầu ra.")
                }
                fos.flush()
            }

            copyEssentialExif(sourceFile, outputFile)

            RetouchResult(
                outputFile = outputFile,
                facesDetected = faces.size,
                usedOpenCv = hasOpenCv,
                elapsedMs = System.currentTimeMillis() - startTime,
            )
        } finally {
            if (workingBitmap != null && workingBitmap !== sourceBitmap && !workingBitmap.isRecycled) {
                workingBitmap.recycle()
            }
            if (!sourceBitmap.isRecycled) {
                sourceBitmap.recycle()
            }
        }
    }

    fun close() {
        runCatching { faceDetector.close() }
    }

    private suspend fun detectFacesSafe(bitmap: Bitmap): List<Face> {
        return runCatching {
            val inputImage = InputImage.fromBitmap(bitmap, 0)
            faceDetector.process(inputImage).await()
        }.getOrDefault(emptyList())
    }

    private fun processWithOpenCv(
        source: Bitmap,
        faces: List<Face>,
        settings: RetouchSettings,
        onStageUpdate: (String) -> Unit,
    ): Bitmap {
        val rgbaMat = Mat()
        val rgbMat = Mat()
        try {
            Utils.bitmapToMat(source, rgbaMat)
            Imgproc.cvtColor(rgbaMat, rgbMat, Imgproc.COLOR_RGBA2RGB)

            // 1. Auto White Balance & gentle tone balance (skin-safe LAB)
            if (settings.autoWhiteBalance) {
                onStageUpdate("Auto White Balance (LAB)")
                applySkinSafeAutoWhiteBalance(rgbMat)
            }

            // 2. Per-face skin mask, blemish removal & detail-preserving skin smoothing
            if (faces.isNotEmpty() && (settings.skinSmoothingPercent > 0 || settings.blemishRemoval)) {
                val strength = settings.skinSmoothingPercent / 100.0
                onStageUpdate("Retouch ${faces.size} khuôn mặt (Bilateral + Spot)")
                for (face in faces) {
                    retouchSingleFaceRegion(
                        fullRgb = rgbMat,
                        face = face,
                        smoothingStrength = strength,
                        enableBlemishRemoval = settings.blemishRemoval,
                    )
                }
            }

            val outputRgba = Mat()
            try {
                Imgproc.cvtColor(rgbMat, outputRgba, Imgproc.COLOR_RGB2RGBA)
                val outBitmap = Bitmap.createBitmap(
                    source.width,
                    source.height,
                    Bitmap.Config.ARGB_8888,
                )
                Utils.matToBitmap(outputRgba, outBitmap)
                return outBitmap
            } finally {
                outputRgba.release()
            }
        } finally {
            rgbaMat.release()
            rgbMat.release()
        }
    }

    /**
     * Cân bằng trắng tự động trong không gian CIE LAB với hệ số giảm chấn (damping = 0.55)
     * và giới hạn dịch chuyển màu để khử ám màu vàng/xanh nhưng vẫn giữ sắc da hồng hào tự nhiên.
     */
    private fun applySkinSafeAutoWhiteBalance(rgbMat: Mat) {
        val labMat = Mat()
        val channels = ArrayList<Mat>(3)
        val claheL = Mat()
        try {
            Imgproc.cvtColor(rgbMat, labMat, Imgproc.COLOR_RGB2Lab)
            Core.split(labMat, channels)
            val lChan = channels[0]
            val aChan = channels[1]
            val bChan = channels[2]

            // Neutralize color cast gently in a* (green-magenta) and b* (blue-yellow)
            val meanA = Core.mean(aChan).`val`[0]
            val meanB = Core.mean(bChan).`val`[0]

            // Target slightly warm natural neutral (a=128.5, b=130.0) to avoid cold/dead skin tones
            val shiftA = ((128.5 - meanA) * 0.50).coerceIn(-8.0, 8.0)
            val shiftB = ((130.0 - meanB) * 0.55).coerceIn(-11.0, 11.0)

            Core.add(aChan, Scalar(shiftA), aChan)
            Core.add(bChan, Scalar(shiftB), bChan)

            // Gentle local contrast lift on luminance (L*) blended at 20%
            val clahe = Imgproc.createCLAHE(1.4, Size(8.0, 8.0))
            clahe.apply(lChan, claheL)
            Core.addWeighted(lChan, 0.80, claheL, 0.20, 0.0, lChan)

            Core.merge(channels, labMat)
            Imgproc.cvtColor(labMat, rgbMat, Imgproc.COLOR_Lab2RGB)
        } finally {
            claheL.release()
            channels.forEach { it.release() }
            labMat.release()
        }
    }

    /**
     * Xử lý riêng từng ROI khuôn mặt (tối ưu tốc độ & RAM trên ảnh độ phân giải cao Sony A7 IV).
     */
    private fun retouchSingleFaceRegion(
        fullRgb: Mat,
        face: Face,
        smoothingStrength: Double,
        enableBlemishRemoval: Boolean,
    ) {
        val box = face.boundingBox
        val pad = (max(box.width(), box.height()) * 0.16f).roundToInt()
        val roiRect = Rect(
            (box.left - pad).coerceAtLeast(0),
            (box.top - pad).coerceAtLeast(0),
            (box.right + pad).coerceAtMost(fullRgb.cols()),
            (box.bottom + pad).coerceAtMost(fullRgb.rows()),
        )
        if (roiRect.width() < 32 || roiRect.height() < 32) return

        val cvRect = org.opencv.core.Rect(roiRect.left, roiRect.top, roiRect.width(), roiRect.height())
        val roiView = fullRgb.submat(cvRect)
        val roiWork = roiView.clone()
        val skinMask = buildPreciseFaceSkinMask(face, roiRect, roiWork)

        try {
            // Step 1: Spot / Blemish Healing inside face skin mask
            if (enableBlemishRemoval) {
                applyBlemishSpotHealing(roiWork, skinMask)
            }

            // Step 2: Detail-preserving Bilateral Filter + Frequency Separation micro-pore retention
            if (smoothingStrength > 0.01) {
                applyFrequencyAwareBilateralSmoothing(
                    roiRgb = roiWork,
                    featheredSkinMask = skinMask,
                    strength = smoothingStrength,
                )
            } else {
                // Blend blemish-healed skin only using mask
                blendWithMask(roiView, roiWork, skinMask, 1.0)
                return
            }

            roiWork.copyTo(roiView)
        } finally {
            skinMask.release()
            roiWork.release()
            roiView.release()
        }
    }

    /**
     * Tạo mặt nạ da mặt chính xác từ ML Kit FaceContour:
     * - Điền kín viền khuôn mặt (FaceContour.FACE)
     * - Trừ chính xác mắt, lông mày, môi, mũi để không bao giờ làm mờ vùng cần sắc nét
     * - Giao với mặt nạ màu da YCrCb để tự động loại trừ tóc mái / gọng kính
     * - Làm mềm biên (Gaussian Feather) để hòa trộn tự nhiên.
     */
    private fun buildPreciseFaceSkinMask(
        face: Face,
        roiRect: Rect,
        roiRgb: Mat,
    ): Mat {
        val rows = roiRect.height()
        val cols = roiRect.width()
        val geometricMask = Mat.zeros(rows, cols, CvType.CV_8UC1)
        val ycrcb = Mat()
        val colorSkinMask = Mat()
        val combinedMask = Mat()

        try {
            val faceContour = face.getContour(FaceContour.FACE)?.points
            if (!faceContour.isNullOrEmpty()) {
                val poly = MatOfPoint(*faceContour.map {
                    Point((it.x - roiRect.left).toDouble(), (it.y - roiRect.top).toDouble())
                }.toTypedArray())
                Imgproc.fillPoly(geometricMask, listOf(poly), Scalar(255.0))
                poly.release()
            } else {
                // Fallback ellipse inside face bounding box if contour points are unavailable
                val center = Point(
                    (face.boundingBox.exactCenterX() - roiRect.left).toDouble(),
                    (face.boundingBox.exactCenterY() - roiRect.top).toDouble(),
                )
                val axes = Size(
                    face.boundingBox.width() * 0.44,
                    face.boundingBox.height() * 0.48,
                )
                Imgproc.ellipse(geometricMask, center, axes, 0.0, 0.0, 360.0, Scalar(255.0), -1)
            }

            // Carve out sharp facial features (eyes, eyebrows, lips, nose base)
            val featureStroke = max(4, (min(rows, cols) * 0.032).roundToInt())

            carvePolygonFeature(geometricMask, face, FaceContour.LEFT_EYE, roiRect, featureStroke)
            carvePolygonFeature(geometricMask, face, FaceContour.RIGHT_EYE, roiRect, featureStroke)
            carvePolygonFeature(geometricMask, face, FaceContour.UPPER_LIP_TOP, roiRect, featureStroke)
            carvePolygonFeature(geometricMask, face, FaceContour.LOWER_LIP_BOTTOM, roiRect, featureStroke)
            carveLipsRegion(geometricMask, face, roiRect, featureStroke)
            carvePolylineFeature(geometricMask, face, FaceContour.LEFT_EYEBROW_TOP, roiRect, featureStroke)
            carvePolylineFeature(geometricMask, face, FaceContour.LEFT_EYEBROW_BOTTOM, roiRect, featureStroke)
            carvePolylineFeature(geometricMask, face, FaceContour.RIGHT_EYEBROW_TOP, roiRect, featureStroke)
            carvePolylineFeature(geometricMask, face, FaceContour.RIGHT_EYEBROW_BOTTOM, roiRect, featureStroke)
            carvePolylineFeature(geometricMask, face, FaceContour.NOSE_BOTTOM, roiRect, (featureStroke * 0.8).roundToInt().coerceAtLeast(3))

            // Intersect with broad YCrCb skin-tone band so hair strands / dark glasses are excluded
            Imgproc.cvtColor(roiRgb, ycrcb, Imgproc.COLOR_RGB2YCrCb)
            Core.inRange(ycrcb, Scalar(25.0, 127.0, 72.0), Scalar(252.0, 182.0, 134.0), colorSkinMask)

            // Smooth color mask slightly to avoid pepper noise inside skin pores
            val morphKernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(7.0, 7.0))
            Imgproc.morphologyEx(colorSkinMask, colorSkinMask, Imgproc.MORPH_CLOSE, morphKernel)
            morphKernel.release()

            Core.bitwise_and(geometricMask, colorSkinMask, combinedMask)

            // Feather edges smoothly proportional to face size
            val featherK = makeOdd((min(rows, cols) * 0.055).roundToInt().coerceIn(7, 35))
            Imgproc.GaussianBlur(combinedMask, combinedMask, Size(featherK.toDouble(), featherK.toDouble()), 0.0)

            return combinedMask
        } finally {
            geometricMask.release()
            ycrcb.release()
            colorSkinMask.release()
        }
    }

    private fun carvePolygonFeature(
        mask: Mat,
        face: Face,
        contourType: Int,
        roiRect: Rect,
        dilationStroke: Int,
    ) {
        val points = face.getContour(contourType)?.points ?: return
        if (points.size < 3) return
        val poly = MatOfPoint(*points.map {
            Point((it.x - roiRect.left).toDouble(), (it.y - roiRect.top).toDouble())
        }.toTypedArray())
        Imgproc.fillPoly(mask, listOf(poly), Scalar(0.0))
        Imgproc.polylines(mask, listOf(poly), true, Scalar(0.0), dilationStroke)
        poly.release()
    }

    private fun carveLipsRegion(
        mask: Mat,
        face: Face,
        roiRect: Rect,
        dilationStroke: Int,
    ) {
        val upper = face.getContour(FaceContour.UPPER_LIP_TOP)?.points.orEmpty()
        val lower = face.getContour(FaceContour.LOWER_LIP_BOTTOM)?.points.orEmpty()
        if (upper.size + lower.size < 4) return
        val combined = upper + lower.reversed()
        val poly = MatOfPoint(*combined.map {
            Point((it.x - roiRect.left).toDouble(), (it.y - roiRect.top).toDouble())
        }.toTypedArray())
        Imgproc.fillPoly(mask, listOf(poly), Scalar(0.0))
        Imgproc.polylines(mask, listOf(poly), true, Scalar(0.0), dilationStroke)
        poly.release()
    }

    private fun carvePolylineFeature(
        mask: Mat,
        face: Face,
        contourType: Int,
        roiRect: Rect,
        thickness: Int,
    ) {
        val points = face.getContour(contourType)?.points ?: return
        if (points.size < 2) return
        val poly = MatOfPoint(*points.map {
            Point((it.x - roiRect.left).toDouble(), (it.y - roiRect.top).toDouble())
        }.toTypedArray())
        Imgproc.polylines(mask, listOf(poly), false, Scalar(0.0), thickness)
        poly.release()
    }

    /**
     * Phát hiện đốm mụn / vết thâm cục bộ (small localized dark/reddish anomalies) trong vùng da mặt
     * và xóa mượt bằng OpenCV Photo.inpaint(INPAINT_TELEA).
     */
    private fun applyBlemishSpotHealing(roiRgb: Mat, featheredSkinMask: Mat) {
        val lab = Mat()
        val labChannels = ArrayList<Mat>(3)
        val medianL = Mat()
        val medianA = Mat()
        val darkDiff = Mat()
        val redDiff = Mat()
        val rawSpotMask = Mat()
        val strictSkin = Mat()
        val filteredSpotMask = Mat.zeros(roiRgb.size(), CvType.CV_8UC1)
        val bgr = Mat()
        val healedBgr = Mat()

        try {
            Imgproc.cvtColor(roiRgb, lab, Imgproc.COLOR_RGB2Lab)
            Core.split(lab, labChannels)
            val lChan = labChannels[0]
            val aChan = labChannels[1]

            // Estimate smooth local skin neighborhood using median filter scaled to face size
            val minDim = min(roiRgb.cols(), roiRgb.rows())
            val medianK = makeOdd((minDim * 0.032).roundToInt().coerceIn(9, 25))
            Imgproc.medianBlur(lChan, medianL, medianK)
            Imgproc.medianBlur(aChan, medianA, medianK)

            // Dark blemishes have lower L* than surrounding skin; reddish pimples have higher a*
            Core.subtract(medianL, lChan, darkDiff)
            Core.subtract(aChan, medianA, redDiff)

            val darkThresh = Mat()
            val redThresh = Mat()
            try {
                Imgproc.threshold(darkDiff, darkThresh, 13.0, 255.0, Imgproc.THRESH_BINARY)
                Imgproc.threshold(redDiff, redThresh, 7.5, 255.0, Imgproc.THRESH_BINARY)
                Core.bitwise_or(darkThresh, redThresh, rawSpotMask)
            } finally {
                darkThresh.release()
                redThresh.release()
            }

            // Constrain strictly to interior of skin mask
            Imgproc.threshold(featheredSkinMask, strictSkin, 190.0, 255.0, Imgproc.THRESH_BINARY)
            Core.bitwise_and(rawSpotMask, strictSkin, rawSpotMask)

            // Filter contours by area so only small acne spots/blemishes are healed (preserve shadows & features)
            val contours = ArrayList<MatOfPoint>()
            val hierarchy = Mat()
            Imgproc.findContours(
                rawSpotMask.clone(),
                contours,
                hierarchy,
                Imgproc.RETR_EXTERNAL,
                Imgproc.CHAIN_APPROX_SIMPLE,
            )
            hierarchy.release()

            val faceArea = (roiRgb.cols() * roiRgb.rows()).toDouble()
            val minSpotArea = max(4.0, faceArea * 0.000012)
            val maxSpotArea = max(36.0, faceArea * 0.0014)

            var spotCount = 0
            for (contour in contours) {
                val area = Imgproc.contourArea(contour)
                if (area in minSpotArea..maxSpotArea) {
                    Imgproc.drawContours(filteredSpotMask, listOf(contour), -1, Scalar(255.0), -1)
                    spotCount++
                }
                contour.release()
            }

            if (spotCount > 0) {
                val dilateKernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(5.0, 5.0))
                Imgproc.dilate(filteredSpotMask, filteredSpotMask, dilateKernel)
                dilateKernel.release()

                Imgproc.cvtColor(roiRgb, bgr, Imgproc.COLOR_RGB2BGR)
                Photo.inpaint(bgr, filteredSpotMask, healedBgr, 4.0, Photo.INPAINT_TELEA)
                val healedRgb = Mat()
                try {
                    Imgproc.cvtColor(healedBgr, healedRgb, Imgproc.COLOR_BGR2RGB)
                    // Blend 82% healed so transitions look completely organic
                    Core.addWeighted(roiRgb, 0.18, healedRgb, 0.82, 0.0, roiRgb)
                } finally {
                    healedRgb.release()
                }
            }
        } finally {
            lab.release()
            labChannels.forEach { it.release() }
            medianL.release()
            medianA.release()
            darkDiff.release()
            redDiff.release()
            rawSpotMask.release()
            strictSkin.release()
            filteredSpotMask.release()
            bgr.release()
            healedBgr.release()
        }
    }

    /**
     * Làm mịn da giữ chi tiết (Bilateral Filter kết hợp Frequency Separation đơn giản hóa):
     * Giữ lại 18% chi tiết micro-texture (lỗ chân lông) để da mịn tự nhiên như hậu kỳ studio.
     */
    private fun applyFrequencyAwareBilateralSmoothing(
        roiRgb: Mat,
        featheredSkinMask: Mat,
        strength: Double,
    ) {
        val bilateral = Mat()
        val lowPass = Mat()
        val orig16 = Mat()
        val low16 = Mat()
        val highPass16 = Mat()
        val smooth16 = Mat()
        val reconstructed = Mat()

        try {
            val minDim = min(roiRgb.cols(), roiRgb.rows())
            val d = if (minDim > 900) 9 else 7
            val sigmaColor = 28.0 + strength * 78.0
            val sigmaSpace = 24.0 + strength * 52.0

            // Edge-preserving Bilateral Filter on RGB ROI
            Imgproc.bilateralFilter(roiRgb, bilateral, d, sigmaColor, sigmaSpace)

            // Simplified Frequency Separation: extract micro high-frequency pore texture
            Imgproc.GaussianBlur(roiRgb, lowPass, Size(5.0, 5.0), 1.4)
            roiRgb.convertTo(orig16, CvType.CV_16SC3)
            lowPass.convertTo(low16, CvType.CV_16SC3)
            Core.subtract(orig16, low16, highPass16)

            bilateral.convertTo(smooth16, CvType.CV_16SC3)
            // Restore subtle 18% micro-texture onto the bilateral-smoothed skin
            Core.addWeighted(smooth16, 1.0, highPass16, 0.18, 0.0, smooth16)
            smooth16.convertTo(reconstructed, CvType.CV_8UC3)

            // Composite smoothly over original ROI using feathered skin mask
            val blendWeight = (0.28 + strength * 0.58).coerceIn(0.0, 0.88)
            blendWithMask(roiRgb, reconstructed, featheredSkinMask, blendWeight)
        } finally {
            bilateral.release()
            lowPass.release()
            orig16.release()
            low16.release()
            highPass16.release()
            smooth16.release()
            reconstructed.release()
        }
    }

    private fun blendWithMask(
        baseRgb: Mat,
        retouchedRgb: Mat,
        mask8u: Mat,
        weight: Double,
    ) {
        val alphaFloat = Mat()
        val alpha3 = Mat()
        val onesMat = Mat(baseRgb.size(), CvType.CV_32FC3, Scalar(1.0, 1.0, 1.0))
        val invAlpha3 = Mat()
        val baseFloat = Mat()
        val retouchedFloat = Mat()
        val blendedFloat = Mat()
        val part1 = Mat()
        val part2 = Mat()

        try {
            mask8u.convertTo(alphaFloat, CvType.CV_32FC1, weight / 255.0)
            Core.merge(listOf(alphaFloat, alphaFloat, alphaFloat), alpha3)
            Core.subtract(onesMat, alpha3, invAlpha3)

            baseRgb.convertTo(baseFloat, CvType.CV_32FC3)
            retouchedRgb.convertTo(retouchedFloat, CvType.CV_32FC3)

            Core.multiply(baseFloat, invAlpha3, part1)
            Core.multiply(retouchedFloat, alpha3, part2)
            Core.add(part1, part2, blendedFloat)

            blendedFloat.convertTo(baseRgb, CvType.CV_8UC3)
        } finally {
            alphaFloat.release()
            alpha3.release()
            onesMat.release()
            invAlpha3.release()
            baseFloat.release()
            retouchedFloat.release()
            blendedFloat.release()
            part1.release()
            part2.release()
        }
    }

    /**
     * Fallback nhẹ nhàng sử dụng Android ColorMatrix nếu native OpenCV không khả dụng trong môi trường test JVM.
     */
    private fun processWithAndroidFallback(
        source: Bitmap,
        settings: RetouchSettings,
        onStageUpdate: (String) -> Unit,
    ): Bitmap {
        onStageUpdate("Xử lý màu & độ sáng (ColorMatrix)")
        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        if (settings.autoWhiteBalance) {
            val contrast = 1.04f
            val translate = (-0.5f * contrast + 0.5f) * 255f + 4f
            val cm = ColorMatrix(
                floatArrayOf(
                    contrast, 0f, 0f, 0f, translate,
                    0f, contrast, 0f, 0f, translate,
                    0f, 0f, contrast * 0.98f, 0f, translate,
                    0f, 0f, 0f, 1f, 0f,
                ),
            )
            paint.colorFilter = ColorMatrixColorFilter(cm)
        }
        canvas.drawBitmap(source, 0f, 0f, paint)
        return out
    }

    private fun decodeOrientedBitmap(file: File, maxDimension: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        while (bounds.outWidth / sampleSize > maxDimension || bounds.outHeight / sampleSize > maxDimension) {
            sampleSize *= 2
        }

        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inMutable = false
        }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, decodeOptions) ?: return null

        val orientation = runCatching {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            else -> return decoded
        }

        val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        if (rotated !== decoded) {
            decoded.recycle()
        }
        return rotated
    }

    private fun copyEssentialExif(sourceFile: File, destFile: File) {
        runCatching {
            val srcExif = ExifInterface(sourceFile.absolutePath)
            val dstExif = ExifInterface(destFile.absolutePath)
            for (tag in PRESERVED_EXIF_TAGS) {
                val value = srcExif.getAttribute(tag)
                if (!value.isNullOrEmpty()) {
                    dstExif.setAttribute(tag, value)
                }
            }
            // Pixels are already rotated upright
            dstExif.setAttribute(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL.toString(),
            )
            dstExif.saveAttributes()
        }
    }

    private fun makeOdd(n: Int): Int = if (n % 2 == 0) n + 1 else n

    companion object {
        private const val JPEG_QUALITY = 95
        private const val MAX_WORKING_DIMENSION = 4096

        private val PRESERVED_EXIF_TAGS = listOf(
            ExifInterface.TAG_MAKE,
            ExifInterface.TAG_MODEL,
            ExifInterface.TAG_DATETIME,
            ExifInterface.TAG_DATETIME_ORIGINAL,
            ExifInterface.TAG_DATETIME_DIGITIZED,
            ExifInterface.TAG_EXPOSURE_TIME,
            ExifInterface.TAG_F_NUMBER,
            ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
            ExifInterface.TAG_FOCAL_LENGTH,
            ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,
            ExifInterface.TAG_LENS_MAKE,
            ExifInterface.TAG_LENS_MODEL,
            ExifInterface.TAG_EXPOSURE_BIAS_VALUE,
            ExifInterface.TAG_METERING_MODE,
            ExifInterface.TAG_FLASH,
            ExifInterface.TAG_WHITE_BALANCE,
            ExifInterface.TAG_GPS_LATITUDE,
            ExifInterface.TAG_GPS_LATITUDE_REF,
            ExifInterface.TAG_GPS_LONGITUDE,
            ExifInterface.TAG_GPS_LONGITUDE_REF,
            ExifInterface.TAG_GPS_ALTITUDE,
            ExifInterface.TAG_GPS_ALTITUDE_REF,
            ExifInterface.TAG_ARTIST,
            ExifInterface.TAG_COPYRIGHT,
        )
    }
}
