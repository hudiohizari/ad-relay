package dev.hizari.adrelay

import android.content.Context
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Loads the few pictures of the cards and keeps them on the phone, so that a page opens complete. */
internal class Pictures(context: Context) {
    private val folder = File(context.cacheDir, "ad-relay")
    private val recent = object : LruCache<String, ImageBitmap>(MEMORY_BYTES) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }

    /** Null when it cannot be loaded or is not a picture. */
    suspend fun load(url: String): ImageBitmap? = recent[url] ?: withContext(Dispatchers.IO) {
        val file = File(folder, name(url))
        val fresh = System.currentTimeMillis() - file.lastModified() < KEEP_MS
        file.takeIf { it.isFile && fresh }?.let { decode(it.readBytes()) }
            ?: fetch(url).let { bytes -> decode(bytes)?.also { save(file, bytes) } }
    }?.also { recent.put(url, it) }

    private fun fetch(url: String): ByteArray {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("$url answered ${connection.responseCode}")
            return connection.inputStream.use { input ->
                val bytes = java.io.ByteArrayOutputStream()
                val part = ByteArray(16 * 1024)
                while (true) {
                    val read = input.read(part)
                    if (read < 0) break
                    bytes.write(part, 0, read)
                    if (bytes.size() > MAX_BYTES) throw IOException("$url is larger than ${MAX_BYTES / 1_000_000} MB")
                }
                bytes.toByteArray()
            }
        } finally {
            connection.disconnect()
        }
    }

    /** Only as large as a card needs it, for phones with little memory. */
    private fun decode(bytes: ByteArray): ImageBitmap? {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
        val options = BitmapFactory.Options().apply {
            inSampleSize = 1
            while (max(size.outWidth, size.outHeight) / (inSampleSize * 2) >= SIDE_PX) inSampleSize *= 2
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
    }

    private fun save(file: File, bytes: ByteArray) {
        folder.mkdirs()
        folder.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() >= KEEP_MS }?.forEach { it.delete() }
        // Written beside it first: a file cut short by the app ending would be taken for a picture.
        val part = File(folder, "${file.name}.${System.nanoTime()}")
        part.writeBytes(bytes)
        part.renameTo(file)
    }

    private fun name(url: String) = MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }

    private companion object {
        const val TIMEOUT_MS = 10_000
        const val MAX_BYTES = 5_000_000
        const val SIDE_PX = 720
        const val MEMORY_BYTES = 16 * 1024 * 1024
        const val KEEP_MS = 7 * 24 * 60 * 60 * 1000L
    }
}
