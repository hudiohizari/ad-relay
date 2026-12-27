package dev.hizari.adrelay

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import platform.Foundation.NSData
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSURL
import platform.Foundation.NSURLCache
import platform.Foundation.NSURLSession
import platform.Foundation.NSURLSessionConfiguration
import platform.Foundation.dataTaskWithURL
import platform.posix.memcpy

/** Loads the few pictures of the cards. iOS keeps them on the phone, for as long as their server allows. */
@OptIn(ExperimentalForeignApi::class)
internal class Pictures {
    private val session = NSURLSession.sessionWithConfiguration(
        NSURLSessionConfiguration.defaultSessionConfiguration.apply {
            URLCache = NSURLCache(memoryCapacity = 0u, diskCapacity = DISK_BYTES, diskPath = "ad-relay")
            timeoutIntervalForRequest = TIMEOUT_S
        },
    )

    /** The last few, ready to draw. */
    private val recent = LinkedHashMap<String, ImageBitmap>()

    /** Null when it cannot be loaded or is not a picture. Called on the main thread. */
    suspend fun load(url: String): ImageBitmap? = recent.remove(url)?.also { recent[url] = it }
        ?: fetch(url)?.let { withContext(Dispatchers.Default) { decode(it) } }?.also {
            recent[url] = it
            while (recent.size > 1 && recent.values.sumOf { it.width * it.height * 4 } > MEMORY_BYTES) recent.remove(recent.keys.first())
        }

    private suspend fun fetch(url: String): NSData? = suspendCancellableCoroutine { waiting ->
        val task = session.dataTaskWithURL(NSURL(string = url)) { data, answer, _ ->
            waiting.resume(data?.takeIf { (answer as? NSHTTPURLResponse)?.statusCode == 200L && it.length <= MAX_BYTES })
        }
        waiting.invokeOnCancellation { task.cancel() }
        task.resume()
    }

    private companion object {
        const val TIMEOUT_S = 10.0
        const val MAX_BYTES = 5_000_000uL
        const val DISK_BYTES = 50_000_000uL
        const val MEMORY_BYTES = 16 * 1024 * 1024
    }
}

/** Only as large as a card needs it. */
@OptIn(ExperimentalForeignApi::class)
internal fun decode(data: NSData): ImageBitmap? {
    val bytes = ByteArray(data.length.toInt())
    if (bytes.isEmpty()) return null
    bytes.usePinned { memcpy(it.addressOf(0), data.bytes, data.length) }
    val image = try {
        Image.makeFromEncoded(bytes)
    } catch (_: IllegalArgumentException) {
        return null
    }
    val scale = (SIDE_PX / max(image.width, image.height)).coerceAtMost(1f)
    val width = (image.width * scale).roundToInt().coerceAtLeast(1)
    val height = (image.height * scale).roundToInt().coerceAtLeast(1)
    val small = Surface.makeRasterN32Premul(width, height)
    small.canvas.drawImageRect(image, Rect.makeWH(image.width.toFloat(), image.height.toFloat()), Rect.makeWH(width.toFloat(), height.toFloat()), SamplingMode.MITCHELL, null, true)
    return small.makeImageSnapshot().toComposeImageBitmap()
}

private const val SIDE_PX = 1_280f
