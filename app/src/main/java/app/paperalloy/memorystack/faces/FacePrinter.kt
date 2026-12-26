package app.paperalloy.memorystack.faces

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PointF
import android.net.Uri
import app.paperalloy.memorystack.data.Face
import app.paperalloy.memorystack.data.Photo
import app.paperalloy.memorystack.scan.Outfits
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.FaceLandmark
import kotlinx.coroutines.tasks.await
import java.io.FileInputStream
import java.nio.FloatBuffer
import java.nio.channels.FileChannel
import kotlin.math.abs
import kotlin.math.max

/**
 * Face prints with AuraFace (fal, Apache-2.0), on the phone: ML Kit finds each face and its eyes,
 * nose and mouth; the face is turned and scaled onto AuraFace's 112 x 112 template; the model
 * gives 512 numbers that are close for the same person and far apart for different people.
 */
class FacePrinter(private val ctx: Context) : AutoCloseable {

    private val detector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
            .setMinFaceSize(0.04f)
            .build(),
    )
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession = ctx.assets.openFd(MODEL).use { fd ->
        // Stored uncompressed in the APK, so it can be mapped instead of copied.
        val buf = FileInputStream(fd.fileDescriptor).channel.use { it.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength) }
        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(4)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        env.createSession(buf, opts)
    }

    /** Milliseconds spent in the model, and faces printed, since this printer was made. */
    var modelMs = 0L
        private set
    var printedFaces = 0
        private set

    suspend fun prints(photo: Photo): List<Face> {
        val bmp = if (app.paperalloy.memorystack.scan.Media.isVideo(photo.uri)) app.paperalloy.memorystack.scan.Media.frame(ctx, Uri.parse(photo.uri), MAX_SIDE) else decode(Uri.parse(photo.uri))
        try {
            val found = detector.process(InputImage.fromBitmap(bmp, 0)).await()
                .filter { it.boundingBox.width() >= MIN_FACE_PX && abs(it.headEulerAngleY) <= 40f }
                .sortedByDescending { it.boundingBox.width() }
                .let(::withoutOverlaps)
                .take(MAX_FACES)
            val aligned = found.mapNotNull { f ->
                // ML Kit's LEFT_EYE is the one on the left of the picture (checked on a test photo),
                // which is also the template's first eye.
                val pts = listOf(FaceLandmark.LEFT_EYE, FaceLandmark.RIGHT_EYE, FaceLandmark.NOSE_BASE, FaceLandmark.MOUTH_LEFT, FaceLandmark.MOUTH_RIGHT)
                    .map { f.getLandmark(it)?.position ?: return@mapNotNull null }
                f to align(bmp, pts)
            }
            if (aligned.isEmpty()) return emptyList()
            // Testing aid: only when a "facedebug" folder was made by hand in the app's files (never by the app).
            java.io.File(ctx.filesDir, "facedebug").takeIf { it.isDirectory }?.let { dir ->
                aligned.forEachIndexed { i, (_, b) -> java.io.File(dir, "${photo.id}_$i.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
            }
            val out = run(aligned.map { it.second })
            aligned.forEach { it.second.recycle() }
            return aligned.mapIndexed { i, (f, _) ->
                val b = f.boundingBox
                Face(
                    photoId = photo.id,
                    left = (b.left.toFloat() / bmp.width).coerceIn(0f, 1f),
                    top = (b.top.toFloat() / bmp.height).coerceIn(0f, 1f),
                    right = (b.right.toFloat() / bmp.width).coerceIn(0f, 1f),
                    bottom = (b.bottom.toFloat() / bmp.height).coerceIn(0f, 1f),
                    print = Prints.toBytes(out[i]),
                    outfit = Outfits.bytes(Outfits.of(bmp, b)),
                )
            }
        } finally {
            bmp.recycle()
        }
    }

    /** The same face found twice: keep the bigger box. */
    private fun withoutOverlaps(faces: List<com.google.mlkit.vision.face.Face>): List<com.google.mlkit.vision.face.Face> {
        val kept = ArrayList<com.google.mlkit.vision.face.Face>()
        for (f in faces) if (kept.none { overlap(it.boundingBox, f.boundingBox) > 0.3f }) kept += f
        return kept
    }

    private fun overlap(a: android.graphics.Rect, b: android.graphics.Rect): Float {
        val r = android.graphics.Rect()
        if (!r.setIntersect(a, b)) return 0f
        val i = r.width().toFloat() * r.height()
        return i / (a.width().toFloat() * a.height() + b.width().toFloat() * b.height() - i)
    }

    private fun run(faces: List<Bitmap>): List<FloatArray> {
        val n = faces.size
        val data = FloatBuffer.allocate(n * 3 * SIDE * SIDE)
        val px = IntArray(SIDE * SIDE)
        for (f in faces) {
            f.getPixels(px, 0, SIDE, 0, 0, SIDE, SIDE)
            // RGB planes, scaled to -1..1.
            for (shift in intArrayOf(16, 8, 0)) for (p in px) data.put((((p shr shift) and 0xFF) - 127.5f) / 127.5f)
        }
        data.rewind()
        val t0 = System.currentTimeMillis()
        OnnxTensor.createTensor(env, data, longArrayOf(n.toLong(), 3, SIDE.toLong(), SIDE.toLong())).use { input ->
            session.run(mapOf(session.inputNames.first() to input)).use { res ->
                @Suppress("UNCHECKED_CAST")
                val raw = res[0].value as Array<FloatArray>
                modelMs += System.currentTimeMillis() - t0
                printedFaces += n
                return raw.map { Prints.normalise(it) }
            }
        }
    }

    private fun decode(uri: Uri): Bitmap {
        val src = ImageDecoder.createSource(ctx.contentResolver, uri)
        return ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val longest = max(info.size.width, info.size.height)
            if (longest > MAX_SIDE) {
                val scale = MAX_SIDE.toDouble() / longest
                decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
            }
        }
    }

    override fun close() {
        detector.close()
        session.close()
    }

    companion object {
        const val MODEL = "auraface.onnx"
        private const val SIDE = 112
        private const val MAX_SIDE = 1280
        private const val MIN_FACE_PX = 40
        private const val MAX_FACES = 8

        /** Where the eyes, nose tip and mouth corners sit in a 112 x 112 face for ArcFace-style models. */
        private val TEMPLATE = listOf(
            PointF(38.2946f, 51.6963f), PointF(73.5318f, 51.5014f), PointF(56.0252f, 71.7366f),
            PointF(41.5493f, 92.3655f), PointF(70.7299f, 92.2041f),
        )

        fun align(bmp: Bitmap, pts: List<PointF>): Bitmap {
            val m = Matrix().apply { setValues(Prints.similarity(pts.map { it.x to it.y }, TEMPLATE.map { it.x to it.y })) }
            val out = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
            Canvas(out).drawBitmap(bmp, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
            return out
        }
    }
}
