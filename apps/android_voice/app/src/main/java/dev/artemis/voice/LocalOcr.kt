package dev.artemis.voice

import android.content.Context
import android.graphics.Bitmap
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Standalone OCR; no mobile telemetry SDK, remote model fetch, or network fallback. */
object LocalOcr {
    private val hashes = mapOf(
        "eng" to "7d4322bd2a7749724879683fc3912cb542f19906c83bcc1a52132556427170b2",
        "hin" to "4c73ffc59d497c186b19d1e90f5d721d678ea6b2e277b719bee4e2af12271825",
        "guj" to "fa69658614b4946a9afae8853d67e0689838803dfa3d12c2e35ec53ee6f8df34",
    )
    private val verified = mutableSetOf<String>()
    @Synchronized private fun prepare(context: Context, languages: List<String>): File {
        val base = File(context.noBackupFilesDir, "ocr")
        val directory = File(base, "tessdata")
        check(directory.isDirectory || directory.mkdirs()) { "Cannot prepare local OCR storage." }
        for (language in languages) {
            val target = File(directory, "$language.traineddata")
            if (language in verified && target.isFile) continue
            fun digest(file: File): String = MessageDigest.getInstance("SHA-256").let { hash ->
                file.inputStream().use { input -> val buffer = ByteArray(8192); while (true) {
                    val count = input.read(buffer); if (count < 0) break; hash.update(buffer, 0, count)
                } }
                hash.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
            }
            if (!target.isFile || digest(target) != hashes.getValue(language)) {
                val temporary = File(directory, "$language.pending")
                try {
                    context.assets.open("ocr/$language.traineddata").use { input -> temporary.outputStream().use { output -> input.copyTo(output) } }
                    check(digest(temporary) == hashes.getValue(language)) { "Bundled OCR model integrity check failed." }
                    check(temporary.renameTo(target)) { "Cannot install bundled OCR model." }
                } finally { temporary.delete() }
            }
            verified += language
        }
        return base
    }

    suspend fun recognize(context: Context, script: OcrScript, bitmap: Bitmap): List<TextRegion> = withContext(Dispatchers.Default) {
        val languages = when (script) { OcrScript.LATIN -> listOf("eng"); OcrScript.DEVANAGARI -> listOf("hin", "eng"); OcrScript.GUJARATI -> listOf("guj", "eng") }
        val base = prepare(context, languages)
        currentCoroutineContext().ensureActive()
        // Keep native bitmap ownership inside this worker. Cancellation requests Tess.stop(), and the
        // worker alone destroys the API, so Stop cannot race recycle() or recycle a bitmap still in use.
        val copy = bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: error("Cannot copy OCR input.")
        val width = bitmap.width; val height = bitmap.height
        try {
            suspendCancellableCoroutine { continuation ->
                var tess: TessBaseAPI? = null
                val lifecycle = Any()
                var closed = false
                try {
                    val engine = TessBaseAPI().also { tess = it }
                    check(engine.init(base.absolutePath, languages.joinToString("+"), TessBaseAPI.OEM_LSTM_ONLY)) { "Local OCR model initialization failed." }
                    continuation.invokeOnCancellation { synchronized(lifecycle) { if (!closed) engine.stop() } }
                    if (continuation.isActive) {
                        engine.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT)
                        engine.setImage(copy)
                        engine.getUTF8Text() // Triggers native recognition before reading the result iterator.
                        val regions = mutableListOf<TextRegion>()
                        val iterator = engine.resultIterator
                        try {
                            if (iterator != null) {
                                iterator.begin()
                                do {
                                    if (!continuation.isActive) break
                                    val level = TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE
                                    val text = iterator.getUTF8Text(level)?.trim().orEmpty()
                                    val rect = iterator.getBoundingBox(level)
                                    if (text.isNotBlank() && rect != null && rect.size == 4) regions += TextRegion(text.take(500), Bounds(
                                        (rect[0] * 1000 / width).coerceIn(0, 1000), (rect[1] * 1000 / height).coerceIn(0, 1000),
                                        (rect[2] * 1000 / width).coerceIn(0, 1000), (rect[3] * 1000 / height).coerceIn(0, 1000)))
                                } while (regions.size < 100 && iterator.next(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE))
                            }
                        } finally { iterator?.delete() }
                        if (continuation.isActive) continuation.resume(regions)
                    }
                } catch (error: LinkageError) {
                    if (continuation.isActive) continuation.resumeWithException(IllegalStateException("Local OCR native library unavailable on this device.", error))
                } catch (error: Exception) { if (continuation.isActive) continuation.resumeWithException(error) }
                finally { synchronized(lifecycle) { closed = true; tess?.recycle() } }
            }
        } finally { copy.recycle() }
    }
}
