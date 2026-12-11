package dev.artemis.voice

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.SystemClock
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/** Local capture/redaction/OCR. Network image transmission is a separate explicit option. */
class ScreenVision(private val service: AssistantService, private val options: VisionOptions) {
    private var lastCapture = 0L

    suspend fun enrich(observation: Observation): Observation {
        if (!options.enabled || observation.packageName.isEmpty()) return observation
        var bitmap: Bitmap? = null
        try {
            service.ensureInteractive()
            val regions = sensitiveRegions(observation.packageName)
            val wait = 400L - (SystemClock.elapsedRealtime() - lastCapture)
            if (wait > 0) delay(wait)
            bitmap = withTimeout(5000) { screenshot() }
            lastCapture = SystemClock.elapsedRealtime()
            check(service.rootInActiveWindow?.packageName?.toString() == observation.packageName) { "App changed during screen capture." }
            check(bitmap.width == observation.width && bitmap.height == observation.height) { "Display rotated/resized during capture. Re-observe before acting." }
            val captured = bitmap
            return withContext(Dispatchers.Default) {
                val canvas = Canvas(captured)
                val paint = Paint().apply { color = Color.BLACK }
                // Redact current and pre-capture input regions; never expose these to local OCR or the model.
                val masks = regions + sensitiveRegions(observation.packageName)
                val rootBounds = Rect().also { service.rootInActiveWindow?.getBoundsInScreen(it) }
                check(!rootBounds.isEmpty) { "Target bounds unavailable; capture skipped." }
                // Black out all pixels outside the app and foreign windows (IME, notification overlays, system bars).
                canvas.drawRect(0f, 0f, captured.width.toFloat(), rootBounds.top.toFloat(), paint)
                canvas.drawRect(0f, rootBounds.bottom.toFloat(), captured.width.toFloat(), captured.height.toFloat(), paint)
                canvas.drawRect(0f, 0f, rootBounds.left.toFloat(), captured.height.toFloat(), paint)
                canvas.drawRect(rootBounds.right.toFloat(), 0f, captured.width.toFloat(), captured.height.toFloat(), paint)
                masks.forEach { rect ->
                    val padded = Rect(rect).apply { inset(-8, -8); intersect(0, 0, captured.width, captured.height) }
                    canvas.drawRect(padded, paint)
                }
                currentCoroutineContext().ensureActive()
                val text = if (options.ocr) recognize(captured) else emptyList()
                val largest = maxOf(captured.width, captured.height)
                val resized = if (largest > 1280) Bitmap.createScaledBitmap(captured,
                    (captured.width * 1280f / largest).toInt(), (captured.height * 1280f / largest).toInt(), true) else captured
                val jpeg = try { ByteArrayOutputStream().use { bytes ->
                    check(resized.compress(Bitmap.CompressFormat.JPEG, 78, bytes))
                    bytes.toByteArray().also { require(it.size <= 1_500_000) { "Screen image exceeded the size budget." } }
                } } finally { if (resized !== captured) resized.recycle() }
                observation.copy(visual = VisualEvidence(jpeg, text.joinToString("\n") { it.text }.take(12_000), text.take(100), options.shareWithModel))
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) {
            return observation.copy(visual = VisualEvidence(null, "", emptyList(), false, error.message ?: "Visual capture unavailable."))
        } finally { bitmap?.recycle() }
    }

    private fun sensitiveRegions(expected: String): List<Rect> {
        val root = service.rootInActiveWindow ?: error("No active window for privacy scan.")
        check(root.packageName?.toString() == expected) { "Target changed before privacy scan." }
        var visited = 0
        val bounds = mutableListOf<Rect>()
        fun visit(node: AccessibilityNodeInfo, depth: Int) {
            check(depth <= 30 && visited++ < 2500) { "UI too complex to safely scan for sensitive inputs; capture skipped." }
            if (!node.isVisibleToUser) return
            if (node.isPassword || node.isEditable) bounds += Rect().also(node::getBoundsInScreen)
            for (index in 0 until node.childCount) node.getChild(index)?.let { visit(it, depth + 1) }
        }
        visit(root, 0)
        service.windows.forEach { window ->
            if (window.type != AccessibilityWindowInfo.TYPE_APPLICATION || window.root?.packageName?.toString() != expected) {
                bounds += Rect().also(window::getBoundsInScreen)
            }
        }
        return bounds
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private suspend fun screenshot(): Bitmap = suspendCancellableCoroutine { continuation ->
        service.takeScreenshot(Display.DEFAULT_DISPLAY, service.mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
            override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                val buffer = result.hardwareBuffer
                var wrapped: Bitmap? = null
                try {
                    wrapped = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace) ?: error("Unable to decode screenshot.")
                    val copy = wrapped.copy(Bitmap.Config.ARGB_8888, true) ?: error("Unable to copy screenshot.")
                    continuation.resume(copy, onCancellation = { copy.recycle() })
                } catch (error: Exception) { if (continuation.isActive) continuation.resumeWithException(error) }
                finally { wrapped?.recycle(); buffer.close() }
            }
            override fun onFailure(errorCode: Int) {
                if (continuation.isActive) continuation.resumeWithException(IllegalStateException("Android blocked screenshot capture (code $errorCode). Protected content is never bypassed."))
            }
        })
    }

    private suspend fun recognize(bitmap: Bitmap): List<TextRegion> = LocalOcr.recognize(service, options.script, bitmap)
}
